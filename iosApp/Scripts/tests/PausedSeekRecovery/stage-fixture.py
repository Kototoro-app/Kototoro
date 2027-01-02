#!/usr/bin/env python3
"""Stage a synthetic, sparse-keyframe file for LocalImportTests/testPausedLocalVideoSeekRefreshesPicture.
Usage: python3 iosApp/Scripts/tests/PausedSeekRecovery/stage-fixture.py <existing simulator UDID>
Requires ffmpeg, and an existing On My iPhone Files directory (open Files once). No external media.
"""
import glob
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import uuid

device = str(uuid.UUID(sys.argv[1])).upper()
root = Path.home() / "Library/Developer/CoreSimulator/Devices" / device / "data/Containers/Shared/AppGroup"
storages = glob.glob(str(root / "*" / "File Provider Storage"))
if not storages:
    sys.exit("Open Files in the existing simulator first to initialize On My iPhone.")
with tempfile.TemporaryDirectory() as temporary:
    video = Path(temporary) / "fixture_paused_seek_sparse.mp4"
    subprocess.run([
        "ffmpeg", "-loglevel", "error", "-y",
        "-f", "lavfi", "-i", "color=c=red:s=480x270:r=4:d=12",
        "-f", "lavfi", "-i", "color=c=blue:s=480x270:r=4:d=12",
        "-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo",
        "-filter_complex", "[0:v][1:v]concat=n=2:v=1:a=0[v]",
        "-map", "[v]", "-map", "2:a", "-c:v", "libx264",
        "-g", "48", "-keyint_min", "48", "-sc_threshold", "0",
        "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "-movflags", "+faststart", str(video),
    ], check=True)
    for storage in storages:
        shutil.copyfile(video, Path(storage) / video.name)
