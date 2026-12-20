# Security and privacy

This [AI-generated project](AI_DISCLOSURE.md) is a development preview. Review the code and test it on a spare device before relying on it for network-wide DNS.

## Root and port 53

DroidDNS checks the installed app’s signing certificate, the hashes of both native programs and the selected network. Starting port 53 requires local confirmation and SELinux in enforcing mode. A short-lived privileged helper binds the DNS sockets. The Android service and AdGuard Home run under the app’s normal user ID.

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

Optional Wi-Fi recovery requires Android location services and precise location permission. DroidDNS uses Wi-Fi identifiers in memory to recognize the approved network and access point during the current session. A change of network, access point or address requires review.

## Reporting vulnerabilities

Contact the project owner privately. If a confidential reporting channel is unavailable, request one without describing the vulnerability in public. Do not include real credentials, keys, device identifiers, network names or addresses, DNS logs, or unredacted screenshots. Use synthetic data for reproduction steps.
