![DroidDNS · Home DNS on rooted Android](docs/droiddns.svg)

<p align="center">
  <strong>Release 0.4.13-dev</strong> &nbsp;·&nbsp; Android 8.0+ &nbsp;·&nbsp; Root required &nbsp;·&nbsp; English &amp; German &nbsp;·&nbsp; GPLv3
</p>

<p align="center">
  <a href="https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.13-dev">Download</a> &nbsp;·&nbsp;
  <a href="#get-started">Get started</a> &nbsp;·&nbsp;
  <a href="#autostart-after-reboot">Autostart</a> &nbsp;·&nbsp;
  <a href="#compatibility">Compatibility</a> &nbsp;·&nbsp;
  <a href="docs/BUILD.md">Build an APK</a> &nbsp;·&nbsp;
  <a href="SECURITY.md">Security</a> &nbsp;·&nbsp;
  <a href="ROADMAP.md">Roadmap</a> &nbsp;·&nbsp;
  <a href="CONTRIBUTING.md">Contribute</a>
</p>

**DroidDNS turns an older, rooted Android phone into a DNS server for your home network.** Install one APK, set up filtering on the phone and enter its local IP address in your router’s DNS settings. The phone can sit beside your router and handle DNS for the devices that use it, without a computer running alongside it.

> [!IMPORTANT]
> **AI-generated project**
>
> [AI generated](AI_DISCLOSURE.md) all DroidDNS-specific code, integration changes, tests, documentation and artwork under human direction. [AdGuard Home](https://github.com/AdguardTeam/AdGuardHome/tree/v1.0.2) and other [third-party components](THIRD_PARTY_NOTICES.md) remain the work of their respective authors. This development build has not been independently security-audited. Review the [root permissions](SECURITY.md) before trying it.

**New in [0.4.13-dev](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.13-dev)** · [Autostart](#autostart-after-reboot) can bring DNS back after an Android reboot without opening the app. It checks the approved Wi-Fi access point and address first. You can also choose to restore HTTPS administration.

## Why use an old phone?

An older phone already has Wi-Fi and a screen for setup. Many models can still handle DNS for a home network. If the device can be rooted and still runs reliably, it can take over when your usual DNS server is down, or become your everyday resolver after testing.

| On the phone | On the network |
| --- | --- |
| Check whether the Android build, network and root manager support server mode. | Answer DNS requests on standard **UDP and TCP port 53**. The router only needs the phone’s address. |
| Choose your language and create your own administrator account. | Manage blocklists, custom rules, upstream resolvers and statistics in AdGuard Home. |
| Monitor service health, battery level and temperature. | Optionally manage the server from another device on the trusted subnet over **HTTPS on port 8443**. |
| Choose Wi-Fi recovery or [autostart after reboot](#autostart-after-reboot). | Restore DNS when the approved Wi-Fi access point and address return. |

### How filtering works

When a device asks for a domain, AdGuard Home checks the request against your rules. It answers blocked requests locally and can forward allowed lookups to your chosen upstream resolver. DNS filtering works at the domain level. It cannot remove individual page elements or reliably block ads served from the same domain as the content.

Only clients using this resolver receive its filtering. A different IPv6 resolver, a VPN or an application using its own encrypted DNS can bypass it.

## Get started

**[Download the signed universal APK](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/DroidDNS-0.4.13-dev-universal-release.apk)** · [Checksums](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/SHA256SUMS) · [Release notes](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.13-dev) · [Project source](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/DroidDNS-0.4.13-dev-source.zip) · [External sources](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/SOURCE-GUIDE.md)

DroidDNS 0.4.13-dev is a development build. Test it on a spare device before using it as your network’s only resolver. The [build guide](docs/BUILD.md) explains how to build and sign your own APK.

**Upgrading from 0.4.12-dev?** Keep a fallback DNS service available. Stop the server, install the signed APK over the existing app and start DNS manually. Your account and filter settings stay on the phone. [Set up autostart](#autostart-after-reboot) if you want DNS to return after a reboot. Approve it again after each app update.

<details>
<summary>Verify the download and signing certificate</summary>

Compare the APK’s SHA-256 with the value below or the [checksum file](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/SHA256SUMS). The public signing certificate is the same one used for 0.4.12-dev.

| SHA-256 | Value |
| --- | --- |
| Universal APK | `c3fa8f992a435b760bc1ced1fb4b4271292afa960442a9431c11b97813fa14ef` |
| Signing certificate | `66747f7ab69a1b07f1eb2f006cc594c7ed16ab7678da65458208d766a126945c` |

The signing certificate is named `DroidDNS Local Preview`. The HTTPS certificate shown on the phone is separate.

</details>

1. **Prepare a spare phone.** Choose a device with a healthy battery and a maintained Android build. Root it separately before setup. DroidDNS does not unlock bootloaders, flash firmware or install a root manager.
2. **Create your account.** Install the APK in the primary Android profile. Choose English or German, then set a username and a password of at least 16 characters. The same account works in the browser.
3. **Choose the server address.** Select the phone’s private Wi-Fi or Ethernet IPv4 address. Confirm the subnet and reserve the address in your router so it stays stable.
4. **Choose how to manage it.** For browser access, enable **Manage AdGuard Home over HTTPS on your network**. For automatic recovery after Wi-Fi loss, enable the separate resume option. This requires Android location services and precise location permission to identify the network.
5. **Authorize and start.** Tap **Set up root access**. With Magisk 31.1, **Open Magisk** takes you to the Superuser tab. If necessary, tap **+**, find DroidDNS and verify the package ID `io.droiddns.app`. Return to DroidDNS, select **Review start** or **Start DNS server**, check the address and tap **Confirm start**.
6. **Configure filtering.** Open AdGuard Home on the phone or use the HTTPS address shown in the app. Before signing in from another device, compare the certificate’s SHA-256 fingerprint with the one on the phone. Add your preferred filter lists. A fresh setup includes only two test rules.
7. **Test before switching the router.** From another device, [verify DNS over UDP and TCP](docs/BUILD.md) and check a blocked domain. Save your old DNS settings, then enter the phone’s local address wherever your router configures DNS for your network.

> [!WARNING]
> Root access applies to the whole app, including the bundled server. DroidDNS uses a short-lived helper to bind port 53. Keep DNS and the administration interface on a trusted network. Do not forward these ports to the internet.

## Compatibility

The goal is broad support for rootable Android hardware, especially older phones. DroidDNS checks capabilities at runtime. There is no model allowlist.

| Requirement | Current support |
| --- | --- |
| System | Android 8.0 or later, primary profile, SELinux enforcing |
| CPU | One universal APK for `arm64-v8a`, `armeabi-v7a` and `x86_64` |
| Server | Working root access and the ability to bind UDP and TCP port 53 |
| Network | Private IPv4 address with a subnet prefix from /16 to /30 |
| Diagnostics | Port 8053 works without root. A router that accepts only an IP address needs server mode on port 53. |

### Tested devices

Both phones completed **10 out of 10 reboots** with DNS and HTTPS available without a swipe or app launch. Nine runs started with Wi-Fi available. In one run, Wi-Fi was unavailable for about a minute. Both phones used ARM64, Magisk 31.1 and a swipe lock with no PIN, password or pattern.

| Device | Operating system | Median time to DNS¹ | DNS and HTTPS after Wi-Fi returned² |
| --- | --- | ---: | ---: |
| LeEco Le Max 2 (LEX820) | LineageOS 18.1 · Android 11 | 51.9 s | 10.5 s |
| Nubia X (NX616J) | LineageOS 22.2 · Android 15 | 45.4 s | 10.6 s |

¹ From the reboot request to six successful external DNS checks over UDP and TCP in the nine ordinary runs.

² From restoring Wi-Fi in the delayed-network test.

See the [test procedure and results](docs/BUILD.md#reboot-results). Other devices, architectures and secure lock configurations still need field testing.

## Autostart after reboot

**Autostart is off by default.** Set it up separately on each phone.

1. Start DNS on port 53 on your trusted Wi-Fi. Wait for a healthy server and successful UDP and TCP checks. You can set up autostart even if you left Wi-Fi recovery off for this session.
2. Under **Autostart after reboot**, tap **Set up autostart**. Enable DNS notifications and Android location services. Allow precise location and, where required, choose **Allow all the time** in Android settings. Allow local network access if requested. DroidDNS uses location permission to [verify your Wi-Fi](SECURITY.md#saved-network-approval) in the background. It does not collect GPS coordinates.
3. Tap **Review autostart**. To restore HTTPS too, select **Also start HTTPS administration on the LAN**. This separate option is off by default and requires HTTPS to be running and verified. Tap **Enable autostart**.

After reboot, Android must first make the app’s storage available. **A PIN, password or pattern can require one unlock.** A phone that only charges when power returns still needs someone to turn it on.

DroidDNS waits up to five minutes for the approved Wi-Fi connection. If Wi-Fi is on but disconnected, the screen may briefly light up once to help Android discover the access point. The lock screen stays in place. If the wait expires, check the connection and start DNS manually. During an approved session the same recovery can help after a Wi-Fi interruption.

**Disable autostart** cancels a pending start and leaves a running server active. **Stop and disable autostart** also stops the server. To use autostart again, approve it on the phone.

## Running it day to day

- **Keep a fallback.** If the phone is unavailable, clients relying on it may lose name resolution. Keep a way to restore your previous DNS configuration.
- **Test a reboot.** After setup, leave the phone untouched and [check DNS from a second device](docs/BUILD.md#test-on-the-local-network). Keep track of any step that requires an unlock.
- **Look after the battery.** If the phone supports a charging limit, we recommend 80% for continuous use on external power. DroidDNS reports battery status and temperature and leaves charging controls to the device.
- **Update deliberately.** Use a new APK signed with the same key. If you use autostart, approve it again after updating. The bundled engine’s self-updater and DHCP server are disabled.

## Contribute and fork

The [roadmap to 1.0](ROADMAP.md) starts with recovery after a DNS process failure or a long wait for Wi-Fi at boot. It also describes how we plan to test the first stable release.

DroidDNS is an independent, non-commercial community project. We offer our version free of charge. Contributions, translations, compatibility reports and forks are welcome. Read the [contribution guide](CONTRIBUTING.md) and remove private details before sharing a report.

| For developers | For reviewers |
| --- | --- |
| [Release history](CHANGELOG.md) | [Reboot tests](docs/BUILD.md#reboot-results) |
| [Build and sign](docs/BUILD.md) | [Security and privacy](SECURITY.md) |
| [Engine integration and tests](docs/ENGINE.md) | [AI authorship and review scope](AI_DISCLOSURE.md) |
| [External sources](docs/SOURCES.md) | [Licensing review](docs/LICENSING.md) |

## License

Copyright © 2026 DroidDNS contributors. DroidDNS is distributed under the [GNU General Public License, version 3](LICENSE) (GPL-3.0-only), without warranty to the extent permitted by law. The GPL also permits commercial use and resale by others. If you distribute a modified build, preserve the required notices, identify and date your changes, and provide the corresponding source as required by the license.

DroidDNS includes a modified version of AdGuard Home v1.0.2. The [third-party notices](THIRD_PARTY_NOTICES.md) describe the changes dated 20 December 2026 and the licenses of the individual components. DroidDNS is independent of AdGuard. This server app (`io.droiddns.app`) is unrelated to the [similarly named Maven library](https://central.sonatype.com/artifact/com.zaneschepke/droiddns).
