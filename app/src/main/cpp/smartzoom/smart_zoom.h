#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <vector>

/**
 * Runs the network of smart_zoom.onnx without an inference runtime, for the edition that ships none. It knows this one
 * architecture only; export_weights.py writes the same weights into smart_zoom.weights.
 */
class SmartZoomNet {
public:
    /** Null for a file of any other network. */
    static std::unique_ptr<SmartZoomNet> load(const uint8_t *file, size_t size);

    /**
     * `gray` holds width x height values from 0 to 1, both sides multiples of 32. With cells = width * height / 64,
     * `scores` receives 2 and `edges` 8 planes of that many values, laid out like the outputs of the same name.
     */
    void run(const float *gray, int width, int height, float *scores, float *edges) const;

    struct Layer {
        int inputs = 0;     // per output channel; 1 for a depthwise layer
        int outputs = 0;
        int kernel = 0;
        std::vector<float> weights;
        std::vector<float> bias;
    };

private:
    std::vector<Layer> layers;
};
