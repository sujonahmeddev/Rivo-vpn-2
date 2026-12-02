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


# The universal APK carries only the two ARM ABIs (phone ABIs). Every Android
# phone is one of these two; 64-bit phones also run the 32-bit libraries, so an
# APK with both installs on all of them. The x86 ABIs are emulator/tablet only
# and keep their own per-ABI files. Shipping all four in one file made it
# 131 MiB, which is what failed to install.
UNIVERSAL_ABIS = ["arm64-v8a", "armeabi-v7a"]


def verify_cores(apk: str, abi: str) -> None:
    """Both native cores must be present, deflated and non-empty."""
    expected = UNIVERSAL_ABIS if abi == "universal" else [abi]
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


def verify_archive(apk: str) -> None:
    """Every entry must decompress: a truncated download or a bad build fails here."""
    try:
        with zipfile.ZipFile(apk) as zf:
            bad = zf.testzip()
            if bad is not None:
                fail(f"{apk} has a corrupt entry: {bad}")
            names = zf.namelist()
    except zipfile.BadZipFile as exc:
        fail(f"{apk} is not a readable zip: {exc}")
    if "AndroidManifest.xml" not in names:
        fail(f"{apk} has no AndroidManifest.xml")
    if "classes.dex" not in names:
        fail(f"{apk} has no classes.dex")


def _run(cmd: list[str]) -> tuple[int, str]:
    result = subprocess.run(cmd, capture_output=True, text=True)
    return result.returncode, result.stdout + result.stderr


def _min_sdk_from_badging(aapt: str, apk: str) -> tuple[int | None, str]:
    """minSdkVersion from `aapt2 dump badging`; tolerant of aapt/aapt2 wording."""
    code, out = _run([aapt, "dump", "badging", apk])
    if code != 0:
        return None, out
    # aapt prints sdkVersion:'21'; some builds print minSdkVersion:'21'.
    match = re.search(r"(?:min)?[sS]dkVersion:'(\d+)'", out)
    return (int(match.group(1)) if match else None), out


def _min_sdk_from_xmltree(aapt: str, apk: str) -> tuple[int | None, str]:
    """Fallback: read the attribute straight out of the binary manifest."""
    code, out = _run(
        [aapt, "dump", "xmltree", "--file", "AndroidManifest.xml", apk]
    )
    if code != 0:
        return None, out
    match = re.search(
        r"minSdkVersion\(0x[0-9a-fA-F]+\)=\(type 0x10\)0x([0-9a-fA-F]+)", out
    )
    if not match:
        match = re.search(r"minSdkVersion[^\n]*0x([0-9a-fA-F]+)", out)
    return (int(match.group(1), 16) if match else None), out


def verify_manifest(apk: str, expected_min_sdk: int, aapt: str, abi: str) -> tuple[int, list[str]]:
    """minSdkVersion and the native ABI list must match what this APK claims.

    A "cannot install on any device" report is nearly always one of these two
    being wrong, so the release refuses to publish instead of trusting Gradle.
    """
    min_sdk, out = _min_sdk_from_badging(aapt, apk)
    if min_sdk is None:
        min_sdk, xml_out = _min_sdk_from_xmltree(aapt, apk)
        out = out + "\n--- xmltree ---\n" + xml_out
    if min_sdk is None:
        # Print what the tools actually said; never guess a value.
        snippet = "\n".join(out.splitlines()[:40])
        fail(f"{apk}: could not read minSdkVersion from the manifest. aapt2 said:\n{snippet}")
    if min_sdk != expected_min_sdk:
        fail(f"{apk}: minSdkVersion is {min_sdk}, expected {expected_min_sdk}")

    # Every ABI the APK claims must actually be listed in its manifest, and it
    # must not claim any other: the universal APK is only universal for phones
    # if both ARM ABIs are really inside it.
    declared: set[str] = set()
    for line in out.splitlines():
        if line.startswith("native-code:"):
            declared.update(re.findall(r"'([^']+)'", line))
    expected = set(UNIVERSAL_ABIS if abi == "universal" else [abi])
    if declared != expected:
        fail(
            f"{apk}: manifest declares ABIs {sorted(declared) or ['none']}, "
            f"expected {sorted(expected)}. The universal APK is kept small by "
            f"ndk.abiFilters in app/build.gradle.kts, not by splits.include."
        )
    print(f"minSdkVersion {min_sdk}, native ABIs: {', '.join(sorted(declared))}")
    return min_sdk, sorted(declared)


def verify_installable(apk: str, zipalign: str) -> None:
    """Catch what Android answers with "App not installed.".

    Signature verification alone is not enough: a correctly signed APK still
    refuses to install when
      * the zip is not 4-byte aligned where required (resources.arsc must be
        STORED and aligned on Android 11+; any hand repackaging breaks this),
      * resources.arsc is compressed,
      * or the v2 signature block does not sit where the zip ends.

    `zipalign -c -p -v 4` checks the alignment rules the platform enforces, so a
    repackaged or truncated APK cannot pass this step.
    """
    if not zipalign:
        fail("ZIPALIGN is not set; cannot prove the APK is installable")
    result = subprocess.run(
        [zipalign, "-c", "-p", "-v", "4", apk], capture_output=True, text=True
    )
    out = result.stdout + result.stderr
    if result.returncode != 0:
        tail = "\n".join(out.splitlines()[-15:])
        fail(f"{apk} is not 4-byte aligned; Android will refuse to install it:\n{tail}")

    with zipfile.ZipFile(apk) as zf:
        try:
            arsc = zf.getinfo("resources.arsc")
        except KeyError:
            fail(f"{apk} has no resources.arsc")
        if arsc.compress_type != zipfile.ZIP_STORED:
            fail(
                f"{apk}: resources.arsc is compressed "
                f"(compress_type={arsc.compress_type}); Android 11+ refuses to install"
            )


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

    # The workflow assembles the ARM APKs and the x86 APKs in two passes into
    # this staging tree, because the universal APK must carry the ARM ABIs only.
    sources = sorted(glob.glob("release-apks-raw/*/*.apk"))
    if not sources:
        fail("No release APK was produced")

    if os.path.isdir(OUT_DIR):
        shutil.rmtree(OUT_DIR)
    os.makedirs(OUT_DIR)

    identities: dict[str, str] = {}
    assets: list[tuple[str, str, int, str]] = []  # name, abi, size, sha256

    expected_min_sdk = int(os.environ.get("EXPECTED_MIN_SDK") or 0)
    if expected_min_sdk <= 0:
        fail("EXPECTED_MIN_SDK is not set")
    aapt = os.environ.get("AAPT2", "")
    if not aapt:
        fail("AAPT2 is not set")
    zipalign = os.environ.get("ZIPALIGN", "")
    if not zipalign:
        fail("ZIPALIGN is not set")

    for apk in sources:
        abi = abi_of(apk)
        verify_archive(apk)
        verify_installable(apk, zipalign)
        min_sdk, declared = verify_manifest(apk, expected_min_sdk, aapt, abi)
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
        if abi == "universal" and size > 100 * 1024 * 1024:
            fail(
                f"{name} is {human(size)}: the universal APK must stay well under "
                f"100 MiB or older phones fail to install it"
            )
        print(
            f"::notice::Release asset {name} {size} bytes sha256 {digest} "
            f"(minSdk {min_sdk}, ABIs {declared or ['none']}, zipalign OK, signed)"
        )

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
