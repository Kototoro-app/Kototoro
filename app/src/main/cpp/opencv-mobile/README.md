# opencv-mobile

Trimmed static libraries from [opencv-mobile](https://github.com/nihui/opencv-mobile) v34 (OpenCV 4.12.0,
Apache-2.0), used by `../textdetector`. They hold only the object files that the text detectors link, so calling
another OpenCV function fails with undefined symbols until `update.sh` is run again. The release has to be built with an NDK
that is not newer than the one of this project (28.2); v38 is not.
