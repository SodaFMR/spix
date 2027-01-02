# Privacy

Spix has no server, no accounts, no advertising and no usage reports. This page describes the latest version.

## What leaves the phone

| What | Where it goes | When |
| :-- | :-- | :-- |
| The audio of a dictation, its language and the words in “Vocabulary” | Groq | When you finish a recording |
| The transcript, the words in “Vocabulary” and the style instructions | Groq | Right after, if “Clean up the text” is on and the dictation has more than four words |
| A request without your key or any content, to open the connection | Groq | While you record |
| Your Groq key | Groq | With the requests above, except the one that opens the connection, and when you save the key |
| A request for the latest version | GitHub | When you tap “Update Spix” |
| The details of the phone shown on screen | GitHub | When you open the form in “Report a problem”. They are only published if you send it |

Groq and GitHub receive the phone's IP address with each request, as any website does. Groq processes the audio and the text under the terms of your own account. See [Groq's privacy policy](https://groq.com/privacy-policy).

## What stays on the phone

- **The key**, encrypted with a key kept in the Android Keystore.
- **The history**, with the last 50 dictations. Each has the text and, if the cleanup changed it, the original transcript. “Keep history” turns it off and deletes it.
- **The statistics**, with the words of each day, the dictations and the seconds of audio. “Statistics” turns them off and deletes them.
- **The last recording that failed**, for 24 hours, so it can be retried. The rest are deleted when the text arrives.

Android's backups do not include any of this. Uninstalling Spix deletes it.

## The accessibility service

It lets Spix know when a keyboard is open, find the keyboard's microphone and type the text. For that it reads which field has the focus, what type it is and where the buttons of the keyboard are. Before typing, it reads the text of that field to insert the dictation at the cursor, and does not store or send it. Password fields are ignored.

## Permissions

| Permission | Use |
| :-- | :-- |
| Microphone | Recording, between the two taps on the bubble |
| Internet and network state | Sending the audio, and saying when there is no connection |
| Audio settings | Recording with a Bluetooth headset, if you turn that on |

Questions go in [Issues](https://github.com/SodaFMR/spix/issues).
