#include "smart_zoom.h"

#include <pthread.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace {

using Layer = SmartZoomNet::Layer;

constexpr int LANES = 4;
constexpr int PANEL = 2 * LANES;    // output channels computed together
constexpr int BORDER = 2;           // zeros around a map, enough for the 5 x 5 kernels

// GCC/Clang vectors: NEON on ARM and SSE on x86 from the same source.
typedef float Vec __attribute__((vector_size(LANES * sizeof(float))));

inline Vec loadVec(const float *from) {
    Vec v;
    memcpy(&v, from, sizeof(v));
    return v;
}

inline void storeVec(float *to, Vec v) { memcpy(to, &v, sizeof(v)); }

inline Vec positive(Vec v) { return v > 0.f ? v : Vec{}; }

/** A feature map: all channels of a pixel lie next to each other. */
struct Map {
    int channels, height, width;
    std::vector<float> data;

    Map(int channels, int height, int width) : channels(channels), height(height), width(width),
        data(size_t(channels) * (height + 2 * BORDER) * (width + 2 * BORDER)) {}

    int stride() const { return channels * (width + 2 * BORDER); }
    float *row(int y) { return data.data() + (y + BORDER) * stride() + BORDER * channels; }
    const float *row(int y) const { return const_cast<Map *>(this)->row(y); }
};

/** Splits the rows between this thread and a second one. */
template<typename Work>
void forRows(int height, const Work &work) {
    struct Part {
        const Work &work;
        int from, to;
    } part{work, height / 2, height};
    pthread_t thread;
    const bool started = pthread_create(&thread, nullptr, [](void *argument) -> void * {
        const Part &it = *static_cast<Part *>(argument);
        it.work(it.from, it.to);
        return nullptr;
    }, &part) == 0;
    work(0, started ? part.from : height);
    if (started) pthread_join(thread, nullptr);
}

/** One panel of a 1 x 1 convolution for `COUNT` neighbouring pixels. */
template<int COUNT>
inline void multiply(const float *in, int inputs, const float *weights, const float *bias, Vec (&sum)[COUNT][2]) {
    for (int p = 0; p < COUNT; p++) {
        sum[p][0] = loadVec(bias);
        sum[p][1] = loadVec(bias + LANES);
    }
    for (int c = 0; c < inputs; c++) {
        const Vec low = loadVec(weights + c * PANEL);
        const Vec high = loadVec(weights + c * PANEL + LANES);
        for (int p = 0; p < COUNT; p++) {
            const float x = in[p * inputs + c];
            sum[p][0] += low * x;
            sum[p][1] += high * x;
        }
    }
}

template<int COUNT>
inline void mixPixels(const Layer &layer, const float *in, const float *skip, bool relu, float *out) {
    for (int o = 0; o < layer.outputs; o += PANEL) {
        Vec sum[COUNT][2];
        multiply<COUNT>(in, layer.inputs, layer.weights.data() + o * layer.inputs, layer.bias.data() + o, sum);
        const int count = std::min(PANEL, layer.outputs - o);
        for (int p = 0; p < COUNT; p++) {
            float values[PANEL];
            float *to = out + p * layer.outputs + o;
            float *target = count == PANEL ? to : values;
            for (int half = 0; half < 2; half++) {
                Vec v = sum[p][half];
                if (skip != nullptr) v += loadVec(skip + p * layer.outputs + o + half * LANES);
                storeVec(target + half * LANES, relu ? positive(v) : v);
            }
            if (target != to) memcpy(to, values, count * sizeof(float));
        }
    }
}

/** A 1 x 1 convolution of one row, with `skip` added before the activation. */
void mixRow(const Layer &layer, const float *in, const float *skip, bool relu, int width, float *out) {
    int x = 0;
    for (; x + 4 <= width; x += 4) {
        mixPixels<4>(layer, in + x * layer.inputs, skip ? skip + x * layer.outputs : nullptr, relu,
            out + x * layer.outputs);
    }
    for (; x < width; x++) {
        mixPixels<1>(layer, in + x * layer.inputs, skip ? skip + x * layer.outputs : nullptr, relu,
            out + x * layer.outputs);
    }
}

/** A depthwise convolution with activation of one row; `in` is the pixel under the middle of the first kernel. */
template<int KERNEL>
void spreadRow(const Layer &layer, const float *in, int inStride, int step, int width, float *out) {
    const int channels = layer.outputs;
    for (int x = 0; x < width; x++, in += step * channels, out += channels) {
        for (int c = 0; c < channels; c += LANES) {
            Vec sum = loadVec(layer.bias.data() + c);
            const float *weights = layer.weights.data() + c;
            for (int i = 0; i < KERNEL; i++) {
                const float *line = in + (i - KERNEL / 2) * inStride - KERNEL / 2 * channels + c;
                for (int j = 0; j < KERNEL; j++, weights += channels) {
                    sum += loadVec(weights) * loadVec(line + j * channels);
                }
            }
            storeVec(out + c, positive(sum));
        }
    }
}

/** The network's building block: depthwise, then 1 x 1, with a shortcut where nothing changes size. */
Map block(const Layer *layers, const Map &in, int step = 1) {
    const Layer &spread = layers[0];
    const Layer &mix = layers[1];
    Map out(mix.outputs, in.height / step, in.width / step);
    const bool shortcut = step == 1 && in.channels == out.channels;
    forRows(out.height, [&](int from, int to) {
        std::vector<float> line(size_t(out.width) * in.channels);
        for (int y = from; y < to; y++) {
            const auto depthwise = spread.kernel == 3 ? spreadRow<3> : spreadRow<5>;
            depthwise(spread, in.row(y * step), in.stride(), step, out.width, line.data());
            mixRow(mix, line.data(), shortcut ? in.row(y) : nullptr, true, out.width, out.row(y));
        }
    });
    return out;
}

/** The first layer sees one gray channel, so each 3 x 3 patch is the input of a 1 x 1 convolution. */
Map stem(const Layer &layer, const float *gray, int width, int height) {
    Map image(1, height, width);
    for (int y = 0; y < height; y++) {
        float *row = image.row(y);
        for (int x = 0; x < width; x++) row[x] = (gray[y * width + x] - .5f) * 4;
    }
    Map out(layer.outputs, height / 2, width / 2);
    forRows(out.height, [&](int from, int to) {
        std::vector<float> patches(size_t(out.width) * 9);
        for (int y = from; y < to; y++) {
            float *patch = patches.data();
            for (int x = 0; x < out.width; x++) {
                for (int i = -1; i <= 1; i++) {
                    for (int j = -1; j <= 1; j++) *patch++ = image.row(y * 2 + i)[x * 2 + j];
                }
            }
            mixRow(layer, patches.data(), nullptr, true, out.width, out.row(y));
        }
    });
    return out;
}

/** Brings `in` to the common width and adds the next smaller level, enlarged twice, to it. */
Map merge(const Layer &layer, const Map &in, const Map *smaller) {
    Map out(layer.outputs, in.height, in.width);
    forRows(out.height, [&](int from, int to) {
        for (int y = from; y < to; y++) {
            float *row = out.row(y);
            mixRow(layer, in.row(y), nullptr, true, out.width, row);
            if (smaller == nullptr) continue;
            const float *add = smaller->row(y / 2);
            for (int x = 0; x < out.width; x++, row += out.channels) {
                for (int c = 0; c < out.channels; c++) row[c] += add[x / 2 * out.channels + c];
            }
        }
    });
    return out;
}

float fromHalf(const uint8_t *bytes) {
    const int bits = bytes[0] | bytes[1] << 8;
    const int exponent = bits >> 10 & 31;
    const int fraction = bits & 1023;
    const float value = exponent == 0 ? std::ldexp(float(fraction), -24)
        : std::ldexp(float(fraction + 1024), exponent - 25);
    return bits >> 15 ? -value : value;
}

/** Inputs per output, outputs and kernel of every layer, in the order of the file. Depthwise ones have one input. */
constexpr int LAYERS[][3] = {
    // stem, down to 1/4
    {1, 12, 3}, {1, 12, 3}, {12, 24, 1}, {1, 24, 3}, {24, 24, 1},
    // 1/8
    {1, 24, 3}, {24, 48, 1}, {1, 48, 3}, {48, 48, 1}, {1, 48, 3}, {48, 48, 1},
    // 1/16
    {1, 48, 3}, {48, 112, 1}, {1, 112, 5}, {112, 112, 1}, {1, 112, 5}, {112, 112, 1},
    // 1/32
    {1, 112, 3}, {112, 160, 1}, {1, 160, 5}, {160, 160, 1}, {1, 160, 5}, {160, 160, 1}, {1, 160, 5}, {160, 160, 1},
    // back up to 1/8
    {160, 64, 1}, {112, 64, 1}, {1, 64, 3}, {64, 64, 1}, {48, 64, 1}, {1, 64, 3}, {64, 64, 1},
    // lettering, then balloons
    {1, 64, 5}, {64, 64, 1}, {1, 64, 5}, {64, 64, 1}, {64, 5, 1},
    {1, 64, 5}, {64, 64, 1}, {1, 64, 5}, {64, 64, 1}, {64, 5, 1},
};

} // namespace

std::unique_ptr<SmartZoomNet> SmartZoomNet::load(const uint8_t *file, size_t size) {
    size_t expected = 0;
    for (const auto &shape : LAYERS) expected += 2 * shape[1] * (shape[0] * shape[2] * shape[2] + 1);
    if (size != expected) return nullptr;
    std::unique_ptr<SmartZoomNet> net(new SmartZoomNet());
    for (const auto &shape : LAYERS) {
        // The first layer is a 1 x 1 convolution of whole patches, see stem().
        const bool mixes = shape[2] == 1 || net->layers.empty();
        const int taps = shape[2] * shape[2];
        Layer layer{mixes ? shape[0] * taps : 1, shape[1], shape[2], {}, {}};
        const int padded = (layer.outputs + PANEL - 1) / PANEL * PANEL;
        const int perOutput = shape[0] * taps;
        layer.weights.resize(size_t(padded) * perOutput);
        layer.bias.resize(padded);
        for (int o = 0; o < layer.outputs; o++) {
            for (int i = 0; i < perOutput; i++, file += 2) {
                const int at = mixes ? (o / PANEL * perOutput + i) * PANEL + o % PANEL : i * layer.outputs + o;
                layer.weights[at] = fromHalf(file);
            }
        }
        for (int o = 0; o < layer.outputs; o++, file += 2) layer.bias[o] = fromHalf(file);
        net->layers.push_back(std::move(layer));
    }
    return net;
}

void SmartZoomNet::run(const float *gray, int width, int height, float *scores, float *edges) const {
    const Layer *next = layers.data();
    const auto apply = [&](const Map &in, int step = 1) {
        next += 2;
        return block(next - 2, in, step);
    };
    const Map quarter = apply(apply(stem(*next++, gray, width, height), 2));
    const Map eighth = apply(apply(apply(quarter, 2)));
    const Map sixteenth = apply(apply(apply(eighth, 2)));
    const Map deepest = apply(apply(apply(apply(sixteenth, 2))));

    const Map top = merge(*next++, deepest, nullptr);
    const Map middle = apply(merge(*next++, sixteenth, &top));
    const Map shared = apply(merge(*next++, eighth, &middle));

    const int cells = shared.width * shared.height;
    for (int kind = 0; kind < 2; kind++) {
        const Map features = apply(apply(shared));
        const Layer &last = *next++;
        std::vector<float> line(size_t(shared.width) * last.outputs);
        for (int y = 0; y < shared.height; y++) {
            mixRow(last, features.row(y), nullptr, false, shared.width, line.data());
            for (int x = 0; x < shared.width; x++) {
                const float *values = line.data() + x * last.outputs;
                const int cell = y * shared.width + x;
                scores[kind * cells + cell] = 1 / (1 + std::exp(-values[0]));
                for (int side = 0; side < 4; side++) {
                    edges[(kind * 4 + side) * cells + cell] =
                        std::exp(std::min(std::max(values[1 + side], -6.f), 5.5f)) * 8;
                }
            }
        }
    }
}
