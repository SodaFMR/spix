# Security

## Reporting a problem

Report security problems through the [private form](https://github.com/SodaFMR/spix/security/advisories/new) on GitHub. Only you and the people who maintain Spix can read the report. Issues are public, so please do not use them for this.

Include the version of Spix, the phone, the version of Android and the steps to see the problem. Leave your Groq key out of the report. If a key has been exposed, delete it in the [Groq console](https://console.groq.com/keys) first.

These are examples of what to report:

- Another app can read the Groq key, the history or the recordings.
- Audio or text goes somewhere that [PRIVACY.md](PRIVACY.md) does not list.
- Another app can make Spix record or type.
- Spix types in a password field, or reads one.

## Versions with fixes

Fixes go into a new version, and earlier ones are not updated. “Update Spix”, in the app's settings, looks for the latest one.

Before installing an APK from anywhere other than [Releases](https://github.com/SodaFMR/spix/releases), [check its certificate](docs/installation.md#checking-the-apk).
