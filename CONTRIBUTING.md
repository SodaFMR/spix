# Contributing

Problems and proposals go in [Issues](https://github.com/SodaFMR/spix/issues). In the app, Settings has “Report a problem”, which opens the form with the details of the phone filled in. Security problems are reported in private, as [SECURITY.md](SECURITY.md) explains.

Everyone who takes part follows the [code of conduct](CODE_OF_CONDUCT.md).

## Build and check

The code is in [`android`](android). It needs JDK 17 and the Android SDK with platform 36. Gradle looks for the SDK in the `ANDROID_HOME` variable.

```sh
cd android
./gradlew testDebugUnitTest lintDebug
./gradlew assembleDebug
```

The debug build is called `es.ryoukai.spix.debug`, so it can be installed next to the published one. GitHub runs the tests, lint and the release build on every pull request.

## Code

| Package | Contents |
| :-- | :-- |
| `audio` | Recording in AAC, 16 kHz, mono |
| `core` | Text processing and other logic that runs without Android, with unit tests |
| `data` | Settings, encrypted key, history, statistics and pending audio |
| `dictation` | Transcription, cleanup and retries |
| `groq` | HTTP client and usage limits |
| `service` | Accessibility service, bubble and text entry |
| `ui` | Screens |

## Pull requests

- Explain in the description what changes for the person who uses the app.
- Add a test for the logic in `core`, which runs without Android.
- For changes on screen, add a screenshot in light mode and another in dark mode.
- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/).

## Limits of the project

- **No libraries.** The app only uses Android and the Kotlin standard library. The APK has less than 200 kB.
- **Nothing runs while the bubble is still.** There are no timers, services in the foreground or requests to the network when nobody is dictating. A change to the bubble, the service or the recording has to be measured against the previous version, with release builds and on the same device.
- **The bubble never covers what is being typed.** Test it with a key held down and while typing, in the three states of the bubble (still, recording and transcribing) and with the button and the strip.

## Texts and translations

The texts are in [`values/strings.xml`](android/app/src/main/res/values/strings.xml), in British English, and in [`values-es/strings.xml`](android/app/src/main/res/values-es/strings.xml), in Spanish. A new text goes in both. To add a language, copy the first file to a `values-<code>` folder and translate it.

## Colours and figures

[`palettes.py`](android/palettes.py) writes the eleven palettes. To add one, add its hue to that file and to [`Palette.kt`](android/app/src/main/java/es/ryoukai/spix/core/Palette.kt), and its name to the texts.

[`docs/figures/generate.py`](docs/figures/generate.py) writes the figures of the README and of the pages in [`docs`](docs), the launcher icon and the name at the top of the app.
