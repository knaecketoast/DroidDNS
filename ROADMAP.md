# DroidDNS roadmap to 1.0

The goal is to set up an older, rooted Android phone once and leave it beside the router for weeks. DNS should recover from routine interruptions without anyone touching the phone. If the app can no longer verify the approved network, it must stay offline and explain why.

**Starting point** · [0.4.13-dev](CHANGELOG.md) passed [10 unattended reboots per phone](docs/BUILD.md#reboot-results) on two specific configurations. At boot it waits up to five minutes for Wi-Fi. The milestones below describe planned work and future tests.

## 0.5.0 · Unattended recovery

- Recover when the approved Wi-Fi returns more than five minutes after the phone boots.
- Restart AdGuard Home after a process exit or repeated local DNS failures. Limit retries and increase the delay between attempts. Distinguish an upstream outage from a local failure.
- Recheck the approved network, address and permissions before restarting. Respect a manual stop, revoked access and the separate approval for HTTPS.
- Explain what failed and how to restore service when automatic recovery stops.

## 0.6.0 · Setup and everyday use

- Walk through a fresh installation with a first-time user. Guide them through root approval, Android permissions and optional autostart.
- Write a FRITZ!Box guide covering address reservation, DNS setup, verification from a client and how to restore the previous settings.
- Add backup and restore for the server configuration and verify that restored filtering works.
- Review the complete setup and administration flow in English and German.

## 0.7.0 · Quality and security

- Review root access, the port 53 helper, network restrictions and HTTPS administration. Seek an independent security review and document its scope and any gaps.
- Review and update dependencies and their notices. Investigate remaining lint warnings and document any that remain.
- Test upgrades with existing administrator accounts, blocklists and custom rules.
- Invite [compatibility reports](CONTRIBUTING.md#report-a-problem) from volunteers using other Android versions, ROMs and hardware. Keep verified configurations separate from expected compatibility.

## 1.0.0-rc.1 · Release candidate

Freeze features. Install the same signed universal APK on the Nubia X and LeEco Le Max 2. Keep a fallback resolver available and [probe each phone directly](docs/BUILD.md#test-on-the-local-network) from another device. Record the APK hash and results separately for each phone.

### Acceptance criteria

| Check | Target for each phone |
| --- | --- |
| Continuous operation | At least 7 consecutive days, ideally 14, with realistic blocklists and DNS traffic. |
| Availability | Zero unplanned service outages. Check allowed and blocked answers over both UDP and TCP on port 53. |
| Unattended boot | 20 successful starts in 20 reboots, including delayed Wi-Fi. No app launch or screen interaction. Record the lock configuration. |
| Recovery | Restore DNS after deliberate Wi-Fi interruptions, a boot delay longer than five minutes and an AdGuard Home process exit. Verify that a different network or revoked approval prevents restart. |
| Resource use | No sustained growth in memory use or abnormal temperature trend under comparable load. |
| Installation and updates | Complete fresh setup and an in-place upgrade. Verify login, filtering, settings retention and renewed autostart approval after the update. |
| Defects | Zero known critical issues. |

Run deliberate interruptions separately from the continuous test. Report downtime and recovery time for each scenario. Record any manual intervention and unresolved limitations.

## 1.0.0 · First stable release

After the candidate passes, commit the final version and follow the [official release checklist](docs/BUILD.md#official-release-checklist). Repeat the acceptance checks on the signed 1.0.0 APK on both phones. Publish that exact file with its checksums, matching sources, notices, results and known limitations.

[Current release history](CHANGELOG.md) · [Contributing](CONTRIBUTING.md) · [AI authorship](AI_DISCLOSURE.md)
