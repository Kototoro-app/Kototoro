#include "smart_zoom.h"

#include <jni.h>

#include <exception>

namespace {

SmartZoomNet *net(jlong handle) { return reinterpret_cast<SmartZoomNet *>(handle); }

std::vector<float> floats(JNIEnv *env, jfloatArray array) {
    std::vector<float> values(env->GetArrayLength(array));
    env->GetFloatArrayRegion(array, 0, jsize(values.size()), values.data());
    return values;
}

} // namespace

// Failures are reported as 0 or false: C++ exceptions must not cross into Java.

extern "C" JNIEXPORT jlong JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_SmartZoomNative_load(JNIEnv *env, jobject, jbyteArray file) {
    try {
        std::vector<uint8_t> bytes(env->GetArrayLength(file));
        env->GetByteArrayRegion(file, 0, jsize(bytes.size()), reinterpret_cast<jbyte *>(bytes.data()));
        return reinterpret_cast<jlong>(SmartZoomNet::load(bytes.data(), bytes.size()).release());
    } catch (const std::exception &) {
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_SmartZoomNative_run(JNIEnv *env, jobject, jlong handle,
        jfloatArray input, jint width, jint height, jfloatArray scores, jfloatArray edges) {
    const jlong pixels = jlong(width) * height;
    if (width <= 0 || height <= 0 || width % 32 != 0 || height % 32 != 0 || env->GetArrayLength(input) != pixels ||
        env->GetArrayLength(scores) != pixels / 32 || env->GetArrayLength(edges) != pixels / 8) {
        return JNI_FALSE;
    }
    try {
        const std::vector<float> gray = floats(env, input);
        std::vector<float> found(pixels / 32), sides(pixels / 8);
        net(handle)->run(gray.data(), width, height, found.data(), sides.data());
        env->SetFloatArrayRegion(scores, 0, jsize(found.size()), found.data());
        env->SetFloatArrayRegion(edges, 0, jsize(sides.size()), sides.data());
        return JNI_TRUE;
    } catch (const std::exception &) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_SmartZoomNative_free(JNIEnv *, jobject, jlong handle) {
    delete net(handle);
}
