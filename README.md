# Rivo VPN

Android VPN client supporting **DNSTT + SSH** tunneling with encrypted `.rivo` configuration export/import and offline per-device access tokens (`RIVO1-…`).

## Native `dnstt-client` Binaries (Local Development & CI)

Rivo VPN executes the upstream Go `dnstt-client` binary via `ProcessBuilder` from `context.applicationInfo.nativeLibraryDir` (`libdnsttclient.so`). Prebuilt binaries are **not** committed to the repository.

### Automated CI Builds
`.github/workflows/android.yml` automatically downloads the pinned upstream `dnstt` source (`b2e9bbc2d95a91a265dc43191c673085243040ce`, verified by SHA-256), cross-compiles `dnstt-client` sequentially for all four Android ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`), verifies that all four `lib/<abi>/libdnsttclient.so` entries are packaged compressed/extractable (`useLegacyPackaging = true`), and attaches signed release APKs on `v*` tags.

### Local Developer Setup
If you want to run real DNSTT tunnels in a local debug build without waiting for CI:

1. Obtain or cross-compile `dnstt-client` from commit `b2e9bbc2d95a91a265dc43191c673085243040ce` for Android (`GOOS=android`):
   - `app/src/main/jniLibs/arm64-v8a/libdnsttclient.so` (`GOARCH=arm64`)
   - `app/src/main/jniLibs/armeabi-v7a/libdnsttclient.so` (`GOARCH=arm GOARM=7`)
   - `app/src/main/jniLibs/x86_64/libdnsttclient.so` (`GOARCH=amd64`)
   - `app/src/main/jniLibs/x86/libdnsttclient.so` (`GOARCH=386`)
2. Place the compiled Go executables at those exact paths (even though named `.so`, they are standalone ELF executables; `packaging.jniLibs.useLegacyPackaging = true` in `app/build.gradle.kts` ensures Android extracts them to `nativeLibraryDir`).
3. If the binaries are absent in a local build, Rivo VPN fails honestly with `"dnstt client is not available on this device (processor type: <abi>)"` rather than faking a connection.
