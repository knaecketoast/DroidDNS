# Contributing to DroidDNS

We welcome fixes, translations, documentation, tests and compatibility reports. A useful contribution might be as small as explaining which step failed on an older Android build.

The initial DroidDNS implementation and documentation are [AI-generated](AI_DISCLOSURE.md). Please describe any AI assistance used for your contribution and explain how you checked the result.

## Send a change

1. Read the [build guide](docs/BUILD.md) and [security model](SECURITY.md). Work in your own fork or an authorized branch.
2. Keep the change focused. Detect device capabilities at runtime and avoid hard-coded device names, network details and installation paths.
3. Add a test for changed behavior. Keep English and German strings in sync, including format arguments.
4. Run unit tests and lint. For engine changes, run the [native and web checks](docs/ENGINE.md) and verify the inventory and notices.
5. Inspect `git diff --cached --stat` and `git diff --cached`. Open a pull request describing the change, its purpose, your tests and any new dependencies or assets.

## Prepare an official release

Follow the [release checklist](docs/BUILD.md#official-release-checklist) for every official APK, including development releases. Commit first, build and sign once, test that file on both phones and publish the exact bytes that passed.

## Report a problem

Include the DroidDNS version, Android version, CPU architecture, root manager, expected outcome and what happened. For network issues, say whether local diagnostics, UDP and TCP on port 53, and HTTPS administration work separately. Use invented examples and remove credentials and identifying details. Follow the [private reporting guidance](SECURITY.md) for security issues.

## Licenses and forks

- Submit only work you are entitled to share. By submitting original project code for inclusion, you offer it under the [GNU GPL version 3](LICENSE) (GPL-3.0-only). You retain your copyright.
- Include sources, versions, licenses and required notices for third-party code, data, translations, fonts and graphics. Preserve existing credits and update the [notice directory](THIRD_PARTY_NOTICES.md). Check rights to any marks shown in images.
- Record the date and scope of changes to third-party sources and mark modified files where required. Added restrictions such as personal use only or a ban on resale conflict with distribution of the combined program under the GPLv3.
- Forks are welcome. You decide whether to offer your changes upstream. When sharing a fork, follow the [license and source requirements](docs/LICENSING.md), identify the distributor and use your own signing key. Avoid implying official endorsement. A separate side-by-side installation also requires a distinct package ID and corresponding configuration changes.

## Keep private files out of Git

Store signing keys and credentials outside the repository. Commit only project sources, tests, necessary build files, notices and neutral documentation. Leave APKs, generated server settings, device images and diagnostic exports out of commits. The ignore rules do not remove secrets from files Git already tracks.
