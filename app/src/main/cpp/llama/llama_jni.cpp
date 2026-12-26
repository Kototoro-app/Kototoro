// Greedy text completion with llama.cpp for LlamaModel.kt.
#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <exception>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

#include "llama.h"

// One sequence at a time is all that is needed, which the plain batch functions still cover.
#pragma clang diagnostic ignored "-Wdeprecated-declarations"

namespace {

constexpr const char * TAG = "LlamaModel";
constexpr int BATCH_TOKENS = 512;

struct Session {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    int context_tokens = 0;
    std::atomic<bool> cancelled{false};

    ~Session() {
        if (context) llama_free(context);
        if (model) llama_model_free(model);
    }
};

void log_message(ggml_log_level level, const char * text, void *) {
    static ggml_log_level last = GGML_LOG_LEVEL_NONE;
    if (level != GGML_LOG_LEVEL_CONT) last = level;
    if (last == GGML_LOG_LEVEL_ERROR) __android_log_write(ANDROID_LOG_ERROR, TAG, text);
    if (last == GGML_LOG_LEVEL_WARN) __android_log_write(ANDROID_LOG_WARN, TAG, text);
}

void throw_java(JNIEnv * env, const char * message) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

std::string to_string(JNIEnv * env, jbyteArray array) {
    std::string result(env->GetArrayLength(array), '\0');
    env->GetByteArrayRegion(array, 0, static_cast<jsize>(result.size()), reinterpret_cast<jbyte *>(&result[0]));
    return result;
}

// The answer up to the end token or the first control token; false when it was cancelled.
bool complete(Session & session, const std::string & prompt, int max_tokens, std::string & answer) {
    const llama_vocab * vocab = llama_model_get_vocab(session.model);
    std::vector<llama_token> tokens(prompt.size() + 8);
    const int count = llama_tokenize(vocab, prompt.data(), static_cast<int32_t>(prompt.size()), tokens.data(),
                                     static_cast<int32_t>(tokens.size()), true, true);
    if (count <= 0) throw std::runtime_error("cannot tokenize the prompt");
    if (count >= session.context_tokens) throw std::runtime_error("the prompt is too long");
    max_tokens = std::min(max_tokens, session.context_tokens - count);

    llama_memory_clear(llama_get_memory(session.context), true);
    const auto decode = [&](llama_token * begin, int size) {
        if (session.cancelled) return false;
        const int status = llama_decode(session.context, llama_batch_get_one(begin, size));
        if (session.cancelled) return false;
        if (status != 0) throw std::runtime_error("llama_decode failed: " + std::to_string(status));
        return true;
    };
    for (int start = 0; start < count; start += BATCH_TOKENS) {
        if (!decode(tokens.data() + start, std::min(BATCH_TOKENS, count - start))) return false;
    }

    const int vocab_size = llama_vocab_n_tokens(vocab);
    char piece[256];
    for (int i = 0; i < max_tokens; i++) {
        const float * logits = llama_get_logits_ith(session.context, -1);
        if (!logits) throw std::runtime_error("no logits");
        llama_token next = static_cast<llama_token>(std::max_element(logits, logits + vocab_size) - logits);
        if (llama_vocab_is_eog(vocab, next) || llama_vocab_is_control(vocab, next)) break;
        const int length = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, false);
        if (length > 0) answer.append(piece, length);
        if (i + 1 < max_tokens && !decode(&next, 1)) return false;
    }
    return true;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_LlamaModel_nativeOpen(
        JNIEnv * env, jclass, jbyteArray path, jbyteArray library_dir, jint context_tokens, jint threads) {
    try {
        static std::once_flag once;
        std::call_once(once, [&] {
            llama_log_set(log_message, nullptr);
            // Picks the library for the instructions of this processor.
            ggml_backend_load_all_from_path(to_string(env, library_dir).c_str());
            llama_backend_init();
        });
        auto session = std::make_unique<Session>();
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        session->model = llama_model_load_from_file(to_string(env, path).c_str(), model_params);
        if (!session->model) throw std::runtime_error("cannot load the model");

        llama_context_params params = llama_context_default_params();
        params.n_ctx = context_tokens;
        params.n_batch = BATCH_TOKENS;
        params.n_ubatch = BATCH_TOKENS;
        params.n_seq_max = 1;
        params.n_threads = threads;
        params.n_threads_batch = threads;
        params.abort_callback = [](void * data) { return static_cast<Session *>(data)->cancelled.load(); };
        params.abort_callback_data = session.get();
        session->context = llama_init_from_model(session->model, params);
        if (!session->context) throw std::runtime_error("cannot create the context");
        session->context_tokens = static_cast<int>(llama_n_ctx(session->context));
        return reinterpret_cast<jlong>(session.release());
    } catch (const std::exception & e) {
        throw_java(env, e.what());
        return 0;
    }
}

// Null when it was cancelled. UTF-8 bytes, since the modified UTF-8 of JNI cannot hold every character.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_LlamaModel_nativeComplete(
        JNIEnv * env, jclass, jlong handle, jbyteArray prompt, jint max_tokens) {
    try {
        std::string answer;
        if (!complete(*reinterpret_cast<Session *>(handle), to_string(env, prompt), max_tokens, answer)) return nullptr;
        jbyteArray result = env->NewByteArray(static_cast<jsize>(answer.size()));
        if (result) {
            env->SetByteArrayRegion(result, 0, static_cast<jsize>(answer.size()),
                                    reinterpret_cast<const jbyte *>(answer.data()));
        }
        return result;
    } catch (const std::exception & e) {
        throw_java(env, e.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_LlamaModel_nativeSetCancelled(
        JNIEnv *, jclass, jlong handle, jboolean cancelled) {
    reinterpret_cast<Session *>(handle)->cancelled = cancelled;
}

extern "C" JNIEXPORT void JNICALL
Java_org_skepsun_kototoro_reader_translate_domain_LlamaModel_nativeClose(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}
