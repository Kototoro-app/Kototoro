The two-second H.264 sample is synthetic (64×64 solid color, 10 fps, no audio). No external material was used.
It exercises duration extraction from a regular local file and a FileProvider descriptor:

```sh
ffmpeg -f lavfi -i 'color=c=0x234abc:s=64x64:r=10:d=2' -an -c:v libx264 \
  -pix_fmt yuv420p -movflags +faststart -map_metadata -1 two-second-video.mp4
```
