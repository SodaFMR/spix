# Using Spix

Open any app with a text field. When the keyboard appears, tap the bubble to record and tap it again to type the text.

## Bubble states

The bubble follows the look of Gboard's own buttons, with a light that comes in from the edge and halftone dots. Its colour is the phone's, or one [chosen in the settings](#colours).

| State | Meaning |
| :-: | :-- |
| <img src="figures/bubble-ready.svg" width="56" alt="Round button with a microphone, lit from its edge, with halftone dots on one side"><br>Ready | A tap starts recording. |
| <img src="figures/bubble-recording.svg" width="124" alt="Two buttons on the keyboard: a cross, and a square with a light around it that rises and falls"><br>Recording | The light rises with the volume of the voice and stays low in silence. A tap on the button ends the recording, and the cross discards it. |
| <img src="figures/bubble-strip.svg" width="224" alt="Strip with a cross at the left, a check mark at the right and light rising from its lower edge, crossed by halftone dots"><br>Recording, with the strip | The strip takes the place of the keyboard's top row. The check mark ends the recording, and the cross discards it. |
| <img src="figures/bubble-transcribing.svg" width="56" alt="Round button without an icon, crossed by halftone dots"><br>Transcribing | Groq is processing the audio. |
| <img src="figures/bubble-done.svg" width="56" alt="Round button with a check mark"><br>Typed | The text is in the field. |
| <img src="figures/bubble-no-speech.svg" width="56" alt="Amber button with an exclamation mark"><br>No speech | No speech was detected in the recording. |
| <img src="figures/bubble-error.svg" width="56" alt="Red button with an exclamation mark"><br>Error | The dictation failed. A notice over the keyboard gives the reason. |
| <img src="figures/bubble-setup.svg" width="56" alt="Plain button with an amber dot in the corner"><br>Not set up | The Groq key or the microphone permission is missing. |

To record with the strip, choose “Strip of light on the keyboard” under “While recording” in the app's settings.

## Where the bubble goes

The bubble covers the keyboard's own microphone, which Gboard has at the right end of its top row. [Phones and keyboards](compatibility.md) explains where it goes on other keyboards. Android does not let an app change what that key opens, so Spix sits on top of it. From Android 14 on, the bubble is drawn on the keyboard's window and slides in and out with it. Hold the bubble to hide it until the keyboard closes.

To put it somewhere else, choose “Free” under Position in the app's settings and drag it. It can go anywhere on the screen, also over the keys, and its size can be changed. While recording, the cross then appears next to it, or the strip opens from it, towards the side with more room.

### While you type

Gboard shows the letter being pressed, and the other characters of a key that is held, above the key. For the last keys of the first row that is where the bubble is, and nothing can be drawn under Gboard's window. The bubble therefore disappears with the first key, also while recording, and comes back 1.5 seconds after the last one, or later if a key is still held. On other keyboards it waits 2.5 seconds.

Meanwhile, a tap at the same place starts or ends a dictation as usual. The hidden cross discards nothing. A tap at its place only brings the buttons back.

## Music and headsets

What is playing stops while the microphone is open and goes on afterwards. This can be turned off in the settings, under “More settings”. The same place has the option to record with the microphone of a Bluetooth headset, on Android 12 and later.

## When a dictation fails

If the connection or Groq fails, the phone keeps the last recording for 24 hours. It can be retried from the main screen.

## History and statistics

The main screen has the statistics and the latest dictations, and a tap on a dictation copies it. “See original” shows what Whisper heard, before the cleanup.

The statistics appear after the first dictation. They count the words of each day, the words per minute, the dictations and the days in a row with at least one. The time saved is the difference with typing the same words at 40 per minute. They are kept only on the phone, and can be turned off in the settings, which deletes them.

## Colours

<p>
  <img src="screenshots/colours.webp" width="360" alt="Colour picker of Spix. Twelve microphone buttons, for the phone's colour, grey, red, orange, yellow, lime, green, teal, blue, indigo, violet and pink">
</p>

Spix uses the phone's colour by default. To choose another one, open “Colour” in the app's settings. It applies to the bubble, the strip, the screens and the dot of the name at the top of the app.

The phone's colour comes from one of two places:

- **Android 12 and later.** The palette that Android takes from the wallpaper or from the theme.
- **Earlier versions, and phones whose maker leaves Android's palette unchanged.** The accent colour of the maker's theme. Spix uses the one of its eleven palettes that is closest to it.
