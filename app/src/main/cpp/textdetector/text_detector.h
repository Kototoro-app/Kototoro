#pragma once

#include <cstdint>
#include <vector>

// Image steps of the text detectors, on top of a statically linked opencv-mobile.
// Free of JNI, so that it can be compared with upstream OpenCV on a desktop machine.
namespace textdetector {

struct RgbaImage {
    const uint8_t *pixels;
    int width;
    int height;
    int stride;
};

struct ContourBox {
    float centerX;
    float centerY;
    float width;
    float height;
    float angle;
    float score;
};

// Scales, smooths and pads an image, and writes planar RGB in -1..1 (3 * paddedWidth * paddedHeight).
void preparePage(const RgbaImage &image, int width, int height, int paddedWidth, int paddedHeight, float *out);

// Places strips of a long image side by side in a square of patchSize, scales it to outputSize, and writes
// planar RGB in -1..1. A transposed image is read as if its rows were columns.
void prepareStrips(const RgbaImage &image, bool transpose, const std::vector<int> &stripTops, int patchSize,
                   int outputSize, float *out);

// Returns the smallest rotated box around each contour of the pixels set in mask, with the mean probability
// inside the contour. Contours with fewer than minPoints points or a box side under minSide are left out.
std::vector<ContourBox> findBoxes(const float *probabilities, const uint8_t *mask, int width, int height,
                                  int maxContours, int minPoints, float minSide);

}  // namespace textdetector
