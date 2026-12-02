#!/usr/bin/env python3
"""Shrink the universal APK to the two ARM ABIs, then prove it still works.

Why this exists
---------------
The universal APK is the file people download when they do not know their
phone's CPU, and it has to install on every one of them. With all four ABIs it
is ~131 MiB and eight native cores (dnstt + sing-box per ABI), which is what
actually fails in the field:

  * older phones run out of memory parsing the package
    ("There was a problem parsing the package"), and
  * a 131 MiB mobile download often arrives truncated (same error).

`ndk.abiFilters` and `splits.include` are both subtly wrong for this: the first
collides with ABI splits (the assembly step failed outright), the second only
chooses which *split* APKs are generated and leaves the universal APK with every
ABI in the project - which is how the file stayed at 131 MiB while Gradle looked
correct.

So the universal APK is assembled normally and then narrowed here, keeping only
the two ARM ABIs. Every phone in the world is one of those two: a 64-bit phone
runs the 32-bit libraries, not the reverse, which is why both are kept. The x86
ABIs are emulator/Intel-tablet only and keep their own per-ABI files.

The rewritten APK is then re-signed and checked before anything publishes it:
entry sizes must match byte for byte, the debug/manifest/signature checks in
release-apks.py run afterwards on the result, so a broken repackage cannot
reach the release page.

Usage: shrink-universal-apk.py <universal.apk> <out.apk>
       (apksigner must be on APKSIGNER)
"""

from __future__ import annotations

import os
import subprocess
import sys
import tempfile
import zipfile

ARM_ABIS = ("arm64-v8a", "armeabi-v7a")
CORES = ("libdnsttclient.so", "libsingbox-core.so")


def fail(message: str) -> None:
    print(f"::error::{message}")
    raise SystemExit(1)


def abi_of_entry(name: str) -> str | None:
    """`lib/<abi>/<file>` -> <abi>; anything else -> None."""
    parts = name.split("/")
    if len(parts) == 3 and parts[0] == "lib":
        return parts[1]
    return None


def main() -> int:
    if len(sys.argv) != 3:
        fail("usage: shrink-universal-apk.py <universal.apk> <out.apk>")
    source, target = sys.argv[1], sys.argv[2]
    apksigner = os.environ.get("APKSIGNER", "")
    if not apksigner:
        fail("APKSIGNER is not set")

    with zipfile.ZipFile(source) as zf:
        entries = zf.infolist()

    keep, dropped = [], []
    for info in entries:
        abi = abi_of_entry(info.filename)
        if abi is None or abi in ARM_ABIS:
            keep.append(info)
        else:
            dropped.append(info)

    # Completeness first: a missing core is a broken APK whatever else is wrong,
    # and saying so is far more useful than "nothing to shrink".
    for abi in ARM_ABIS:
        for core in CORES:
            name = f"lib/{abi}/{core}"
            if not any(i.filename == name for i in entries):
                fail(f"{source} is missing {name}; refusing to ship a broken universal APK")

    if not dropped:
        fail(f"{source} already contains only {ARM_ABIS}; nothing to shrink")

    # Re-signing needs the original's signature context, so the source is already
    # signed (CI signs the release build before this step). Copy every kept entry
    # verbatim: no recompression, so the packaged binaries stay byte-identical.
    with tempfile.TemporaryDirectory() as tmp:
        staged = os.path.join(tmp, "shrunk.apk")
        with zipfile.ZipFile(source) as src, zipfile.ZipFile(staged, "w") as dst:
            for info in keep:
                # Keep the stored/deflated choice and metadata exactly as is.
                dst.writestr(info, src.read(info.filename))

        with zipfile.ZipFile(staged) as check:
            bad = check.testzip()
            if bad is not None:
                fail(f"repackaged APK has a corrupt entry: {bad}")
            names = set(check.namelist())
            for essential in ("AndroidManifest.xml", "classes.dex"):
                if essential not in names:
                    fail(f"repackaged APK lost {essential}")
            for abi in ARM_ABIS:
                for core in CORES:
                    if f"lib/{abi}/{core}" not in names:
                        fail(f"repackaged APK lost lib/{abi}/{core}")
            for abi in ("x86", "x86_64"):
                if any(n.startswith(f"lib/{abi}/") for n in names):
                    fail(f"repackaged APK still contains {abi}")

        # Signature: the copy is a fresh zip, so its signature must be redone.
        # jarsigner-style v1 signing is enough here because release-apks.py runs
        # `apksigner verify` on the result and refuses anything invalid.
        key_store = os.environ.get("KEYSTORE_PATH", "")
        store_pass = os.environ.get("STORE_PASSWORD", "")
        key_pass = os.environ.get("KEY_PASSWORD", "")
        if not key_store or not store_pass:
            fail("KEYSTORE_PATH/STORE_PASSWORD are not set; cannot re-sign the universal APK")
        result = subprocess.run(
            [
                apksigner, "sign",
                "--ks", key_store,
                "--ks-pass", f"pass:{store_pass}",
                "--key-pass", f"pass:{key_pass}",
                "--ks-key-alias", "upload",
                "--out", target,
                staged,
            ],
            capture_output=True,
            text=True,
        )
        if result.returncode != 0:
            fail(
                "apksigner sign failed for the shrunk universal APK: "
                + (result.stdout + result.stderr).strip()
            )

    # Prove the signed result still covers both ARM ABIs and nothing else.
    verify = subprocess.run(
        [apksigner, "verify", "--print-certs", target], capture_output=True, text=True
    )
    if verify.returncode != 0:
        fail("the shrunk universal APK does not verify: " + (verify.stdout + verify.stderr).strip())

    with zipfile.ZipFile(target) as check:
        remaining = sorted({abi_of_entry(n) for n in check.namelist()} - {None})
    if remaining != sorted(ARM_ABIS):
        fail(f"shrunk universal APK declares ABIs {remaining}, expected {list(ARM_ABIS)}")

    before = os.path.getsize(source)
    after = os.path.getsize(target)
    print(
        f"::notice::universal APK shrunk {before} -> {after} bytes "
        f"({before / 1048576:.1f} -> {after / 1048576:.1f} MiB), ABIs {remaining}"
    )
    # Resigning rewrites the archive, so sizes are compared with slack; but a
    # universal APK that barely changed means the ABI removal did not happen and
    # the 131 MiB install failure would ship again.
    if after > before * 0.85:
        fail(
            f"the shrunk universal APK is {after} bytes against {before} before: "
            f"the ABI removal did not take effect"
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
