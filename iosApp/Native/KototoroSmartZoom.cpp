#include "include/KototoroSmartZoom.h"
#include "../../app/src/main/cpp/smartzoom/smart_zoom.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <numeric>
#include <vector>

namespace {

// Postprocessing follows core-ui SmartZoomModel.kt; keep these constants and
// the merge/association policy in sync with the same Android Pure model.
constexpr int Cell = 8;
constexpr int MaxCells = 300;
constexpr float FaintTextScore = .15f;
constexpr float TextScore = .45f;
constexpr float BalloonScore = .5f;
constexpr float SureBalloonScore = .75f;

struct Rect {
    float left, top, right, bottom;
    float width() const { return std::max(0.f, right - left); }
    float height() const { return std::max(0.f, bottom - top); }
    float area() const { return width() * height(); }
};

struct Detection {
    Rect rect;
    float score;
};

float overlap(Rect a, Rect b) {
    return Rect{std::max(a.left, b.left), std::max(a.top, b.top),
                std::min(a.right, b.right), std::min(a.bottom, b.bottom)}.area();
}

float iou(Rect a, Rect b, float shared) {
    return shared / std::max(1e-8f, a.area() + b.area() - shared);
}

bool containsCenter(Rect outer, Rect inner) {
    const float x = (inner.left + inner.right) * .5f;
    const float y = (inner.top + inner.bottom) * .5f;
    return x >= outer.left && y >= outer.top && x < outer.right && y < outer.bottom;
}

Rect clipped(Rect rect, int width, int height) {
    rect.left = std::clamp(rect.left, 0.f, float(width));
    rect.right = std::clamp(rect.right, 0.f, float(width));
    rect.top = std::clamp(rect.top, 0.f, float(height));
    rect.bottom = std::clamp(rect.bottom, 0.f, float(height));
    return rect;
}

// Each group starts with its best cell; score-squared agreeing cells refine
// its edges, while a nested duplicate is suppressed without changing edges.
std::vector<Detection> merge(const std::vector<Detection> &boxes) {
    std::vector<std::vector<Detection>> groups;
    for (auto box : boxes) {
        auto group = std::find_if(groups.begin(), groups.end(), [&](const auto &entries) {
            const auto best = entries.front().rect;
            float shared = overlap(best, box.rect);
            return iou(best, box.rect, shared) > .45f ||
                shared > .86f * std::min(best.area(), box.rect.area());
        });
        if (group == groups.end()) {
            groups.push_back({box});
        } else {
            const auto best = group->front().rect;
            if (iou(best, box.rect, overlap(best, box.rect)) > .6f) group->push_back(box);
        }
    }
    std::vector<Detection> result;
    result.reserve(groups.size());
    for (const auto &group : groups) {
        double total = 0, left = 0, top = 0, right = 0, bottom = 0;
        for (auto entry : group) {
            const double weight = double(entry.score) * entry.score;
            total += weight;
            left += weight * entry.rect.left;
            top += weight * entry.rect.top;
            right += weight * entry.rect.right;
            bottom += weight * entry.rect.bottom;
        }
        result.push_back({
            {float(left / total), float(top / total), float(right / total), float(bottom / total)},
            group.front().score,
        });
    }
    return result;
}

std::vector<Detection> find(const std::vector<float> &scores, const std::vector<float> &edges,
                            int width, int height, int plane, float threshold) {
    const int columns = width / Cell;
    const int cells = columns * (height / Cell);
    std::vector<int> indices;
    indices.reserve(cells);
    for (int i = 0; i < cells; ++i) {
        if (std::isfinite(scores[plane * cells + i]) && scores[plane * cells + i] > threshold) indices.push_back(i);
    }
    std::stable_sort(indices.begin(), indices.end(), [&](int a, int b) {
        return scores[plane * cells + a] > scores[plane * cells + b];
    });
    if (indices.size() > MaxCells) indices.resize(MaxCells);
    std::vector<Detection> boxes;
    for (int cell : indices) {
        const float x = (cell % columns + .5f) * Cell;
        const float y = (cell / columns + .5f) * Cell;
        const float l = edges[(plane * 4 + 0) * cells + cell];
        const float t = edges[(plane * 4 + 1) * cells + cell];
        const float r = edges[(plane * 4 + 2) * cells + cell];
        const float b = edges[(plane * 4 + 3) * cells + cell];
        if (!std::isfinite(l) || !std::isfinite(t) || !std::isfinite(r) || !std::isfinite(b)) continue;
        const Rect rect{x - l, y - t, x + r, y + b};
        if (rect.area() > 0.f) boxes.push_back({rect, scores[plane * cells + cell]});
    }
    return merge(boxes);
}

void sortByArea(std::vector<Detection> &boxes) {
    std::stable_sort(boxes.begin(), boxes.end(), [](auto a, auto b) {
        return a.rect.area() < b.rect.area();
    });
}

Rect outlineText(Rect balloon, const std::vector<Detection> &texts) {
    Rect box{};
    for (auto text : texts) {
        if (!containsCenter(balloon, text.rect)) continue;
        if (box.area() <= 0.f) box = text.rect;
        else box = {std::min(box.left, text.rect.left), std::min(box.top, text.rect.top),
                    std::max(box.right, text.rect.right), std::max(box.bottom, text.rect.bottom)};
    }
    return box;
}

KotoZoomBox target(Rect region, Rect hit, Rect text, Rect outline, float score, int width, int height) {
    region = clipped(region, width, height);
    hit = clipped(hit, width, height);
    text = clipped(text, width, height);
    outline = clipped(outline, width, height);
    return {region.left / width, region.top / height, region.width() / width, region.height() / height,
            hit.left / width, hit.top / height, hit.width() / width, hit.height() / height,
            text.left / width, text.top / height, text.width() / width, text.height() / height,
            score, outline.area() > 0.f,
            outline.left / width, outline.top / height, outline.width() / width, outline.height() / height};
}

std::vector<KotoZoomBox> targets(const std::vector<float> &scores, const std::vector<float> &edges,
                                 int width, int height) {
    auto texts = find(scores, edges, width, height, 0, FaintTextScore);
    auto balloons = find(scores, edges, width, height, 1, .3f);
    // Bright windows and faces can look like balloons; weaker detections
    // require some evidence of lettering. Use faint text for this test only.
    balloons.erase(std::remove_if(balloons.begin(), balloons.end(), [&](auto balloon) {
        if (balloon.score >= SureBalloonScore) return false;
        return balloon.score < BalloonScore ||
            std::none_of(texts.begin(), texts.end(), [&](auto text) {
                return overlap(text.rect, balloon.rect) > .6f * text.rect.area();
            });
    }), balloons.end());
    texts.erase(std::remove_if(texts.begin(), texts.end(), [](auto text) {
        return text.score < TextScore;
    }), texts.end());
    sortByArea(texts);
    sortByArea(balloons);
    std::vector<KotoZoomBox> result;
    result.reserve(texts.size() + balloons.size());
    // Eight input pixels give a comfortably touchable lettering halo.
    // A lettering entry points at the smallest enclosing detected balloon.
    constexpr float margin = 8.f;
    for (const auto text : texts) {
        auto balloon = std::find_if(balloons.begin(), balloons.end(), [&](auto entry) {
            return containsCenter(entry.rect, text.rect);
        });
        const Rect region = balloon != balloons.end() ? balloon->rect : text.rect;
        Rect hit = text.rect;
        hit.left -= margin;
        hit.top -= margin;
        hit.right += margin;
        hit.bottom += margin;
        result.push_back(target(region, hit, text.rect,
            balloon != balloons.end() ? outlineText(balloon->rect, texts) : Rect{},
            text.score, width, height));
    }
    // A balloon margin can be held directly, including a confident balloon
    // without a separate lettering detection.
    for (const auto balloon : balloons) {
        result.push_back(target(balloon.rect, balloon.rect, {}, outlineText(balloon.rect, texts), balloon.score, width, height));
    }
    result.erase(std::remove_if(result.begin(), result.end(), [](auto box) {
        return box.width <= 0.f || box.height <= 0.f || box.hitWidth <= 0.f || box.hitHeight <= 0.f;
    }), result.end());
    return result;
}

} // namespace

extern "C" int kototoro_smart_zoom_detect(const uint8_t *weights, size_t size,
                                          const uint8_t *grayscale, int width, int height,
                                          KotoZoomBox *boxes, int capacity) {
    if (!weights || !grayscale || !boxes || capacity < 0 ||
        width <= 0 || height <= 0 || width > 2048 || height > 2048 ||
        width % 32 || height % 32 || width * height > 524288) return -1;
    if (!capacity) return 0;
    try {
        auto net = SmartZoomNet::load(weights, size);
        if (!net) return -2;
        const int pixels = width * height;
        const int cells = pixels / 64;
        std::vector<float> input(pixels);
        for (int i = 0; i < pixels; ++i) input[i] = grayscale[i] / 255.f;
        std::vector<float> scores(2 * cells), edges(8 * cells);
        net->run(input.data(), width, height, scores.data(), edges.data());
        auto result = targets(scores, edges, width, height);
        const int count = std::min(capacity, int(result.size()));
        std::copy_n(result.begin(), count, boxes);
        return count;
    } catch (...) {
        return -3;
    }
}

namespace {

// Raster-mask form of the Pure outline tracer (SmartZoomOutline.kt).
// It uses grayscale paper shade because that is the reader's bounded
// preview input here; RGB pixels of the original are never changed.
using Mask = std::vector<uint8_t>;
constexpr int Notch = 5;
constexpr int Neck = 4;
constexpr int Border = 2;

Rect inflate(Rect box, float margin) {
    return {box.left - margin, box.top - margin, box.right + margin, box.bottom + margin};
}

template<typename F>
void eachPixel(Rect box, int w, int h, F action) {
    for (int y = std::max(0, int(box.top)); y <= std::min(h - 1, int(box.bottom)); ++y) {
        for (int x = std::max(0, int(box.left)); x <= std::min(w - 1, int(box.right)); ++x) action(y * w + x);
    }
}

template<typename F>
void neighbors(int i, int w, int h, F action) {
    const int x = i % w;
    if (x > 0) action(i - 1);
    if (x < w - 1) action(i + 1);
    if (i >= w) action(i - w);
    if (i < w * (h - 1)) action(i + w);
}

bool edgePixel(int i, int w, int h) {
    return i % w == 0 || i % w == w - 1 || i < w || i >= w * (h - 1);
}

template<typename F>
void flood(Mask &reached, std::vector<int> &queue, int w, int h, F open) {
    for (size_t head = 0; head < queue.size(); ++head) {
        neighbors(queue[head], w, h, [&](int next) {
            if (!reached[next] && open(next)) {
                reached[next] = 1;
                queue.push_back(next);
            }
        });
    }
}

Mask grow(const Mask &mask, int w, int h, int steps, bool outward) {
    constexpr int far = 1 << 24;
    std::vector<int> d(mask.size());
    for (size_t i = 0; i < mask.size(); ++i) d[i] = (bool(mask[i]) == outward) ? 0 : far;
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) {
        const int i = y * w + x;
        if (!d[i]) continue;
        if (x > 0) d[i] = std::min(d[i], d[i - 1] + 3);
        if (y > 0) {
            d[i] = std::min(d[i], d[i - w] + 3);
            if (x > 0) d[i] = std::min(d[i], d[i - w - 1] + 4);
            if (x < w - 1) d[i] = std::min(d[i], d[i - w + 1] + 4);
        }
    }
    for (int y = h - 1; y >= 0; --y) for (int x = w - 1; x >= 0; --x) {
        const int i = y * w + x;
        if (!d[i]) continue;
        if (x < w - 1) d[i] = std::min(d[i], d[i + 1] + 3);
        if (y < h - 1) {
            d[i] = std::min(d[i], d[i + w] + 3);
            if (x > 0) d[i] = std::min(d[i], d[i + w - 1] + 4);
            if (x < w - 1) d[i] = std::min(d[i], d[i + w + 1] + 4);
        }
    }
    Mask result(mask.size());
    for (size_t i = 0; i < mask.size(); ++i) result[i] = ((d[i] <= steps * 3) == outward);
    return result;
}

Mask close(const Mask &mask, int w, int h) {
    return grow(grow(mask, w, h, Notch, true), w, h, Notch, false);
}

void cutNecks(Mask &filled, std::vector<int> &queue, int w, int h, Rect text, int radius) {
    Mask body = filled;
    const auto closed = close(filled, w, h);
    eachPixel(text, w, h, [&](int i) { if (closed[i]) body[i] = 1; });
    const auto thick = grow(body, w, h, radius, false);
    Mask kept(body.size());
    queue.clear();
    eachPixel(text, w, h, [&](int i) {
        if (thick[i]) { kept[i] = 1; queue.push_back(i); }
    });
    if (queue.empty()) return;
    flood(kept, queue, w, h, [&](int i) { return thick[i]; });
    const auto reach = grow(kept, w, h, radius * 2 + 2, true);
    queue.clear();
    for (size_t i = 0; i < kept.size(); ++i) if (kept[i]) queue.push_back(int(i));
    flood(kept, queue, w, h, [&](int i) { return body[i] && reach[i]; });
    for (size_t i = 0; i < filled.size(); ++i) filled[i] = filled[i] && kept[i];
}

Mask roundedBox(Rect box, int w, int h) {
    Mask result(w * h);
    const float cx = (box.left + box.right) / 2;
    const float cy = (box.top + box.bottom) / 2;
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) {
        const float dx = (x + .5f - cx) / (box.width() / 2);
        const float dy = (y + .5f - cy) / (box.height() / 2);
        result[y * w + x] = dx * dx * dx * dx + dy * dy * dy * dy <= 1;
    }
    return result;
}

bool touchesOutside(const Mask &mask, int i, int w, int h) {
    return edgePixel(i, w, h) || !mask[i - 1] || !mask[i + 1] || !mask[i - w] || !mask[i + w];
}

bool trace(const Mask &paper, int w, int h, Rect balloon, Rect text, const Mask *limit, Mask &output) {
    const auto core = grow(paper, w, h, 1, false);
    Mask filled(paper.size());
    std::vector<int> queue;
    queue.reserve(paper.size());
    auto permitted = [&](int i) { return core[i] && (!limit || (*limit)[i]); };
    eachPixel(inflate(text, 2.f), w, h, [&](int i) {
        if (permitted(i)) { filled[i] = 1; queue.push_back(i); }
    });
    if (queue.empty()) return false;
    flood(filled, queue, w, h, permitted);
    if (limit) {
        int rim = 0, open = 0;
        for (int i = 0; i < w * h; ++i) {
            if (!(*limit)[i] || !touchesOutside(*limit, i, w, h)) continue;
            ++rim;
            if (filled[i]) ++open;
        }
        if (open > rim * .3f) return false;
    }
    cutNecks(filled, queue, w, h, text, limit ? Neck * 2 : Neck);
    // Recover the ink enclosed by the paper (letters must remain visible).
    Mask outside(paper.size());
    queue.clear();
    for (int i = 0; i < w * h; ++i) if (edgePixel(i, w, h)) {
        if (filled[i]) return false;
        outside[i] = 1;
        queue.push_back(i);
    }
    flood(outside, queue, w, h, [&](int i) { return !filled[i]; });
    Mask mask(paper.size());
    for (size_t i = 0; i < paper.size(); ++i) mask[i] = !outside[i];
    const auto closed = close(mask, w, h);
    eachPixel(text, w, h, [&](int i) { if (closed[i]) mask[i] = 1; });
    mask = grow(grow(mask, w, h, 2, false), w, h, 2 + 1 + Border, true);
    // Pure draws the largest closed contour. Keep its connected raster mask
    // here, ignoring any smaller detached components, then confirm the text
    // and detected balloon still agree.
    Mask seen(mask.size());
    std::vector<int> best;
    int bestRim = 0;
    for (int i = 0; i < w * h; ++i) if (mask[i] && !seen[i]) {
        queue.clear();
        queue.push_back(i);
        seen[i] = 1;
        flood(seen, queue, w, h, [&](int j) { return mask[j]; });
        int rim = 0;
        for (auto pixel : queue) if (touchesOutside(mask, pixel, w, h)) ++rim;
        if (rim > bestRim) { bestRim = rim; best = queue; }
    }
    if (bestRim < 24) return false;
    Rect bounds{float(w), float(h), 0, 0};
    output.assign(mask.size(), 0);
    for (int i : best) {
        output[i] = 255;
        const float x = float(i % w), y = float(i / w);
        bounds.left = std::min(bounds.left, x);
        bounds.top = std::min(bounds.top, y);
        bounds.right = std::max(bounds.right, x + 1);
        bounds.bottom = std::max(bounds.bottom, y + 1);
    }
    int total = 0, covered = 0;
    eachPixel(text, w, h, [&](int i) { ++total; if (output[i]) ++covered; });
    if (total == 0 || covered < total * .97f ||
        iou(bounds, balloon, overlap(bounds, balloon)) < .7f) return false;
    // The contour's acceptance threshold allows small flood-fill leaks. A transparent
    // pinhole over a letter shows the background through its ink in the floating lens.
    // Keep the actual source pixels across the accepted lettering rectangle.
    eachPixel(text, w, h, [&](int i) { output[i] = 255; });
    return true;
}

bool validNormalized(float x, float y, float w, float h) {
    return std::isfinite(x) && std::isfinite(y) && std::isfinite(w) && std::isfinite(h) &&
        x >= 0.f && y >= 0.f && w > 0.f && h > 0.f && x + w <= 1.0001f && y + h <= 1.0001f;
}

int paperShade(const uint8_t *gray, int w, int h, Rect text) {
    std::array<int, 16> counts{}, sums{};
    eachPixel(inflate(text, 3.f), w, h, [&](int i) {
        const int bin = gray[i] / 16;
        counts[bin]++;
        sums[bin] += gray[i];
    });
    const int best = int(std::max_element(counts.begin(), counts.end()) - counts.begin());
    return counts[best] ? sums[best] / counts[best] : -1;
}

} // namespace

extern "C" int kototoro_smart_zoom_outline(const uint8_t *gray, int width, int height,
                                           float bx, float by, float bw, float bh,
                                           float tx, float ty, float tw, float th,
                                           uint8_t *alpha) {
    if (!gray || !alpha || width < 8 || height < 8 || width > 256 || height > 256 ||
        !validNormalized(bx, by, bw, bh) || !validNormalized(tx, ty, tw, th)) return 0;
    const Rect balloon = clipped({bx * width, by * height, (bx + bw) * width, (by + bh) * height}, width, height);
    const Rect text = clipped({tx * width, ty * height, (tx + tw) * width, (ty + th) * height}, width, height);
    if (balloon.width() < 8 || balloon.height() < 8) return 0;
    try {
        const int shade = paperShade(gray, width, height, text);
        if (shade < 0) return 0;
        const auto limit = roundedBox(inflate(balloon, std::max(balloon.width(), balloon.height()) * .02f), width, height);
        Mask paper(width * height), output;
        for (const Mask *clip : std::array<const Mask *, 2>{nullptr, &limit}) {
            for (const int tolerance : {44, 24, 12}) {
                for (int i = 0; i < width * height; ++i) paper[i] = std::abs(int(gray[i]) - shade) <= tolerance;
                if (trace(paper, width, height, balloon, text, clip, output)) {
                    std::copy(output.begin(), output.end(), alpha);
                    return 1;
                }
            }
        }
    } catch (...) {
        return 0;
    }
    return 0;
}
