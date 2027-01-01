#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    // Magnified original region, normalized to the input image, with a top-left origin.
    float x, y, width, height;
    float hitX, hitY, hitWidth, hitHeight;
    // Exact lettering (zero-size for a balloon's blank margin).
    float textX, textY, textWidth, textHeight;
    float score;
    // True only for a balloon with associated lettering (can trace its outline).
    int isBalloon;
    float outlineTextX, outlineTextY, outlineTextWidth, outlineTextHeight;
} KotoZoomBox;

// Takes the bundled SmartZoom weights and a row-major 8-bit grayscale image.
// Dimensions: positive multiples of 32, at most 2048 per side and 524288 pixels total.
// Returns the number of targets written (lettering first, then balloon margins)
// or -1 for invalid input, -2 for invalid weights, -3 for an inference error.
// Does not retain caller-owned buffers. Call off the main thread.
int kototoro_smart_zoom_detect(const uint8_t *weights, size_t size,
                              const uint8_t *grayscale, int width, int height,
                              KotoZoomBox *boxes, int capacity);

// Trace a balloon in a small padded grayscale crop. All rectangles are normalized
// to this crop. Returns 1 and writes an 8-bit alpha mask on success, otherwise 0.
// Caller falls back to the rectangular lens on 0. The output is not retained.
int kototoro_smart_zoom_outline(const uint8_t *gray, int width, int height,
                                float bx, float by, float bw, float bh,
                                float tx, float ty, float tw, float th,
                                uint8_t *alpha);

#ifdef __cplusplus
}
#endif
