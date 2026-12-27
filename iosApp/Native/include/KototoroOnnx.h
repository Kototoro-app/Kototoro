#pragma once

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

typedef NS_ENUM(NSInteger, KTRTensorType) {
    KTRTensorTypeFloat,
    KTRTensorTypeInt64,
};

/// An array of numbers that goes into or comes out of a model.
@interface KTRTensor : NSObject
@property(nonatomic, readonly) KTRTensorType type;
@property(nonatomic, readonly) NSArray<NSNumber *> *shape;
@property(nonatomic, readonly) NSData *data;
- (instancetype)initWithType:(KTRTensorType)type shape:(NSArray<NSNumber *> *)shape data:(NSData *)data;
- (instancetype)init NS_UNAVAILABLE;
@end

/// An output of a model that stays in the runtime's memory, so that it can go into the next run without being copied,
/// as the cache of a decoder does from one step to the next.
@interface KTROnnxValue : NSObject
- (instancetype)init NS_UNAVAILABLE;
/// A copy of the numbers.
- (nullable KTRTensor *)tensorWithError:(NSError **)error NS_SWIFT_NAME(tensor());
@end

/// A model that ONNX Runtime runs on the CPU. It must not be used from several threads at once.
@interface KTROnnxModel : NSObject
- (nullable instancetype)initWithPath:(NSString *)path threads:(int)threads error:(NSError **)error;
- (instancetype)init NS_UNAVAILABLE;
- (nullable NSDictionary<NSString *, KTRTensor *> *)runWithInputs:(NSDictionary<NSString *, KTRTensor *> *)inputs
                                                          outputs:(NSArray<NSString *> *)outputs
                                                            error:(NSError **)error NS_SWIFT_NAME(run(_:outputs:));
/// Like run(_:outputs:), but the outputs stay with the runtime. Each input is a KTRTensor, or a KTROnnxValue of an
/// earlier run of this or another model.
- (nullable NSDictionary<NSString *, KTROnnxValue *> *)runKeepingInputs:(NSDictionary<NSString *, id> *)inputs
                                                               outputs:(NSArray<NSString *> *)outputs
                                                                 error:(NSError **)error
    NS_SWIFT_NAME(runKeeping(_:outputs:));
@end

NS_ASSUME_NONNULL_END
