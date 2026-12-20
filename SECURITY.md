# Security and privacy

This [AI-generated project](AI_DISCLOSURE.md) is a development preview. Review the code and test it on a spare device before relying on it for network-wide DNS.

## Root and port 53

DroidDNS checks the installed app’s signing certificate, the hashes of both native programs and the selected network. Port 53 requires SELinux in enforcing mode. Approve a manual start on the phone. The unreleased 0.4.13-dev build can also use a separate [saved approval](#saved-network-approval) after reboot. A short-lived privileged helper binds the DNS sockets. The Android service and AdGuard Home run under the app’s normal user ID.

> [!WARNING]
> A root manager grants permission to the **entire app identity**, including AdGuard Home. A vulnerability in a process running under that identity could compromise the device.

Use a build whose signing certificate you can verify. To revoke access, stop the server first and then remove the permission in the root manager. Revocation alone may leave already open connections active.

## Network boundaries

- Run DroidDNS only on a trusted network. Keep DNS and administration ports closed to the public internet. The app leaves router and firewall settings unchanged.
- The default configuration uses unencrypted DNS queries to Quad9. The external lookup test queries `example.org`. Review the upstream resolver and any filter list sources you choose.
- Local administration uses loopback port 8080. Optional HTTPS administration exposes the sign-in page to devices on the selected subnet on port 8443. Before entering credentials, match the browser certificate’s SHA-256 fingerprint to the value shown on the phone. Stop if they differ.
- DHCP and the engine’s independent updater are disabled. Update DroidDNS using a new APK signed with the same key.

## Data on the phone

The account and configuration live in private app storage. Query logging starts disabled. Query logs, statistics and exported settings can reveal sensitive information.

Wi-Fi recovery for a single session requires Android location services and precise location permission. It keeps Wi-Fi identifiers in memory for that session. A change of network, access point or address requires review.

## Saved network approval

The [published 0.4.12-dev APK](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.12-dev) supports session recovery only. In **0.4.13-dev (unreleased)**, [autostart](README.md#autostart-after-reboot) requires a separate opt-in on each phone while the Wi-Fi server is healthy on port 53. HTTPS needs its own approval while the LAN sign-in page is already enabled and verified.

- Enable DNS notifications, location services, precise location and, on Android 10 or later, background location. Android restricts access to Wi-Fi identifiers in the background. DroidDNS stores a keyed fingerprint of the network, access point and route in private app storage. The approval record contains no raw Wi-Fi identifiers. It does not collect GPS coordinates. Treat the saved approval as sensitive.
- Android must first make credential-encrypted storage available. A secure screen lock can require one unlock after reboot. DroidDNS installs no boot script or root-manager module and cannot approve root access for itself.
- The approval is tied to the installed version and its last update time. Approve autostart again after updating. DroidDNS allows one attempt per reboot and waits up to five minutes for two consecutive matching network checks.
- An automatic start keeps Wi-Fi recovery active and checks the approved connection throughout the session. If the network cannot be verified, do not rely on the phone for DNS. Check its status locally. Before using LAN administration, verify the HTTPS certificate again.
- Stopping the server in DroidDNS revokes the saved autostart approval. Disabling autostart alone leaves an active server running. Revoke the app’s root access and Android permissions separately if you no longer need them.

With autostart approved, a disconnected Wi-Fi radio may need help discovering a saved network while the screen is off. After at least 12 seconds of waiting, DroidDNS can request one brief display wake per connection attempt, including a later outage. Android can ignore this request. The wake lock expires within ten seconds and is released on connection or cancellation. DroidDNS leaves Wi-Fi settings and the screen lock unchanged. No extra root command is used.

## Reporting vulnerabilities

Contact the project owner privately. If a confidential reporting channel is unavailable, request one without describing the vulnerability in public. Do not include real credentials, keys, device identifiers, network names or addresses, DNS logs, or unredacted screenshots. Use synthetic data for reproduction steps.
