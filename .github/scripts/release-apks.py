#!/usr/bin/env python3
"""Name, verify and checksum the per-device release APKs.

The release publishes **one signed APK per CPU family as separate assets** — never
a zip. A zip cannot be installed by opening it on the phone, so every asset has to
be an installable APK.

Each APK is renamed after the devices it runs on (`...-arm64-v8a-most-phones.apk`)
so the download page answers "which file do I need?" before the user opens it, and
each gets a `sha256sum`-compatible checksum that verifies next to the download.

Fails the build if:
  * a core binary (dnstt or sing-box) is missing/deflated for an ABI the APK claims
  * an APK is not validly signed
  * an APK is signed with the debug certificate
  * the APKs do not all share one signing identity (they must — same app)
"""

from __future__ import annotations

import glob
import hashlib
import os
import re
import shutil
import subprocess
import sys
import zipfile

ABIS = ["arm64-v8a", "armeabi-v7a", "x86_64", "x86"]
CORES = ("libdnsttclient.so", "libsingbox-core.so")
OUT_DIR = "release-assets"

# File-name label per ABI: the ABI stays in the name so the mapping is
# unambiguous, and the plain-language suffix says who should download it.
LABELS = {
    "arm64-v8a": "arm64-v8a-most-phones",
    "armeabi-v7a": "armeabi-v7a-older-32bit-phones",
    "x86_64": "x86_64-emulators-and-x86-tablets",
    "x86": "x86-old-32bit-emulators",
    "universal": "universal-any-device-bigger-download",
}


def fail(message: str) -> None:
    print(f"::error::{message}")
    raise SystemExit(1)


def abi_of(filename: str) -> str:
    """Which ABI a Gradle release APK belongs to ('universal' if all four)."""
    base = os.path.basename(filename)
    # Longest first so 'x86_64' is not mistaken for 'x86'.
    for abi in sorted(ABIS, key=len, reverse=True):
        if f"-{abi}-" in base:
            return abi
    return "universal"


def verify_cores(apk: str, abi: str) -> None:
    """Both native cores must be present, deflated and non-empty."""
    expected = ABIS if abi == "universal" else [abi]
    with zipfile.ZipFile(apk) as zf:
        for one in expected:
            for core in CORES:
                entry = f"lib/{one}/{core}"
                try:
                    info = zf.getinfo(entry)
                except KeyError:
                    fail(f"{apk} is missing {entry}")
                if info.compress_type != zipfile.ZIP_DEFLATED or info.file_size <= 0:
                    fail(f"{apk} has invalid packaging for {entry}")


def verify_signature(apk: str, apksigner: str) -> str:
    """Return the signer certificate SHA-256, failing on debug or invalid signing."""
    result = subprocess.run(
        [apksigner, "verify", "--verbose", "--print-certs", apk],
        capture_output=True,
        text=True,
    )
    out = result.stdout + result.stderr
    print(out.strip())
    if result.returncode != 0:
        fail(f"{apk} failed apksigner verification (exit {result.returncode})")
    if re.search(r"Android Debug", out, re.I):
        fail(f"{apk} is signed with the debug certificate; refusing to publish")
    match = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F]+)", out)
    if not match:
        fail(f"{apk}: could not read the signer certificate SHA-256 fingerprint")
    return match.group(1).lower()


def sha256_of(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def human(size: int) -> str:
    if size >= 1024 * 1024:
        return f"{size / 1024 / 1024:.1f} MiB"
    return f"{size / 1024:.0f} KiB"


def main() -> int:
    if len(os.environ.get("APKSIGNER", "")) == 0:
        fail("APKSIGNER is not set")
    apksigner = os.environ["APKSIGNER"]
    tag = os.environ.get("GITHUB_REF_NAME") or fail("GITHUB_REF_NAME is not set")
    template_path = sys.argv[1] if len(sys.argv) > 1 else "docs/release-devices.md"

    sources = sorted(glob.glob("app/build/outputs/apk/release/*.apk"))
    if not sources:
        fail("No release APK was produced")

    if os.path.isdir(OUT_DIR):
        shutil.rmtree(OUT_DIR)
    os.makedirs(OUT_DIR)

    identities: dict[str, str] = {}
    assets: list[tuple[str, str, int, str]] = []  # name, abi, size, sha256

    for apk in sources:
        abi = abi_of(apk)
        verify_cores(apk, abi)
        fingerprint = verify_signature(apk, apksigner)
        identities.setdefault(fingerprint, os.path.basename(apk))

        name = f"rivo-vpn-{tag}-{LABELS[abi]}.apk"
        target = os.path.join(OUT_DIR, name)
        shutil.copyfile(apk, target)
        digest = sha256_of(target)
        with open(f"{target}.sha256sum", "w", encoding="utf-8") as handle:
            handle.write(f"{digest}  {name}\n")

        size = os.path.getsize(target)
        assets.append((name, abi, size, digest))
        print(f"::notice::Release asset {name} {size} bytes sha256 {digest}")

    if len(identities) != 1:
        fail(
            "Release APKs are not all signed by the same key: "
            + ", ".join(f"{v} -> {k}" for k, v in identities.items())
        )
    fingerprint = next(iter(identities))
    print(f"::notice::Release signer certificate SHA-256: {fingerprint}")

    # Release body: the bilingual device guide with the build-time facts filled in.
    with open(template_path, encoding="utf-8") as handle:
        body = handle.read()
    rows = "\n".join(
        f"| `{name}` | {human(size)} | `{digest}` |" for name, _, size, digest in assets
    )
    body = body.replace("<!--TAG-->", tag)
    body = body.replace("<!--ASSETS-->", rows)
    body = body.replace("<!--FINGERPRINT-->", fingerprint)
    with open("release-body.md", "w", encoding="utf-8") as handle:
        handle.write(body)
    print("Wrote release-body.md")
    return 0


if __name__ == "__main__":
    sys.exit(main())
