# Novel reader ambience audio

The four ambience loops in app/src/main/res/raw/ were synthesized for
Kototoro. They use no third-party recordings, samples, or generated voices.
The assets are distributed under this repository's license and are shared
by the Android and iOS builds.

Regenerate them without any network access once Python and NumPy are installed:

    python3 scripts/generate_novel_ambience.py app/src/main/res/raw

The files are mono PCM WAV (16-bit, 22.05 kHz). The noise bed and event
envelopes are circular, so there is no silent tail or a hard edit at the loop
point. All four clips together use about 2.10 MiB before app packaging.
Regeneration was verified with NumPy 2.3.5 and 2.4.4.
