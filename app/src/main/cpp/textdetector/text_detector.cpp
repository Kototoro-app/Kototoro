#include "text_detector.h"

#include <algorithm>

#include <opencv2/core/core.hpp>
#include <opencv2/imgproc/imgproc.hpp>

namespace textdetector {
namespace {

void writePlanar(const cv::Mat &rgb, float *out) {
    const size_t plane = static_cast<size_t>(rgb.cols) * rgb.rows;
    size_t index = 0;
    for (int y = 0; y < rgb.rows; ++y) {
        const uint8_t *row = rgb.ptr<uint8_t>(y);
        for (int x = 0; x < rgb.cols; ++x, ++index, row += 3) {
            out[index] = row[0] / 127.5f - 1.f;
            out[plane + index] = row[1] / 127.5f - 1.f;
            out[plane * 2 + index] = row[2] / 127.5f - 1.f;
        }
    }
}

float meanInside(const cv::Mat &probabilities, const std::vector<cv::Point> &contour) {
    const cv::Rect bounds = cv::boundingRect(contour);
    cv::Mat mask = cv::Mat::zeros(bounds.size(), CV_8UC1);
    std::vector<std::vector<cv::Point>> polygons(1);
    polygons[0].reserve(contour.size());
    for (const cv::Point &point : contour) polygons[0].push_back(point - bounds.tl());
    cv::fillPoly(mask, polygons, cv::Scalar::all(1.0));
    double sum = 0;
    size_t count = 0;
    for (int y = 0; y < bounds.height; ++y) {
        const float *row = probabilities.ptr<float>(bounds.y + y) + bounds.x;
        const uint8_t *inside = mask.ptr<uint8_t>(y);
        for (int x = 0; x < bounds.width; ++x) {
            if (inside[x]) {
                sum += row[x];
                ++count;
            }
        }
    }
    return count == 0 ? 0.f : static_cast<float>(sum / count);
}

}  // namespace

void preparePage(const RgbaImage &image, int width, int height, int paddedWidth, int paddedHeight, float *out) {
    cv::Mat rgb(image.height, image.width, CV_8UC3);
    for (int y = 0; y < image.height; ++y) {
        const uint8_t *source = image.pixels + static_cast<size_t>(y) * image.stride;
        uint8_t *target = rgb.ptr<uint8_t>(y);
        for (int x = 0; x < image.width; ++x, source += 4, target += 3) {
            target[0] = source[0];
            target[1] = source[1];
            target[2] = source[2];
        }
    }
    cv::Mat resized;
    cv::resize(rgb, resized, cv::Size(width, height), 0, 0, cv::INTER_LINEAR);
    cv::Mat filtered;
    cv::bilateralFilter(resized, filtered, 17, 80.0, 80.0);
    cv::Mat padded = cv::Mat::zeros(paddedHeight, paddedWidth, CV_8UC3);
    filtered.copyTo(padded(cv::Rect(0, 0, width, height)));
    writePlanar(padded, out);
}

void prepareStrips(const RgbaImage &image, bool transpose, const std::vector<int> &stripTops, int patchSize,
                   int outputSize, float *out) {
    const int longSide = transpose ? image.width : image.height;
    const int shortSide = transpose ? image.height : image.width;
    cv::Mat square = cv::Mat::zeros(patchSize, patchSize, CV_8UC3);
    for (size_t slot = 0; slot < stripTops.size(); ++slot) {
        const int left = static_cast<int>(slot) * shortSide;
        const int rows = std::min(patchSize, longSide - stripTops[slot]);
        for (int y = 0; y < rows; ++y) {
            const int along = stripTops[slot] + y;
            uint8_t *target = square.ptr<uint8_t>(y) + static_cast<size_t>(left) * 3;
            for (int x = 0; x < shortSide; ++x, target += 3) {
                const uint8_t *source = transpose
                    ? image.pixels + static_cast<size_t>(x) * image.stride + static_cast<size_t>(along) * 4
                    : image.pixels + static_cast<size_t>(along) * image.stride + static_cast<size_t>(x) * 4;
                target[0] = source[0];
                target[1] = source[1];
                target[2] = source[2];
            }
        }
    }
    cv::Mat resized;
    cv::resize(square, resized, cv::Size(outputSize, outputSize), 0, 0, cv::INTER_LINEAR);
    writePlanar(resized, out);
}

std::vector<ContourBox> findBoxes(const float *probabilities, const uint8_t *mask, int width, int height,
                                  int maxContours, int minPoints, float minSide) {
    const cv::Mat probabilityMap(height, width, CV_32FC1, const_cast<float *>(probabilities));
    const cv::Mat binary(height, width, CV_8UC1, const_cast<uint8_t *>(mask));
    std::vector<std::vector<cv::Point>> contours;
    cv::findContours(binary, contours, cv::RETR_LIST, cv::CHAIN_APPROX_SIMPLE);
    std::vector<ContourBox> boxes;
    const size_t count = std::min(contours.size(), static_cast<size_t>(maxContours));
    for (size_t i = 0; i < count; ++i) {
        const std::vector<cv::Point> &contour = contours[i];
        if (static_cast<int>(contour.size()) < minPoints) continue;
        const cv::RotatedRect box = cv::minAreaRect(contour);
        if (std::min(box.size.width, box.size.height) < minSide) continue;
        boxes.push_back({box.center.x, box.center.y, box.size.width, box.size.height, box.angle,
                         meanInside(probabilityMap, contour)});
    }
    return boxes;
}

}  // namespace textdetector
