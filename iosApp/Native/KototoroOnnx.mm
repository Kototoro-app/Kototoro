#import "KototoroOnnx.h"

#include <memory>
#include <stdexcept>
#include <vector>

#include <onnxruntime/onnxruntime_cxx_api.h>

namespace {

void setError(NSError **error, const char *message) {
    if (error == nullptr) return;
    *error = [NSError errorWithDomain:@"org.skepsun.kototoro.onnx" code:1
                             userInfo:@{NSLocalizedDescriptionKey: @(message) ?: @"ONNX Runtime"}];
}

Ort::Env &environment() {
    static Ort::Env environment(ORT_LOGGING_LEVEL_WARNING, "kototoro");
    return environment;
}

ONNXTensorElementDataType elementType(KTRTensorType type) {
    return type == KTRTensorTypeFloat ? ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT : ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64;
}

}  // namespace

@implementation KTRTensor

- (instancetype)initWithType:(KTRTensorType)type shape:(NSArray<NSNumber *> *)shape data:(NSData *)data {
    if ((self = [super init])) {
        _type = type;
        _shape = [shape copy];
        _data = [data copy];
    }
    return self;
}

@end

@implementation KTROnnxModel {
    std::unique_ptr<Ort::Session> _session;
}

- (nullable instancetype)initWithPath:(NSString *)path threads:(int)threads error:(NSError **)error {
    if ((self = [super init])) {
        try {
            Ort::SessionOptions options;
            options.SetGraphOptimizationLevel(ORT_ENABLE_ALL);
            options.SetIntraOpNumThreads(threads);
            // The sizes of the images differ, so memory kept for the next run would only grow.
            options.DisableMemPattern();
            options.DisableCpuMemArena();
            _session = std::make_unique<Ort::Session>(environment(), path.fileSystemRepresentation, options);
        } catch (const std::exception &exception) {
            setError(error, exception.what());
            return nil;
        }
    }
    return self;
}

- (nullable NSDictionary<NSString *, KTRTensor *> *)runWithInputs:(NSDictionary<NSString *, KTRTensor *> *)inputs
                                                          outputs:(NSArray<NSString *> *)outputs
                                                            error:(NSError **)error {
    try {
        const auto memory = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
        std::vector<const char *> inputNames;
        std::vector<Ort::Value> inputValues;
        for (NSString *name in inputs) {
            KTRTensor *tensor = inputs[name];
            std::vector<int64_t> shape;
            for (NSNumber *size in tensor.shape) shape.push_back(size.longLongValue);
            inputNames.push_back(name.UTF8String);
            // Checks that the data is as long as the shape says. The runtime only reads it.
            inputValues.push_back(Ort::Value::CreateTensor(memory, const_cast<void *>(tensor.data.bytes),
                                                           tensor.data.length, shape.data(), shape.size(),
                                                           elementType(tensor.type)));
        }
        std::vector<const char *> outputNames;
        for (NSString *name in outputs) outputNames.push_back(name.UTF8String);

        const auto values = _session->Run(Ort::RunOptions{nullptr}, inputNames.data(), inputValues.data(),
                                          inputValues.size(), outputNames.data(), outputNames.size());
        NSMutableDictionary<NSString *, KTRTensor *> *result = [NSMutableDictionary dictionary];
        for (size_t index = 0; index < values.size(); index++) {
            const auto info = values[index].GetTensorTypeAndShapeInfo();
            const auto element = info.GetElementType();
            const bool isFloat = element == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT;
            if (!isFloat && element != ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64) {
                throw std::runtime_error("Unexpected type of model output");
            }
            NSMutableArray<NSNumber *> *shape = [NSMutableArray array];
            for (const int64_t size : info.GetShape()) [shape addObject:@(size)];
            const size_t length = info.GetElementCount() * (isFloat ? sizeof(float) : sizeof(int64_t));
            // An output without elements has no memory to read.
            NSData *data = length == 0 ? [NSData data] : [NSData dataWithBytes:values[index].GetTensorRawData()
                                                                        length:length];
            result[outputs[index]] = [[KTRTensor alloc] initWithType:isFloat ? KTRTensorTypeFloat : KTRTensorTypeInt64
                                                               shape:shape data:data];
        }
        return result;
    } catch (const std::exception &exception) {
        setError(error, exception.what());
        return nil;
    }
}

@end
