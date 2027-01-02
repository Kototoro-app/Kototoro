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
