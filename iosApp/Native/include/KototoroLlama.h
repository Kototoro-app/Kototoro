#pragma once

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// The error code of a completion that was stopped by setCancelled:.
extern const NSInteger KTRLlamaCancelledError;

/// A GGUF model that llama.cpp runs on the CPU, the same as Android's LlamaModel. Only one text can be completed at a
/// time; setCancelled: may be called from any thread.
@interface KTRLlamaModel : NSObject
- (nullable instancetype)initWithPath:(NSString *)path
                        contextTokens:(int)contextTokens
                              threads:(int)threads
                                error:(NSError **)error;
- (instancetype)init NS_UNAVAILABLE;
/// The UTF-8 bytes of the most likely continuation of [prompt], up to the end token or the first control token. Fails
/// with KTRLlamaCancelledError when it was stopped.
- (nullable NSData *)completePrompt:(NSString *)prompt
                            maxTokens:(int)maxTokens
                                error:(NSError **)error NS_SWIFT_NAME(complete(_:maxTokens:));
- (void)setCancelled:(BOOL)cancelled;
@end

NS_ASSUME_NONNULL_END
