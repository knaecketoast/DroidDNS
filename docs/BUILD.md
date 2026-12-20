# Build DroidDNS from source

> AI-generated DroidDNS documentation

This repository includes the Android source code, build scripts, Gradle Wrapper, and [AdGuard Home integration](ENGINE.md). The first build downloads pinned dependencies from their upstream projects. You can build the app without a GitHub account, a connected phone, or API keys.

This guide covers **0.4.13-dev** (version code 22). Use the [tagged source tree](https://github.com/knaecketoast/DroidDNS/tree/v0.4.13-dev) and the [matching external source guide](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/SOURCE-GUIDE.md). Your own signing key produces a different signature.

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

## Official release checklist

Use this sequence for every official release, including development builds.

For the 1.0 release candidate and the final 1.0 APK, also apply the [acceptance criteria in the roadmap](../ROADMAP.md#acceptance-criteria).

1. **Commit first.** Review and commit the source, dependencies, version name and code, notices and build scripts. Start from a clean Git checkout. Record the full commit ID with `git rev-parse HEAD` and confirm that `git status --porcelain` prints nothing.
2. **Build and sign once.** Run the unit tests and lint, verify the engine inputs and [sign the universal APK](#sign-a-release-for-port-53). Run the APK verifier, then check the embedded Git revision below. Record the APK SHA-256 alongside the commit ID and signing certificate fingerprint.
3. **Test the same file on both phones.** Keep a fallback resolver available. Stop both servers, update both existing installations with the same signed APK and verify the installed hashes before testing. Run the [network checks](#test-on-the-local-network) and relevant [reboot tests](#test-autostart-after-reboot) on the Nubia X and LeEco Le Max 2. Record results for each phone separately.
4. **Tag the tested commit.** Confirm the commit is on `main` and the release tag resolves to that exact ID. Prepare the source archive from that tag and complete the [release checks](LICENSING.md#checks-for-each-release). Put final hashes and results in the release notes or a follow-up documentation commit. Keep the tag on the tested source.
5. **Publish the tested file.** Compare its SHA-256 with the value recorded before device testing. Upload that signed APK unchanged with checksums, source, source guide and notices. Download the public assets without signing in and verify their hashes.

Stop on a missing or mismatched revision, a hash mismatch or a failed check. If the build inputs change, commit the fix and start again. Any rebuilt or re-signed APK must pass verification and both device tests again.

### Check the embedded revision

Run this in the clean build checkout after signing, using `$apk` from the signing instructions. A source ZIP lacks the Git metadata required for this official release check.

```powershell
$commit = git rev-parse --verify HEAD
if ($LASTEXITCODE -ne 0 -or !$commit) { throw 'Cannot identify the build commit.' }
$changes = git status --porcelain
if ($LASTEXITCODE -ne 0 -or $changes) { throw 'Expected a clean checkout.' }
$zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $apk).Path)
try {
    $entry = $zip.GetEntry('META-INF/version-control-info.textproto')
    if (!$entry) { throw 'Missing APK version control metadata.' }
    $reader = [IO.StreamReader]::new($entry.Open())
    try { $metadata = $reader.ReadToEnd() } finally { $reader.Dispose() }
    if ($metadata -cnotmatch ('(?m)^\s*revision:\s*"{0}"\s*$' -f $commit)) {
        throw 'APK revision differs from the build commit.'
    }
} finally { $zip.Dispose() }
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
```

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

## Test autostart after reboot

**Test plan for 0.4.13-dev.** See the [measured subset](#reboot-results) below. Use the same signed universal APK on each test phone. Keep a working fallback resolver. Test directly from a second device before changing the router.

| Test | Expected result |
| --- | --- |
| Reboot with autostart off | No automatic DNS or HTTPS listener. |
| [Enable autostart](../README.md#autostart-after-reboot) on a healthy Wi-Fi session, then reboot without opening the app | Check before and after the first unlock. DNS starts only once Android releases credential-encrypted storage and the approved connection is verified. Run both UDP and TCP checks above. |
| Repeat with and without separate HTTPS approval | Port 8443 stays closed without approval. With approval, repeat the certificate and access checks above. |
| Delay Wi-Fi, then interrupt it after a successful start | Check the wait status and retry with the approved access point, address and route. Verify that DNS pauses during the interruption and recovers when the same connection returns. |
| Keep Wi-Fi unavailable for more than five minutes after the wait begins, then reconnect | The wait ends. Reconnecting alone does not start the server. Check that a manual start works. |
| Update the APK with autostart enabled, then reboot | The earlier approval cannot trigger a start. Confirm that a new approval works after the next reboot. |
| Change the access point or address, or remove a required permission before reboot | Verify that the server does not start on an unverified network. Check the local status. Include root, precise and background location, notifications and local network access where applicable. |
| Disable autostart while running or waiting | A running server continues. A pending start is canceled. The next boot does not start the server. |
| Stop the server in DroidDNS, then reboot | The saved approval is revoked. Neither DNS nor HTTPS starts. |

Record the Android and root manager versions, whether an unlock was necessary, and time to the first successful external UDP and TCP responses. A screen-off check during a running session cannot establish reboot recovery. Test power restoration separately because some phones remain in charging mode.

### Reboot results

The same signed 0.4.13-dev universal APK (version code 22) ran on both ARM64 phones with Magisk 31.1 and SELinux enforcing. The devices used USB power and a swipe lock with no PIN, password or pattern. Both had an existing administrator account, saved Wi-Fi and root approval. Autostart and LAN HTTPS were enabled in the app. Neither the app nor the test harness dismissed the lock screen during the measured boots.

| Test on the final APK | Nubia X · Android 15 | LeEco Le Max 2 · Android 11 |
| --- | --- | --- |
| Ordinary reboots with Wi-Fi available | 9/9 | 9/9 |
| External DNS success, minimum / median / maximum | 43.3 s / 45.4 s / 46.7 s | 49.7 s / 51.9 s / 52.0 s |
| Boot with Wi-Fi disabled for about 62 seconds | Passed, 10.6 s after Wi-Fi returned | Passed, 10.5 s after Wi-Fi returned |
| Wi-Fi interruption during a running session | Same process, 5.3 s to recover | Same process, 12.4 s to recover |

The host triggered real Android reboots over USB and checked for a service outage. For each ordinary run, time starts at the reboot request and ends at the first successful set of six external DNS checks. The host queried the phone directly for the local test answer, a blocked domain and an upstream domain over UDP and TCP on port 53. It then checked the pinned HTTPS certificate, sign-in page, both license pages and unauthenticated access controls on port 8443. The boot counter and boot identifier changed. The service was in the foreground with the keyguard still showing. No client opened the Android app to start the server.

In the delayed-network test, the host restored Wi-Fi via USB after checking the waiting service. The access point and router settings were unchanged. The power manager recorded a short display wake on both phones. Neither required a swipe. In a separate check on an earlier 0.4.13-dev test build, stopping the server disabled autostart and both phones stayed offline for DNS and HTTPS after reboot.

These measurements cover Android reboots on two configurations. They do not establish automatic power-on after shutdown, availability before unlocking an encrypted user profile, or reliability on other ROMs. Test each device before depending on it as the sole resolver.

## License texts and corresponding source

Gradle verifies the reviewed notices and packages them as local app assets. After rebuilding the engine, run the [license checks](LICENSING.md) as well. To collect a separate, readable copy of the notices, run `node scripts/Collect-Notices.mjs --collect`. Before publishing, confirm that the corresponding source matches the specific build and review any outstanding checks.

Run `node scripts/Collect-Sources.mjs` to verify the source index. See [Obtaining the corresponding source](SOURCES.md) for download instructions. The [GPL terms](LICENSING.md) apply both to the free project download and to copies distributed by others.
