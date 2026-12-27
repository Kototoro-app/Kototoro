// Greedy text completion with llama.cpp, the same as Android's app/src/main/cpp/llama/llama_jni.cpp.
#import "KototoroLlama.h"

#include <algorithm>
#include <atomic>
#include <exception>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

#include <llama/llama.h>

// One sequence at a time is all that is needed, which the plain batch functions still cover.
#pragma clang diagnostic ignored "-Wdeprecated-declarations"

const NSInteger KTRLlamaCancelledError = 2;

namespace {

constexpr int BATCH_TOKENS = 512;
NSString *const ERROR_DOMAIN = @"org.skepsun.kototoro.llama";

void setError(NSError **error, NSInteger code, NSString *message) {
    if (error == nullptr) return;
    *error = [NSError errorWithDomain:ERROR_DOMAIN code:code userInfo:@{NSLocalizedDescriptionKey: message}];
}

void logMessage(ggml_log_level level, const char *text, void *) {
    static ggml_log_level last = GGML_LOG_LEVEL_NONE;
    if (level != GGML_LOG_LEVEL_CONT) last = level;
    if (last == GGML_LOG_LEVEL_ERROR || last == GGML_LOG_LEVEL_WARN) NSLog(@"llama.cpp: %s", text);
}

}  // namespace

@implementation KTRLlamaModel {
    llama_model *_model;
    llama_context *_context;
    int _contextTokens;
    std::atomic<bool> _cancelled;
}

- (nullable instancetype)initWithPath:(NSString *)path
                        contextTokens:(int)contextTokens
                              threads:(int)threads
                                error:(NSError **)error {
    if ((self = [super init])) {
        static std::once_flag once;
        std::call_once(once, [] {
            llama_log_set(logMessage, nullptr);
            llama_backend_init();
        });
        _cancelled = false;
        llama_model_params modelParams = llama_model_default_params();
        // The CPU only, as on Android: no device to offload to, even where Metal is built in.
        static ggml_backend_dev_t noDevices[] = {nullptr};
        modelParams.devices = noDevices;
        modelParams.n_gpu_layers = 0;
        _model = llama_model_load_from_file(path.fileSystemRepresentation, modelParams);
        if (_model == nullptr) {
            setError(error, 1, @"cannot load the model");
            return nil;
        }
        llama_context_params params = llama_context_default_params();
        params.n_ctx = contextTokens;
        params.n_batch = BATCH_TOKENS;
        params.n_ubatch = BATCH_TOKENS;
        params.n_seq_max = 1;
        // Only the last token's logits are read, so the reserve needs one output row instead of the whole batch.
        params.n_outputs_max = 1;
        params.n_threads = threads;
        params.n_threads_batch = threads;
        params.offload_kqv = false;
        params.op_offload = false;
        params.abort_callback = [](void *data) {
            return ((__bridge KTRLlamaModel *)data)->_cancelled.load();
        };
        params.abort_callback_data = (__bridge void *)self;
        _context = llama_init_from_model(_model, params);
        if (_context == nullptr) {
            setError(error, 1, @"cannot create the context");
            return nil;
        }
        _contextTokens = static_cast<int>(llama_n_ctx(_context));
    }
    return self;
}

- (void)dealloc {
    if (_context) llama_free(_context);
    if (_model) llama_model_free(_model);
}

- (void)setCancelled:(BOOL)cancelled {
    _cancelled = cancelled;
}

- (nullable NSData *)completePrompt:(NSString *)prompt maxTokens:(int)maxTokens error:(NSError **)error {
    try {
        std::string answer;
        if (![self complete:std::string(prompt.UTF8String ?: "") maxTokens:maxTokens into:answer]) {
            setError(error, KTRLlamaCancelledError, @"cancelled");
            return nil;
        }
        // Bytes: the answer may end in the middle of a character, which a string could not hold.
        return [NSData dataWithBytes:answer.data() length:answer.size()];
    } catch (const std::exception &exception) {
        setError(error, 1, @(exception.what()) ?: @"llama.cpp");
        return nil;
    }
}

// The answer up to the end token or the first control token; NO when it was cancelled.
- (BOOL)complete:(const std::string &)prompt maxTokens:(int)maxTokens into:(std::string &)answer {
    const llama_vocab *vocab = llama_model_get_vocab(_model);
    std::vector<llama_token> tokens(prompt.size() + 8);
    const int count = llama_tokenize(vocab, prompt.data(), static_cast<int32_t>(prompt.size()), tokens.data(),
                                     static_cast<int32_t>(tokens.size()), true, true);
    if (count <= 0) throw std::runtime_error("cannot tokenize the prompt");
    if (count >= _contextTokens) throw std::runtime_error("the prompt is too long");
    maxTokens = std::min(maxTokens, _contextTokens - count);

    llama_memory_clear(llama_get_memory(_context), true);
    const auto decode = [&](llama_token *begin, int size) {
        if (_cancelled) return false;
        const int status = llama_decode(_context, llama_batch_get_one(begin, size));
        if (_cancelled) return false;
        if (status != 0) throw std::runtime_error("llama_decode failed: " + std::to_string(status));
        return true;
    };
    for (int start = 0; start < count; start += BATCH_TOKENS) {
        if (!decode(tokens.data() + start, std::min(BATCH_TOKENS, count - start))) return NO;
    }

    const int vocabSize = llama_vocab_n_tokens(vocab);
    char piece[256];
    for (int i = 0; i < maxTokens; i++) {
        const float *logits = llama_get_logits_ith(_context, -1);
        if (!logits) throw std::runtime_error("no logits");
        llama_token next = static_cast<llama_token>(std::max_element(logits, logits + vocabSize) - logits);
        if (llama_vocab_is_eog(vocab, next) || llama_vocab_is_control(vocab, next)) break;
        const int length = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, false);
        if (length > 0) answer.append(piece, length);
        if (i + 1 < maxTokens && !decode(&next, 1)) return NO;
    }
    return YES;
}

@end
