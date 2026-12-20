# AI authorship and review scope

**DroidDNS is an AI-generated project.** A human project owner set the goals, made product decisions, provided test hardware and directed development. OpenAI Codex generated the original DroidDNS implementation and project materials under that direction.

## What AI generated

- The Android interface and service logic, native port helper, integration code and patches specific to DroidDNS.
- Build scripts, tests, checks for third-party components, and the summaries of test and license findings.
- Project documentation, translations, the Android app icon and the artwork in this repository.

The owner supplied the product requirements. Physical device setup and testing included human interaction and automated checks. The [README](README.md#tested-devices) identifies which version was actually tried on hardware.

## What comes from other projects

AdGuard Home, its dependencies, the Go runtime, Android libraries, fonts, Gradle Wrapper and other upstream components come from their original authors. Their licenses, copyright notices and attribution requirements remain in effect. See the [third-party notices](THIRD_PARTY_NOTICES.md) and [source index](licenses/SOURCES.json).

## What still needs review

The [first public release, 0.4.12-dev](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.12-dev), is a development build. The unreleased 0.4.13-dev changes include AI-generated autostart logic, documentation and a [device test matrix](docs/BUILD.md#test-autostart-after-reboot). The [reboot results](docs/BUILD.md#reboot-results) cover two specific phones and configurations.

Passing tests do not establish security, compatibility with every Android build, or legal clearance for distribution. No independent security audit or legal sign-off is claimed.

Reviewers can start with the [root and network boundaries](SECURITY.md), inspect the [changes to AdGuard Home](docs/ENGINE.md), and check the [license and source obligations](docs/LICENSING.md). Please report missing attribution or incorrect claims as well as code defects.

This statement covers the initial project snapshot and the 0.4.13-dev work described above. Later contributors should document their own use of AI in their pull requests so readers can distinguish later work from this baseline.
