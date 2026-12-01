# Rivo VPN

Android VPN client supporting **DNSTT + SSH** tunneling plus a full set of modern protocols
(SSH, VLESS/Reality, VMess, Trojan, Shadowsocks incl. 2022, Hysteria2, TUIC, WireGuard, SOCKS/HTTP
proxy and raw sing-box JSON), with encrypted `.rivo` configuration export/import and offline
per-device access tokens (`RIVO1-…`).

Supported from **Android 6.0 (API 23)** to the latest Android release.

## Engines

| Protocol | Engine | Native artifact |
|---|---|---|
| DNSTT + SSH (unchanged) | Go `dnstt-client` + JSch SSH | `libdnsttclient.so` |
| SSH | JSch SSH half of the DNSTT engine | (pure JVM) |
| VLESS, VMess, Trojan, Shadowsocks/2022, Hysteria2, TUIC, WireGuard, SOCKS, HTTP, RAW JSON | sing-box | `libsingbox-core.so` |

Only **one** extra core is added: sing-box. Both native artifacts are shipped as ELF executables
named `*.so` inside `jniLibs` for **all four ABIs** (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`);
`packaging.jniLibs.useLegacyPackaging = true` makes Android extract them to `nativeLibraryDir`,
where they are executed through `ProcessBuilder`. That keeps a single copy of each core per ABI
(no gomobile/JNI duplication), keeps 32-bit devices working, and reuses the existing log pipeline
and TUN relay for both engines.

### ShadowsocksR

sing-box has no ShadowsocksR outbound. Instead of adding a second full core, the app reports SSR as
unsupported with an honest error (the editor still stores SSR configs and their
protocol/obfs parameters, and `.rivo`/QR sharing keeps them). See `SingBoxConfigBuilder` —
`outboundFor()` throws a descriptive message for `ConfigSubtype.SSR`.

## Native binaries (local development & CI)

Prebuilt binaries are **not** committed.

### Automated CI builds (`.github/workflows/android.yml`)

1. Downloads the pinned upstream `dnstt` source (`b2e9bbc2d95a91a265dc43191c673085243040ce`,
   SHA-256 verified) and cross-compiles `dnstt-client` for the four Android ABIs.
2. Downloads the pinned official **sing-box `1.14.6`** release archive per ABI and verifies each
   with `sha256sum -c` against the digests pinned in the workflow env
   (`SING_BOX_SHA256_ARM64/ARMV7/AMD64/386`), then copies `sing-box` to
   `app/src/main/jniLibs/<abi>/libsingbox-core.so`.
3. Runs **`Run unit tests`** (`:app:testDebugUnitTest`) and **`Run Android Lint`**
   (`:app:lintDebug`) as two separate steps so a failure is attributed correctly.
4. Builds the universal debug APK, verifies that **both** cores are present, deflated and
   non-empty for all four ABIs, then builds **per-ABI split APKs** (`-PsplitApks=true`) and
   prints every APK size.
5. On `v*` tags: **one signed APK per device family**, not a zip. `assembleRelease` runs with
   `-PsplitApks=true`, and `.github/scripts/release-apks.py` verifies every APK (both cores
   deflated for its ABI, valid signature, not the debug certificate, all APKs sharing one
   signing identity), renames it after the devices it runs on, and writes a
   `sha256sum`-compatible checksum beside it:

   | Release asset | Runs on |
   |---|---|
   | `rivo-vpn-<tag>-arm64-v8a-most-phones.apk` | 64-bit ARM phones — effectively every phone since ~2017 (Galaxy S8+, all Pixels, Xiaomi/Realme/Oppo/Vivo/OnePlus…) |
   | `rivo-vpn-<tag>-armeabi-v7a-older-32bit-phones.apk` | older 32-bit ARM phones and low-end entry-level handsets |
   | `rivo-vpn-<tag>-x86_64-emulators-and-x86-tablets.apk` | Android Studio / BlueStacks emulators, rare Intel/AMD tablets |
   | `rivo-vpn-<tag>-x86-old-32bit-emulators.apk` | old 32-bit x86 emulators only |
   | `rivo-vpn-<tag>-universal-any-device-bigger-download.apk` | any device, ≈150 MiB — only if the ABI is unknown |

   The release body is generated from `docs/release-devices.md` (Bengali + English), so the
   download page itself explains which file belongs to which device, how to verify the
   checksum, and the signer fingerprint. Nothing is ever delivered as a zip: a zip cannot be
   installed by opening it on the phone.

To re-pin sing-box, run the workflow manually (`workflow_dispatch`) — the
`Compute pinned sing-box SHA-256 digests` step downloads the four archives and prints their
digests; paste them into the `SING_BOX_SHA256_*` env keys.

### Local developer setup

1. Cross-compile `dnstt-client` from commit `b2e9bbc2d95a91a265dc43191c673085243040ce`
   (`GOOS=android`) and place it at `app/src/main/jniLibs/<abi>/libdnsttclient.so`
   with `GOARCH=arm64` (arm64-v8a), `GOARCH=arm GOARM=7` (armeabi-v7a),
   `GOARCH=amd64` (x86_64) and `GOARCH=386` (x86).
2. Download `sing-box-1.14.6-android-{arm64,arm,amd64,386}.tar.gz` from the official release and
   place the `sing-box` binary at `app/src/main/jniLibs/<abi>/libsingbox-core.so`
   (`chmod +x`, it is an ELF executable despite the `.so` suffix).
3. If a binary is missing in a local build, Rivo VPN fails honestly with
   `"dnstt client is not available on this device (processor type: <abi>)"` or
   `"sing-box core is not available on this device (processor type: <abi>)"`
   instead of faking a connection.

## Tests

Unit tests (`app/src/test`) cover, among others (97 tests, 19 classes):

* `ShareLinkCodecTest` — one valid and one invalid share link per protocol, plus format round-trips.
* `SingBoxConfigBuilderTest` — the generated sing-box document is parsed back with a JSON parser and
  the key fields are asserted for every sing-box backed protocol.
* `ProtocolModelTest` — protocol-aware duplicate detection, Shadowsocks/Proxy sub-type switching,
  per-protocol validation and the untouched DNSTT validation.
* `NewProtocolPersistenceRobolectricTest` — Room `MIGRATION_4_5` (additive, DNSTT rows untouched) and
  a database round-trip for every protocol, plus `.rivo` lock/message propagation for new protocols.
* `SelectProtocolUiRobolectricTest` — the eleven Select Protocol cards and the DNSTT editor
  remaining the original screen.
* `ImportFlowHeadlessTest` — the whole import flow as `ImportDialogHost` drives it (password, open,
  recipient, access denied, expired, empty, corrupt, duplicate, share-link paste, locked+message).

One test is intentionally skipped: Compose `AlertDialog` never reaches an idle state under
Robolectric's test clock, so dialog *rendering* cannot be asserted in unit tests (the import
dialog's behaviour is covered headlessly, above). Driven UI checks for dialogs stay in the owner's
device checklist.

Robolectric runs on a 411×891 dp phone viewport (`app/src/test/resources/robolectric.properties`)
and CI pre-downloads its `android-all` runtime, so the suite is deterministic on a clean runner.

Real server/device connection tests cannot run in CI and are the owner's responsibility.
