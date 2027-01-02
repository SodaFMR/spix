<h1 align="center"><img src="docs/figures/spix.svg" width="100%" alt="Spix"></h1>

<p align="center">Voice dictation for Android, on the keyboard you already use.</p>

<p align="center">
  <a href="https://github.com/SodaFMR/spix/releases/latest"><img src="https://img.shields.io/github/v/release/SodaFMR/spix?style=flat-square&label=release&labelColor=16181B&color=505D6B" alt="Latest release"></a>
  <a href="https://github.com/SodaFMR/spix/actions/workflows/check.yml"><img src="https://img.shields.io/github/actions/workflow/status/SodaFMR/spix/check.yml?branch=main&style=flat-square&label=checks&labelColor=16181B" alt="State of the automatic checks"></a>
  <a href="docs/installation.md"><img src="https://img.shields.io/badge/Android-8%20or%20later-505D6B?style=flat-square&labelColor=16181B" alt="Android 8 or later"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-505D6B?style=flat-square&labelColor=16181B" alt="MIT license"></a>
</p>

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figures/dictation-mobile.svg">
  <img src="docs/figures/dictation.svg" width="100%" alt="Animation of a dictation. Someone says “can you send the quote tomorrow no sorry on Friday morning”, the app crosses out “tomorrow no sorry” and types “Can you send the quote on Friday morning?”">
</picture>
</p>

When a keyboard is open, Spix places a bubble with a microphone on it. Tap it to record your voice, and tap it again to type the text in the active field. Groq's Whisper models transcribe the audio, and each person uses their own free key.

<p align="center">
  <img src="docs/screenshots/dictation.webp" width="32%" alt="Recording a dictation in the Messages app, with the cross and the lit button on the keyboard's top row">
  <img src="docs/screenshots/main.webp" width="32%" alt="Main screen of Spix, with the words dictated today, a bar chart of the last seven days, the words per minute, the time saved, the dictations and the days in a row. The dictation history is below">
  <img src="docs/screenshots/settings.webp" width="32%" alt="Settings screen of Spix">
</p>

## Features

- **On top of your keyboard.** The bubble covers the keyboard's own microphone and disappears while you type. You can also drag it to any other place on the screen.
- **Text cleanup.** A second model removes filler words, fixes the punctuation and applies the corrections you make while speaking. It can be turned off.
- **Languages.** Spix starts in the language of the phone. You can choose one of nine, or let Whisper detect it. A vocabulary list helps with names and brands. The interface is in English and Spanish.
- **No server in between.** The audio goes from the phone to Groq with your key. There are no accounts and no usage reports.
- **Small.** The APK is under 200 kB and the only library is Kotlin's own. Nothing runs while the bubble is still.
- **Retries.** If the connection or Groq fails, the phone keeps the recording for 24 hours so that you can try again.
- **History and statistics.** They are stored only on the phone, and each can be turned off.
- **Colours.** Spix follows the palette of the phone, in light and dark mode, or one of eleven colours.
- **Music and headsets.** What is playing stops during a recording. On Android 12 and later, Spix can record with a Bluetooth headset.

## Installation

You need a phone with Android 8 or later and a free [Groq](https://console.groq.com) account.

1. Download the APK of the [latest version](https://github.com/SodaFMR/spix/releases/latest) and open it on the phone.
2. Create a key in the [Groq console](https://console.groq.com/keys) and save it in the app.
3. Allow the microphone.
4. Turn on the accessibility service. The app uses it to know when a keyboard is open and to type the text.

Android blocks parts of this for apps that do not come from a store. The app shows what to tap at each step, and the [installation guide](docs/installation.md) covers Play Protect, updates and how to check the APK.

> [!IMPORTANT]
> Versions from 1.0.0 on do not install over 0.10.0 or earlier. Uninstall the old one first, which also deletes its key, history and statistics.

## How it works

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figures/journey-mobile.svg">
  <img src="docs/figures/journey.svg" width="100%" alt="Diagram of the path. The audio goes from the microphone to Whisper large v3, then to gpt-oss-20b, and ends in the text field. One detour goes through Whisper large v3 turbo after a 429, 404 or 5xx error, and another skips gpt-oss-20b for dictations of up to 4 words.">
</picture>
</p>

The app compresses the voice to AAC and sends it to Groq with the key stored on the phone. Ten seconds of audio take about 33 kB. Whisper large v3 transcribes them. Then gpt-oss-20b removes filler words, fixes the punctuation and applies the corrections made while speaking.

If Whisper large v3 has reached its usage limit or returns a server error, the app repeats the request with the turbo version. Dictations of up to four words are typed without cleanup, so they use a single request.

## Documentation

| Page | Contents |
| :-- | :-- |
| [Installation](docs/installation.md) | The setup step by step, what to do if the phone blocks it, updates and the certificate of the APK |
| [Using Spix](docs/usage.md) | The states of the bubble, its position, the strip of light, the colours and the statistics |
| [Phones and keyboards](docs/compatibility.md) | What changes with each brand, and what has been tested |
| [Performance](docs/performance.md) | CPU and memory of each version, and how they were measured |
| [Privacy](PRIVACY.md) | What leaves the phone, what stays on it and what each permission is for |
| [Changelog](CHANGELOG.md) | What each version brings |

Spix has been used on a Pixel. Other brands have only been simulated in emulators, so reports from them are welcome. “Report a problem”, in the app's settings, opens a form with the model and the version of Android already filled in.

## Building from source

Building needs JDK 17 and the Android SDK with platform 36. Gradle looks for the SDK in the `ANDROID_HOME` variable.

```sh
git clone https://github.com/SodaFMR/spix.git
cd spix/android
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. Without a `keystore.properties` file, Gradle signs it with the computer's debug key, and Android does not accept it as an update of the published one.

## Contributing

Problems and proposals go in [Issues](https://github.com/SodaFMR/spix/issues). [CONTRIBUTING.md](CONTRIBUTING.md) describes the code, how to test a change, and how to add a language or a colour. Everyone who takes part follows the [code of conduct](CODE_OF_CONDUCT.md).

Security problems are reported in private, as [SECURITY.md](SECURITY.md) explains.

## Credits

- [varo6](https://github.com/varo6) made the first version of the app, published here as [0.1.0](https://github.com/SodaFMR/spix/tree/v0.1.0). Spix is built on it.
- [FreeFlow](https://github.com/zachlatta/freeflow), by Zach Latta, is the macOS app whose instructions and model options Spix adapts to Android. It is published under the [MIT license](android/licenses/FreeFlow-MIT.txt).
- The icons are Google's [Material Symbols](https://github.com/google/material-design-icons), under the [Apache 2.0 license](android/licenses/Material-Symbols-Apache-2.0.txt).

## License

Spix is published under the [MIT license](LICENSE).
