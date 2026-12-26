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

/// A model that ONNX Runtime runs on the CPU. It must not be used from several threads at once.
@interface KTROnnxModel : NSObject
- (nullable instancetype)initWithPath:(NSString *)path threads:(int)threads error:(NSError **)error;
- (instancetype)init NS_UNAVAILABLE;
- (nullable NSDictionary<NSString *, KTRTensor *> *)runWithInputs:(NSDictionary<NSString *, KTRTensor *> *)inputs
                                                          outputs:(NSArray<NSString *> *)outputs
                                                            error:(NSError **)error NS_SWIFT_NAME(run(_:outputs:));
@end

NS_ASSUME_NONNULL_END
