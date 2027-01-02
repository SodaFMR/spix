# Performance

| Measure | 0.6.0 | 0.7.0 | 0.8.0 |
| :-- | --: | --: | --: |
| CPU during 4 s with the bubble in view | 1&nbsp;ms | 1&nbsp;ms | 1&nbsp;ms |
| CPU to open and close the keyboard six times | 43&nbsp;ms | 231&nbsp;ms | 149&nbsp;ms |
| CPU during 6 s of recording | 290&nbsp;ms | 388&nbsp;ms | 142&nbsp;ms |
| Memory while recording | 14.0&nbsp;MB | 14.3&nbsp;MB | 14.3&nbsp;MB |

With the strip, version 0.8.0 takes 187&nbsp;ms for the same 6 s of recording and 15.1&nbsp;MB of memory.

Later versions up to 1.0.0 take the same. Each one is measured in turns with the one before it.

## What runs, and when

While recording, the light is redrawn about 18 times per second if there is a voice. After about a second of silence nothing is redrawn, and the app only reads the volume of the microphone ten times per second. When the keyboard opens, a light crosses the bubble for half a second. If animations are off or battery saver is on, that light does not appear, and the bubble is only redrawn when the volume changes.

## How it was measured

The measurements were taken in an Android emulator, with a simulated voice and the published kind of build. Battery use on a phone has not been measured.

The table counts the CPU time of Spix. Android's own recording services add to that between 200 and 900&nbsp;ms, depending on the run, and about the same in the three versions.

## Audio format

Recording in Opus at 16 kbps, which makes smaller files than the current AAC at 24 kbps, doubles the work of Android's encoder, from about 75 to 145&nbsp;ms for the same 6 s. For that reason Spix uses AAC.
