# Build DroidDNS from source

> AI-generated DroidDNS documentation

This repository includes the Android source code, build scripts, Gradle Wrapper, and [AdGuard Home integration](ENGINE.md). The first build downloads pinned dependencies from their upstream projects. You can build the app without a GitHub account, a connected phone, or API keys.

## Prerequisites

| Tool | Required setup |
| --- | --- |
| Host | Windows x64, PowerShell 7.3 or later, Git, `curl.exe`, and `tar.exe` |
| Java | JDK 25. Set `JAVA_HOME` to the JDK directory. |
| Android | SDK Platform 37, Build Tools 36.0.0, and NDK 30.0.16248370. Set `ANDROID_HOME` to the SDK directory. |
| Web interface | Node.js 24.21.0 with npm 11.19.0. Include development dependencies. |
| Go and Gradle | The scripts download Go 1.27.5 and Gradle 9.8.2 and verify their checksums. |

Use short paths without spaces for the SDK and the project. Install all required Android SDK components before the first build. Run the commands in PowerShell from the project root.

## First build and tests

```powershell
./scripts/Build-App.ps1 -RebuildEngine
```

This command builds AdGuard Home and the port binding helper for all three ABIs, checks the binaries against the [inventory](../engine/DEPENDENCIES.json), and runs the Android unit tests and lint checks. The universal debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Debug builds disable the privileged helper. To use port 53, build and sign a release APK.

If the engine is already built, run `./scripts/Build-App.ps1`. Once the Gradle distribution, dependencies, and engine are available locally, add `-Offline` to run Gradle in offline mode. Recheck all binaries after any engine change. Investigate unexpected checksum mismatches before updating the inventory.

## Sign a release for port 53

Use your own Android signing key. Keep the key and its backup outside the project. Updates to the same installation require the same signing identity. Enter passwords at the interactive prompts.

If you need a new key, use the JDK to create a separate keystore at a new path of your choice. Use a neutral project name for the public certificate.

```powershell
$store = Read-Host 'Full path to a new keystore outside the project'
& "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -keystore $store -alias droiddns -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=DroidDNS'
```

Calculate the SHA-256 fingerprint of the **public certificate**. For an existing keystore, enter the actual alias of the signing key. The build embeds only the fingerprint. Before invoking the port binding helper, DroidDNS compares that fingerprint with the signing certificate of the installed app.

```powershell
$store = Read-Host 'Path to the keystore'
$alias = Read-Host 'Key alias'
New-Item -ItemType Directory -Force artifacts | Out-Null
& "$env:JAVA_HOME/bin/keytool.exe" -exportcert -keystore $store -alias $alias -file artifacts/signer.cer
if ($LASTEXITCODE) { throw 'Certificate export failed.' }
$fingerprint = (Get-FileHash -Algorithm SHA256 -LiteralPath artifacts/signer.cer).Hash.ToLowerInvariant()
./scripts/Build-App.ps1 -Release -SignerSha256 $fingerprint
```

Sign the universal APK and verify it against the same fingerprint.

```powershell
$unsigned = 'app/build/outputs/apk/release/app-release-unsigned.apk'
$apk = 'artifacts/DroidDNS-universal-release.apk'
& "$env:ANDROID_HOME/build-tools/36.0.0/apksigner.bat" sign --ks $store --ks-key-alias $alias --v4-signing-enabled false --out $apk $unsigned
if ($LASTEXITCODE) { throw 'Signing failed.' }
./scripts/Test-UniversalApk.ps1 -Apk $apk -SignerSha256 $fingerprint
```

The verification script checks the signature, package ID, file size, manifest, CPU architectures, ELF alignment, and integrity of the embedded executables. Then test the signed release on a dedicated device that is already rooted.

## Test on the local network

Use a second computer on the same network. At the prompt, enter the private address shown in the app. For the HTTPS test, enable web administration on the LAN and copy the fingerprint of the **HTTPS certificate shown by the running app**. This certificate is independent of the APK signing certificate.

```powershell
$address = Read-Host 'Local IPv4 address of the test device'
node tests/dns.mjs $address 53 engine 1 2
$pin = Read-Host 'HTTPS fingerprint shown in the app (colon-separated SHA-256)'
node tests/lan-admin.mjs $address $pin
```

The DNS test expects the built-in test rules and checks external resolution of `example.org`. The HTTPS test checks the certificate, the redirect to the sign-in page, both license pages, and access restrictions without credentials. Follow the [privacy guidance](../SECURITY.md) when sharing test results.

## License texts and corresponding source

Gradle verifies the reviewed notices and packages them as local app assets. After rebuilding the engine, run the [license checks](LICENSING.md) as well. To collect a separate, readable copy of the notices, run `node scripts/Collect-Notices.mjs --collect`. Before publishing, confirm that the corresponding source matches the specific build and review any outstanding checks.

Run `node scripts/Collect-Sources.mjs` to verify the source index. See [Obtaining the corresponding source](SOURCES.md) for download instructions. The [GPL terms](LICENSING.md) apply both to the free project download and to copies distributed by others.
