#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "kototoro_lan_pake.h"
#include "mbedtls/platform_util.h"

typedef struct {
    JavaVM *vm;
    jobject socket;
    jmethodID send;
    jmethodID receive;
    koto_lan_pake *pair;
} bridge;

static JNIEnv *env_of(bridge *b) {
    JNIEnv *env = NULL;
    if ((*b->vm)->GetEnv(b->vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return NULL;
    return env;
}

static int transfer(bridge *b, const uint8_t *out, uint8_t *in, size_t length) {
    JNIEnv *env = env_of(b);
    if (!env || length == 0 || length > 65536) return -1;
    jbyteArray buffer = (*env)->NewByteArray(env, (jsize)length);
    if (!buffer) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return -1;
    }
    jint count = -1;
    if (out) (*env)->SetByteArrayRegion(env, buffer, 0, (jsize)length, (const jbyte *)out);
    if (!(*env)->ExceptionCheck(env)) {
        count = (*env)->CallIntMethod(env, b->socket, out ? b->send : b->receive, buffer);
        if (!out && count > 0 && (size_t)count <= length && !(*env)->ExceptionCheck(env)) {
            (*env)->GetByteArrayRegion(env, buffer, 0, count, (jbyte *)in);
        }
    }
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        count = -1;
    }
    (*env)->DeleteLocalRef(env, buffer);
    return count >= 0 && (size_t)count <= length ? count : -1;
}

static int sock_send(void *opaque, const uint8_t *buf, size_t n) {
    return transfer(opaque, buf, NULL, n);
}

static int sock_receive(void *opaque, uint8_t *buf, size_t n) {
    return transfer(opaque, NULL, buf, n);
}

JNIEXPORT jlong JNICALL Java_org_skepsun_kototoro_core_library_LanPakeNative_create(
    JNIEnv *env, jobject ignored, jboolean initiator, jint method, jstring id, jbyteArray secret, jobject socket) {
    (void)ignored;
    if (!id || !secret || !socket) return 0;
    jsize count = (*env)->GetArrayLength(env, secret);
    if (count != 6 && count != 32) return 0;
    bridge *b = calloc(1, sizeof(*b));
    if (!b) return 0;
    if ((*env)->GetJavaVM(env, &b->vm) != JNI_OK) goto failed;
    b->socket = (*env)->NewGlobalRef(env, socket);
    if (!b->socket) goto failed;
    jclass klass = (*env)->GetObjectClass(env, socket);
    if (!klass) goto failed;
    b->send = (*env)->GetMethodID(env, klass, "sendBytes", "([B)I");
    if (b->send) b->receive = (*env)->GetMethodID(env, klass, "receiveBytes", "([B)I");
    (*env)->DeleteLocalRef(env, klass);
    if (!b->send || !b->receive) goto failed;
    const char *text = (*env)->GetStringUTFChars(env, id, NULL);
    if (!text) goto failed;
    uint8_t bytes[32] = {0};
    (*env)->GetByteArrayRegion(env, secret, 0, count, (jbyte *)bytes);
    if (!(*env)->ExceptionCheck(env)) {
        b->pair = koto_lan_pake_create(initiator ? 1 : 0, (enum koto_lan_method)method, text,
                                      bytes, (size_t)count, sock_send, sock_receive, b);
    }
    mbedtls_platform_zeroize(bytes, sizeof(bytes));
    (*env)->ReleaseStringUTFChars(env, id, text);
    if (b->pair) return (jlong)(intptr_t)b;
failed:
    if (b->socket) (*env)->DeleteGlobalRef(env, b->socket);
    free(b);
    return 0;
}

JNIEXPORT jboolean JNICALL Java_org_skepsun_kototoro_core_library_LanPakeNative_handshake(
    JNIEnv *env, jobject ignored, jlong handle) {
    (void)env; (void)ignored;
    bridge *b = (bridge *)(intptr_t)handle;
    return b && koto_lan_pake_handshake(b->pair) == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_org_skepsun_kototoro_core_library_LanPakeNative_write(
    JNIEnv *env, jobject ignored, jlong handle, jint type, jbyteArray payload) {
    (void)ignored;
    bridge *b = (bridge *)(intptr_t)handle;
    if (!b || !payload) return JNI_FALSE;
    jsize length = (*env)->GetArrayLength(env, payload);
    if (length < 1 || length > KOTO_LAN_MAX_IDENTITY) return JNI_FALSE;
    jbyte *bytes = (*env)->GetByteArrayElements(env, payload, NULL);
    if (!bytes) return JNI_FALSE;
    int rc = koto_lan_pake_write(b->pair, (enum koto_lan_message)type, (const uint8_t *)bytes, (size_t)length);
    (*env)->ReleaseByteArrayElements(env, payload, bytes, JNI_ABORT);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jbyteArray JNICALL Java_org_skepsun_kototoro_core_library_LanPakeNative_read(
    JNIEnv *env, jobject ignored, jlong handle, jint type, jint max_length) {
    (void)ignored;
    bridge *b = (bridge *)(intptr_t)handle;
    if (!b || max_length < 1 || max_length > KOTO_LAN_MAX_IDENTITY) return NULL;
    uint8_t buffer[KOTO_LAN_MAX_IDENTITY];
    int length = koto_lan_pake_read(b->pair, (enum koto_lan_message)type, buffer, (size_t)max_length);
    if (length <= 0) return NULL;
    jbyteArray payload = (*env)->NewByteArray(env, (jsize)length);
    if (payload) (*env)->SetByteArrayRegion(env, payload, 0, (jsize)length, (const jbyte *)buffer);
    return payload;
}

JNIEXPORT void JNICALL Java_org_skepsun_kototoro_core_library_LanPakeNative_destroy(
    JNIEnv *env, jobject ignored, jlong handle) {
    (void)ignored;
    bridge *b = (bridge *)(intptr_t)handle;
    if (!b) return;
    koto_lan_pake_destroy(b->pair);
    (*env)->DeleteGlobalRef(env, b->socket);
    free(b);
}
