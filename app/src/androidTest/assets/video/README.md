The two-second H.264 sample is synthetic (64×64 solid color, 10 fps, no audio). No external material was used.
It exercises duration extraction from a regular local file and a FileProvider descriptor:

```sh
ffmpeg -f lavfi -i 'color=c=0x234abc:s=64x64:r=10:d=2' -an -c:v libx264 \
  -pix_fmt yuv420p -movflags +faststart -map_metadata -1 two-second-video.mp4
```

`scrub-colors.mp4` is a synthetic, silent video: four seconds each of red, green and blue.
It is generated from FFmpeg's color filter with no external media:

    ffmpeg -f lavfi -i color=c=red:s=320x180:r=8:d=4 -f lavfi -i color=c=lime:s=320x180:r=8:d=4 -f lavfi -i color=c=blue:s=320x180:r=8:d=4 -filter_complex '[0:v][1:v][2:v]concat=n=3:v=1:a=0' -an -c:v libx264 -pix_fmt yuv420p -g 4 -movflags +faststart scrub-colors.mp4

Used by the timeline preview tests to distinguish the actual target frame from a stale frame.

`duo-controls.mp4` is a synthetic, silent two-minute 320×180 H.264 sample (8 fps):
60 seconds of red followed by 60 seconds of blue. It is long enough that slow emulator
startup cannot cause the <90-second suspicious-short-playback retry to swallow both
READY states before the dual-display control fixture can pause and inspect the owner.
No external audio/video was used. The original generated file is 33,717 bytes.

    ffmpeg -f lavfi -i 'color=c=red:s=320x180:r=8:d=60' -f lavfi -i 'color=c=blue:s=320x180:r=8:d=60' -filter_complex '[0:v][1:v]concat=n=2:v=1:a=0' -an -c:v libx264 -pix_fmt yuv420p -g 8 -movflags +faststart -map_metadata -1 duo-controls.mp4
