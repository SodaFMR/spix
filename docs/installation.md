# Installation

Spix needs a phone with Android 8 or later and a free [Groq](https://console.groq.com) account.

1. Download the APK of the [latest version](https://github.com/SodaFMR/spix/releases/latest) and open it on the phone. If the phone blocks it, see [below](#if-the-phone-blocks-the-installation).
2. Create a key in the [Groq console](https://console.groq.com/keys) and save it in the app.
3. Allow the microphone.
4. Turn on the accessibility service. The app uses it to know when a keyboard is open and to type the text.

## Turning on the accessibility service

The first time, Android 13 and later deny access to the accessibility service, because the app does not come from a store. The main screen of Spix shows how to allow it, one step at a time, with the button for each step:

1. Tap “Open accessibility” and then “Spix dictation bubble”. It is greyed out, but it can be tapped. Android says that the app was denied access. Close the message and go back to Spix.
2. Tap “Open Spix's app info”. Tap the three dots at the top right and choose “Allow restricted settings”. That option only appears after the refusal in step 1. Go back to Spix.
3. Tap “Open accessibility” and then “Spix dictation bubble” again. Turn on the switch and accept the permission.

On other brands, the service may be inside another list, and the option in step 2 may be at the end of the screen. The app gives the name of the list when it knows the brand. [Phones and keyboards](compatibility.md) has the same names in a table.

## If the phone blocks the installation

Play Protect [blocks apps](https://developers.google.com/android/play-protect/warning-dev-guidance) that use the accessibility service when they are downloaded with a browser, a messaging app or a file manager. There are two ways to install Spix:

- **On the phone.** Open Google Play, tap your profile picture, “Play Protect” and the settings icon, and turn off “Scan apps with Play Protect”. Install Spix and turn the scan on again. While it is off, Google does not check the apps you install.
- **From a computer.** Turn on USB debugging on the phone, connect it and run `adb install` followed by the path of the APK. This way is not one of the sources that Play Protect blocks.

On Samsung phones, [Auto Blocker](https://www.samsung.com/ie/support/mobile-devices/protect-your-galaxy-device-with-the-new-auto-blocker-feature/) also stops the installation. It is in Settings, Security and privacy.

## Updates

“Update Spix”, in the app's settings, looks for a new version on GitHub and explains how to install it. The block described above can appear again.

### From 0.10.0 or earlier

Since 1.0.0 the app is called `es.ryoukai.spix` inside Android and is signed with its own key. Earlier versions were `es.vidaqr.freeflow`, so later versions do not install over them. Uninstall the old one first. That also deletes its key, history and statistics.

### If there is another copy

Android rejects the installation if the phone already has a copy signed with another key, for example one built on your computer. Uninstall that copy first. That also deletes the Groq key and the history.

## Checking the APK

To check that an APK is the published one, compare the SHA-256 of its certificate, which `apksigner verify --print-certs` shows:

```
becbf3e781c2452bbd49edb0580deecad1df9032cedbbf31b85a8e72f6c8b9c1
```
