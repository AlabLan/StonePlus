# Security Policy

[中文](./SECURITY.md) | English

## Supported Versions

| Version | Supported |
|---|---|
| Latest on the `main` branch | ✅ Supported |
| Older versions | ❌ Not supported (please upgrade to the latest) |

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public issues.**

Please report privately via the repository's [Security Advisory](https://github.com/AlabLan/StonePlus/security/advisories/new), including:

- Vulnerability type and scope of impact
- Steps to reproduce
- Affected versions / commits
- Any mitigations you are already aware of (if any)

I will confirm and fix the issue as soon as possible after receiving the report. Once the fix is out, you will be credited in the advisory and the Release Notes.

## Security Notes for Deployers

StonePlus is an operations tool; its security boundary depends on how it is deployed:

- **AES key**: `STONE_PLUS_AES_KEY` must be generated with `openssl rand -hex 16` and stored carefully. A leaked key means every host password is leaked; a lost key means all stored passwords can no longer be decrypted.
- **No authentication out of the box**: register an admin account and approve it right after the first startup — do not expose an unapproved instance to the public internet.
- **SSH credentials**: the platform decrypts host passwords to log in over SSH. Use least-privilege accounts on the hosts, not root.
- **Listen only on the interfaces you need**: by default it listens on all interfaces; narrow this with `server.address`.
- **No built-in TLS**: when exposing it publicly, put a reverse proxy with a certificate in front of it.

## About This Repository

This is a personally maintained open-source project with no commercial SLA. Please assess the risks before using it in production.
