# Spix

Voice dictation for Android. When a keyboard is open, a bubble with a microphone appears above it. Tap it to record your voice, and tap it again to type the text in the active field.

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figures/dictation-mobile.svg">
  <img src="docs/figures/dictation.svg" width="100%" alt="Animation of a dictation. Someone says “can you send the quote tomorrow no sorry on Friday morning”, the app crosses out “tomorrow no sorry” and types “Can you send the quote on Friday morning?”">
</picture>
</p>

The app transcribes speech with Groq's Whisper models, and each person uses their own free key. It is written in Kotlin and the APK is 135 kB. The interface is available in English and Spanish.

## The path of a dictation

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figures/journey-mobile.svg">
  <img src="docs/figures/journey.svg" width="100%" alt="Diagram of the path. The audio goes from the microphone to Whisper large v3, then to gpt-oss-20b, and ends in the text field. One detour goes through Whisper large v3 turbo after a 429, 404 or 5xx error, and another skips gpt-oss-20b for dictations of up to 4 words.">
</picture>
</p>

The app compresses the voice to AAC and sends it to Groq with the key stored on the phone. Ten seconds of audio take about 33 kB. Whisper large v3 transcribes them. Then gpt-oss-20b removes filler words, fixes the punctuation and applies the corrections made while speaking.

If Whisper large v3 has reached its usage limit or returns a server error, the app repeats the request with the turbo version. Dictations of up to four words are typed without cleanup, so they use a single request.

When a dictation fails because of a connection problem or an error at Groq, the phone keeps the last recording for 24 hours. It can be retried from the main screen.

## Bubble states

The bubble imitates HiLight, the light on the back of the Pixel 11 Pro. It uses Gemini's colours to dictate and a plain colour for each result.

| State | Meaning |
| :-: | :-- |
| <img src="docs/figures/bubble-ready.svg" width="80" alt="Bubble with blue, pink and yellow light and a microphone"><br>Ready | A tap starts recording. |
| <img src="docs/figures/bubble-recording.svg" width="80" alt="Bubble with a white square, light that turns and a small cross"><br>Recording | The light turns and its glow follows the volume of the voice. A tap on the bubble ends the recording and a tap on the cross cancels it. |
| <img src="docs/figures/bubble-transcribing.svg" width="80" alt="Bubble with light that turns quickly"><br>Transcribing | Groq is processing the audio. |
| <img src="docs/figures/bubble-done.svg" width="80" alt="Teal bubble with a check mark"><br>Typed | The text is in the field. |
| <img src="docs/figures/bubble-no-speech.svg" width="80" alt="Yellow bubble with an exclamation mark"><br>No speech | No speech was detected in the recording. |
| <img src="docs/figures/bubble-error.svg" width="80" alt="Pink bubble with an exclamation mark"><br>Error | The dictation failed. A notice over the keyboard gives the reason. |
| <img src="docs/figures/bubble-setup.svg" width="80" alt="Grey bubble with a yellow dot in the corner"><br>Not set up | The Groq key or the microphone permission is missing. |

Drag the bubble to move it. Hold it to hide it until the keyboard closes.

## Screens

The screens follow the design of Android 17's Settings app. From Android 12 on, they take their colours from the phone's theme, in light and dark mode.

<p>
  <img src="docs/screenshots/dictation.webp" width="32%" alt="Recording a dictation in the Messages app, with the bubble above the keyboard">
  <img src="docs/screenshots/main.webp" width="32%" alt="Main screen of Spix with the dictation history">
  <img src="docs/screenshots/settings.webp" width="32%" alt="Settings screen of Spix">
</p>

## Installation

Spix needs a phone with Android 8 or later.

1. Download the APK of the [latest version](https://github.com/SodaFMR/spix/releases/latest) and open it on the phone.
2. Create a key in the [Groq console](https://console.groq.com/keys) and save it in the app.
3. Allow the microphone.
4. Turn on the accessibility service. The app uses it to know when a keyboard is open and to type the text.

If Android shows “Restricted setting” in the last step, open Settings, Apps, Spix, tap the three dots and choose “Allow restricted settings”.

Android rejects the installation if the phone already has a copy signed with another key. In that case, uninstall the old copy first. That also deletes the Groq key and the history.

## Resource use

| Measure | 0.4.0 | 0.5.0 |
| :-- | --: | --: |
| CPU during 5 s with the bubble in view | 0.7&nbsp;ms | 0.8&nbsp;ms |
| CPU to open and close the keyboard six times | 42&nbsp;ms | 47&nbsp;ms |
| CPU during 6 s of recording | 123&nbsp;ms | 323&nbsp;ms |

In version 0.5.0 the light turns while recording, and the bubble is redrawn 20 times per second. The light stays still if animations are off or battery saver is on, and then those 6 s take 148&nbsp;ms.

The measurements were taken in an Android emulator, with a simulated voice. Battery use on a phone has not been measured.

## Development

The code is in [`android`](android). Building it requires JDK 17 and the Android SDK with platform 36. Gradle looks for the SDK in the `ANDROID_HOME` variable.

```sh
cd android
./gradlew testDebugUnitTest lintDebug
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. If there is no `keystore.properties`, Gradle signs it with the computer's debug key. An APK built on another computer has a different signature, and Android does not accept it as an update.

| Package | Contents |
| :-- | :-- |
| `audio` | Recording in AAC, 16 kHz, mono |
| `core` | Text processing and other logic that runs without Android, with unit tests |
| `data` | Settings, encrypted key, history and pending audio |
| `dictation` | Transcription, cleanup and retries |
| `groq` | HTTP client and usage limits |
| `service` | Accessibility service, bubble and text entry |
| `ui` | Screens |

The app depends only on the Kotlin standard library. The interface texts are in [`values/strings.xml`](android/app/src/main/res/values/strings.xml) and the Spanish translation is in [`values-es/strings.xml`](android/app/src/main/res/values-es/strings.xml). To add a language, copy the first file to a `values-<code>` folder and translate it.

The figures on this page are generated with [`docs/figures/generate.py`](docs/figures/generate.py).

Bug reports and proposals go in [Issues](https://github.com/SodaFMR/spix/issues). Before opening a pull request, run the tests and lint with the commands above. Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/).

## Versions

Each version has a tag in Git.

| Version | Contents |
| :-- | :-- |
| [`v0.1.0`](https://github.com/SodaFMR/spix/tree/v0.1.0) | Original code, under the name FreeFlow |
| [`v0.2.0`](https://github.com/SodaFMR/spix/compare/v0.1.0...v0.2.0) | Bubble with more states, retry for failed dictations and theme colours |
| [`v0.3.0`](https://github.com/SodaFMR/spix/compare/v0.2.0...v0.3.0) | The name Spix, screens with the Android 17 design and a bubble with relief |
| [`v0.4.0`](https://github.com/SodaFMR/spix/compare/v0.3.0...v0.4.0) | Interface in English and Spanish, and the repository in English |
| [`v0.5.0`](https://github.com/SodaFMR/spix/compare/v0.4.0...v0.5.0) | Bubble with the light of HiLight, and the MIT license |

All versions share the internal identifier `es.vidaqr.freeflow`, so each one installs as an update of the previous one if it is signed with the same key.

## Origin and license

Spix is published under the [MIT license](LICENSE).

The app adapts to Android the instructions and model options of [FreeFlow](https://github.com/zachlatta/freeflow), by Zach Latta, published under the MIT license. The license text is in [`FreeFlow-MIT.txt`](android/licenses/FreeFlow-MIT.txt). The icons are Google's [Material Symbols](https://github.com/google/material-design-icons), under the [Apache 2.0 license](android/licenses/Material-Symbols-Apache-2.0.txt). A friend made version 0.1.0.
