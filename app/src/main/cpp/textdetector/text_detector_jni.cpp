#include "text_detector.h"

#include <android/bitmap.h>
#include <jni.h>

#include <exception>
#include <new>
#include <stdexcept>
#include <vector>

namespace {

void throwJava(JNIEnv *env, const char *type, const char *message) {
    if (env->ExceptionCheck()) return;
    if (jclass exception = env->FindClass(type)) env->ThrowNew(exception, message);
}

// C++ exceptions must not cross into Java.
template <typename Body>
void guarded(JNIEnv *env, Body body) {
    try {
        body();
    } catch (const std::bad_alloc &) {
        throwJava(env, "java/lang/OutOfMemoryError", "Text detector");
    } catch (const std::exception &error) {
        throwJava(env, "java/lang/IllegalStateException", error.what());
    }
}

class LockedBitmap {
public:
    LockedBitmap(JNIEnv *env, jobject bitmap) : env_(env), bitmap_(bitmap) {
        AndroidBitmapInfo info{};
        if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
            return;
        }
        void *pixels = nullptr;
        if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return;
        image = {static_cast<const uint8_t *>(pixels), static_cast<int>(info.width),
                 static_cast<int>(info.height), static_cast<int>(info.stride)};
    }
    ~LockedBitmap() {
        if (image.pixels != nullptr) AndroidBitmap_unlockPixels(env_, bitmap_);
    }
    LockedBitmap(const LockedBitmap &) = delete;
    LockedBitmap &operator=(const LockedBitmap &) = delete;

    textdetector::RgbaImage image{};

private:
    JNIEnv *env_;
    jobject bitmap_;
};

float *outputBuffer(JNIEnv *env, jobject buffer, int width, int height) {
    auto *address = static_cast<float *>(env->GetDirectBufferAddress(buffer));
    const jlong needed = static_cast<jlong>(width) * height * 3;
    if (address == nullptr || env->GetDirectBufferCapacity(buffer) < needed) {
        throwJava(env, "java/lang/IllegalArgumentException", "Output buffer is too small");
        return nullptr;
    }
    return address;
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_TextDetectorNative_nativePreparePage(
    JNIEnv *env, jobject, jobject bitmap, jint width, jint height, jint paddedWidth, jint paddedHeight,
    jobject buffer) {
    float *out = outputBuffer(env, buffer, paddedWidth, paddedHeight);
    if (out == nullptr) return;
    LockedBitmap locked(env, bitmap);
    if (locked.image.pixels == nullptr) {
        throwJava(env, "java/lang/IllegalArgumentException", "Expected a readable ARGB_8888 bitmap");
        return;
    }
    guarded(env, [&] { textdetector::preparePage(locked.image, width, height, paddedWidth, paddedHeight, out); });
}

extern "C" JNIEXPORT void JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_TextDetectorNative_nativePrepareStrips(
    JNIEnv *env, jobject, jobject bitmap, jboolean transpose, jintArray stripTops, jint patchSize,
    jint outputSize, jobject buffer) {
    float *out = outputBuffer(env, buffer, outputSize, outputSize);
    if (out == nullptr) return;
    LockedBitmap locked(env, bitmap);
    if (locked.image.pixels == nullptr) {
        throwJava(env, "java/lang/IllegalArgumentException", "Expected a readable ARGB_8888 bitmap");
        return;
    }
    guarded(env, [&] {
        std::vector<int> tops(env->GetArrayLength(stripTops));
        env->GetIntArrayRegion(stripTops, 0, static_cast<jsize>(tops.size()), tops.data());
        const int longSide = transpose ? locked.image.width : locked.image.height;
        const int shortSide = transpose ? locked.image.height : locked.image.width;
        for (int top : tops) {
            if (top < 0 || top >= longSide) throw std::out_of_range("Strip outside the image");
        }
        if (static_cast<jlong>(tops.size()) * shortSide > patchSize) throw std::out_of_range("Too many strips");
        textdetector::prepareStrips(locked.image, transpose, tops, patchSize, outputSize, out);
    });
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_TextDetectorNative_nativeFindBoxes(
    JNIEnv *env, jobject, jfloatArray probabilities, jbyteArray mask, jint width, jint height,
    jint maxContours, jint minPoints, jfloat minSide) {
    const jlong size = static_cast<jlong>(width) * height;
    if (width <= 0 || height <= 0 || env->GetArrayLength(probabilities) < size ||
        env->GetArrayLength(mask) < size) {
        throwJava(env, "java/lang/IllegalArgumentException", "Map size does not match");
        return nullptr;
    }
    jfloatArray result = nullptr;
    guarded(env, [&] {
        std::vector<float> values(size);
        std::vector<uint8_t> pixels(size);
        env->GetFloatArrayRegion(probabilities, 0, static_cast<jsize>(size), values.data());
        env->GetByteArrayRegion(mask, 0, static_cast<jsize>(size), reinterpret_cast<jbyte *>(pixels.data()));
        const auto boxes = textdetector::findBoxes(values.data(), pixels.data(), width, height, maxContours,
                                                   minPoints, minSide);
        static_assert(sizeof(textdetector::ContourBox) == 6 * sizeof(jfloat));
        const auto length = static_cast<jsize>(boxes.size() * 6);
        result = env->NewFloatArray(length);
        if (result != nullptr && length > 0) {
            env->SetFloatArrayRegion(result, 0, length, reinterpret_cast<const jfloat *>(boxes.data()));
        }
    });
    return result;
}
