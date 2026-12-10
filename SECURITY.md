# Security policy

Sentinel sits in front of every login, so a vulnerability in it can open a server to account
theft. Please report it privately.

## Reporting

Use GitHub's private reporting: **Security → Report a vulnerability** on this repository, or
[open an advisory](https://github.com/MrRoxandi/Sentinel/security/advisories/new) directly.
Do not open a public issue, and do not post details in Discord or Telegram chats.

Include the Sentinel version, the platform, what an attacker needs (a password, a linked
messenger account, network access to the server) and the steps to reproduce.

## What to expect

| Step | Within |
| --- | --- |
| Acknowledgement | 3 days |
| Assessment and a planned fix date | 7 days |
| Fixed release for a critical issue (login without the second factor, account takeover) | 14 days |

You are credited in the release notes unless you ask not to be. The advisory is published
together with the fixed release.

## Supported versions

Only the latest minor release gets security fixes. Upgrading within a major version never
needs a configuration change.

| Version | Security fixes |
| --- | --- |
| 2.2.x | yes |
| 2.1.x and older | no, upgrade |

What Sentinel defends against and what it does not is described in the
[threat model](docs/development/threat-model.md).
