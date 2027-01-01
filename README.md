# Spix

Voice dictation for Android 8 and later. When a keyboard is open, a bubble with a microphone appears on it. Tap it to record your voice, and tap it again to type the text in the active field.

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figures/dictation-mobile.svg">
  <img src="docs/figures/dictation.svg" width="100%" alt="Animation of a dictation. Someone says “can you send the quote tomorrow no sorry on Friday morning”, the app crosses out “tomorrow no sorry” and types “Can you send the quote on Friday morning?”">
</picture>
</p>

The app transcribes speech with Groq's Whisper models, and each person uses their own free key. It is written in Kotlin and the APK is 183 kB. The interface is available in English and Spanish.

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

The bubble follows the look of Gboard's own buttons, with a light that comes in from the edge and halftone dots. Its colour is the phone's, or one [chosen in the settings](#colours).

| State | Meaning |
| :-: | :-- |
| <img src="docs/figures/bubble-ready.svg" width="56" alt="Round button with a microphone, lit from its edge, with halftone dots on one side"><br>Ready | A tap starts recording. |
| <img src="docs/figures/bubble-recording.svg" width="124" alt="Two buttons on the keyboard: a cross, and a square with a light around it that rises and falls"><br>Recording | The light rises with the volume of the voice and stays low in silence. A tap on the button ends the recording, and the cross discards it. |
| <img src="docs/figures/bubble-strip.svg" width="224" alt="Strip with a cross at the left, a check mark at the right and light rising from its lower edge, crossed by halftone dots"><br>Recording, with the strip | The strip takes the place of the keyboard's top row. The check mark ends the recording, and the cross discards it. |
| <img src="docs/figures/bubble-transcribing.svg" width="56" alt="Round button without an icon, crossed by halftone dots"><br>Transcribing | Groq is processing the audio. |
| <img src="docs/figures/bubble-done.svg" width="56" alt="Round button with a check mark"><br>Typed | The text is in the field. |
| <img src="docs/figures/bubble-no-speech.svg" width="56" alt="Amber button with an exclamation mark"><br>No speech | No speech was detected in the recording. |
| <img src="docs/figures/bubble-error.svg" width="56" alt="Red button with an exclamation mark"><br>Error | The dictation failed. A notice over the keyboard gives the reason. |
| <img src="docs/figures/bubble-setup.svg" width="56" alt="Plain button with an amber dot in the corner"><br>Not set up | The Groq key or the microphone permission is missing. |

To record with the strip, choose “Strip of light on the keyboard” under “While recording” in the app's settings.

The bubble covers the keyboard's own microphone, which Gboard has at the right end of its top row. [Phones and keyboards](#phones-and-keyboards) explains where it goes on other keyboards. Android does not let an app change what that key opens, so Spix sits on top of it. From Android 14 on, the bubble is drawn on the keyboard's window and slides in and out with it. Hold the bubble to hide it until the keyboard closes.

Gboard shows the letter being pressed, and the other characters of a key that is held, above the key. For the last keys of the first row that is where the bubble is, and nothing can be drawn under Gboard's window. The bubble therefore disappears with the first key, also while recording, and comes back 1.5 seconds after the last one, or later if a key is still held. On other keyboards it waits 2.5 seconds. Meanwhile, a tap at the same place starts or ends a dictation as usual. The hidden cross discards nothing. A tap at its place only brings the buttons back.

To put it somewhere else, choose “Free” under Position in the app's settings and drag it. It can go anywhere on the screen, also over the keys, and its size can be changed. While recording, the cross then appears next to it, or the strip opens from it, towards the side with more room.

## Screens

The screens follow the design of Android 17's Settings app, in light and dark mode. The main screen has the statistics and the latest dictations, and a tap on a dictation copies it.

The statistics count the words of each day, the words per minute, the dictations and the days in a row with at least one. The time saved is the difference with typing the same words at 40 per minute. They are kept only on the phone, and can be turned off in the settings, which deletes them.

<p>
  <img src="docs/screenshots/dictation.webp" width="32%" alt="Recording a dictation in the Messages app, with the cross and the lit button on the keyboard's top row">
  <img src="docs/screenshots/main.webp" width="32%" alt="Main screen of Spix, with the words dictated today, a bar chart of the last seven days, the words per minute, the time saved, the dictations and the days in a row. The dictation history is below">
  <img src="docs/screenshots/settings.webp" width="32%" alt="Settings screen of Spix">
</p>

## Colours

<p>
  <img src="docs/screenshots/colours.webp" width="360" alt="Colour picker of Spix. Twelve microphone buttons, for the phone's colour, grey, red, orange, yellow, lime, green, teal, blue, indigo, violet and pink">
</p>

Spix uses the phone's colour by default. To choose another one, open “Colour” in the app's settings. It applies to the bubble, the strip and the screens.

The phone's colour comes from one of two places:

- **Android 12 and later.** The palette that Android takes from the wallpaper or from the theme.
- **Earlier versions, and phones whose maker leaves Android's palette unchanged.** The accent colour of the maker's theme. Spix uses the one of its eleven palettes that is closest to it.

[`palettes.py`](android/palettes.py) writes the eleven palettes. To add one, add its hue to that file and to [`Palette.kt`](android/app/src/main/java/es/vidaqr/freeflow/core/Palette.kt), and its name to the texts.

## Phones and keyboards

There is one APK for all brands. When a keyboard opens, Spix looks for its microphone by its accessibility label and places the bubble on it. If the keyboard does not label the microphone or does not have one, the bubble goes to the right end of the top row. If it covers a key there, choose “Free” under Position and drag it to another place.

The setup guide and the advice about the battery change with the brand of the phone:

| Phone | Where Android lists the service | What may close Spix |
| :-- | :-- | :-- |
| Pixel, Motorola | In the first list | |
| Samsung | Installed apps | Sleeping apps |
| Xiaomi, Redmi, POCO | Downloaded apps | Autostart and battery saver |
| Honor, Huawei | Installed services | App launch |
| OPPO, realme, OnePlus | Downloaded apps | Background activity and auto launch |
| vivo, iQOO | Not confirmed | Autostart and background power use |

On all of them except Pixel and Motorola, the main screen shows once what to change so that the phone does not close Spix. The same steps are in the app's settings, under “If the bubble stops appearing”.

The names and steps for each brand come from the makers' help pages and from other apps' guides, and they change with the version of Android. Spix has been used on a Pixel. The other brands have only been simulated in emulators, with Android 11 and 17. The keyboards tested are Gboard, Android's own keyboard, HeliBoard, AnySoftKeyboard and FlorisBoard. Samsung Keyboard and those of the other brands have not been tested. If something does not match your phone, open an [issue](https://github.com/SodaFMR/spix/issues) with the model and the version of Android.

## Installation

Spix needs a phone with Android 8 or later.

1. Download the APK of the [latest version](https://github.com/SodaFMR/spix/releases/latest) and open it on the phone. If the phone blocks it, see [below](#if-the-phone-blocks-the-installation).
2. Create a key in the [Groq console](https://console.groq.com/keys) and save it in the app.
3. Allow the microphone.
4. Turn on the accessibility service. The app uses it to know when a keyboard is open and to type the text.

The first time, Android 13 and later deny access to the accessibility service, because the app does not come from a store. The main screen of Spix shows how to allow it, step by step:

1. Tap “Turn on” in Spix and then “Spix dictation bubble” in Android's list. Android says that the app was denied access. Close the message.
2. Go back to Spix and tap “Open Spix's app info”. Tap the three dots at the top and choose “Allow restricted settings”. The three dots only appear after the refusal in step 1.
3. Go back to Spix, tap “Turn on” again and turn on the switch.

On other brands, the service may be inside another list, and the option in step 2 may be at the end of the screen. The app gives the name of the list when it knows the brand.

### If the phone blocks the installation

Play Protect [blocks apps](https://developers.google.com/android/play-protect/warning-dev-guidance) that use the accessibility service when they are downloaded with a browser, a messaging app or a file manager. There are two ways to install Spix:

- **On the phone.** Open Google Play, tap your profile picture, “Play Protect” and the settings icon, and turn off “Scan apps with Play Protect”. Install Spix and turn the scan on again. While it is off, Google does not check the apps you install.
- **From a computer.** Turn on USB debugging on the phone, connect it and run `adb install Spix-0.10.0.apk`. This way is not one of the sources that Play Protect blocks.

On Samsung phones, [Auto Blocker](https://www.samsung.com/ie/support/mobile-devices/protect-your-galaxy-device-with-the-new-auto-blocker-feature/) also stops the installation. It is in Settings, Security and privacy.

The same block can appear when updating. The app explains it in Settings, under “Update Spix”.

### If there is another copy

Android rejects the installation if the phone already has a copy signed with another key. In that case, uninstall the old copy first. That also deletes the Groq key and the history.

## Resource use

| Measure | 0.6.0 | 0.7.0 | 0.8.0 |
| :-- | --: | --: | --: |
| CPU during 4 s with the bubble in view | 1&nbsp;ms | 1&nbsp;ms | 1&nbsp;ms |
| CPU to open and close the keyboard six times | 43&nbsp;ms | 231&nbsp;ms | 149&nbsp;ms |
| CPU during 6 s of recording | 290&nbsp;ms | 388&nbsp;ms | 142&nbsp;ms |
| Memory while recording | 14.0&nbsp;MB | 14.3&nbsp;MB | 14.3&nbsp;MB |

With the strip, version 0.8.0 takes 187&nbsp;ms for the same 6 s of recording and 15.1&nbsp;MB of memory.

Version 0.9.0 takes the same as 0.8.1 when both are measured in turns.

While recording, the light is redrawn about 18 times per second if there is a voice. After about a second of silence nothing is redrawn, and the app only reads the volume of the microphone ten times per second. When the keyboard opens, a light crosses the bubble for half a second. If animations are off or battery saver is on, that light does not appear, and the bubble is only redrawn when the volume changes.

The table counts the CPU time of Spix. Android's own recording services add to that between 200 and 900&nbsp;ms, depending on the run, and about the same in the three versions.

The measurements were taken in an Android emulator, with a simulated voice and the published kind of build. The figures in earlier versions of this page came from debug builds, which use more memory and CPU. Battery use on a phone has not been measured.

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
| `data` | Settings, encrypted key, history, statistics and pending audio |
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
| [`v0.6.0`](https://github.com/SodaFMR/spix/compare/v0.5.0...v0.6.0) | Bubble fixed on the keyboard's microphone, and steps for the parts of the setup that Android blocks |
| [`v0.7.0`](https://github.com/SodaFMR/spix/compare/v0.6.0...v0.7.0) | Strip of light in the style of Gboard's voice typing, and a bubble that moves with the keyboard |
| [`v0.8.0`](https://github.com/SodaFMR/spix/compare/v0.7.0...v0.8.0) | Recording with a single button, light that rises with the voice, and lower CPU use |
| [`v0.8.1`](https://github.com/SodaFMR/spix/compare/v0.8.0...v0.8.1) | The bubble also makes room for Gboard's key previews while recording, and while a key is held |
| [`v0.9.0`](https://github.com/SodaFMR/spix/compare/v0.8.1...v0.9.0) | Choice of colour, the accent colour of any phone, other keyboards, and setup steps for each brand |
| [`v0.10.0`](https://github.com/SodaFMR/spix/compare/v0.9.0...v0.10.0) | Statistics on the main screen |

All versions share the internal identifier `es.vidaqr.freeflow`, so each one installs as an update of the previous one if it is signed with the same key.

## Origin and license

Spix is published under the [MIT license](LICENSE).

The app adapts to Android the instructions and model options of [FreeFlow](https://github.com/zachlatta/freeflow), by Zach Latta, published under the MIT license. The license text is in [`FreeFlow-MIT.txt`](android/licenses/FreeFlow-MIT.txt). The icons are Google's [Material Symbols](https://github.com/google/material-design-icons), under the [Apache 2.0 license](android/licenses/Material-Symbols-Apache-2.0.txt). A friend made version 0.1.0.
