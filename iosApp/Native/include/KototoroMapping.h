#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/// Maps the model file at [path] once, as a whole, and lets LiteRT use that mapping wherever it would map a part of the
/// file itself. Call it early: iOS answers ENOMEM to a mapping when no free range of addresses is long enough, however
/// much memory is free, and the range that the weights need is soon broken up by what else the app maps.
///
/// Without the entitlement for extended virtual addressing or for an increased memory limit, which free accounts and many
/// signing tools do not give, an app has a few gigabytes of addresses for everything. A mapping takes no memory until it is read, and those pages belong
/// to the file, so holding it is cheap. LiteRT maps more than a gigabyte in one piece and may map the same part twice.
///
/// When the whole file does not fit, parts that LiteRT maps are still shared between its uses. Returns whether the
/// whole file is mapped. Does nothing when it already is.
/// See https://github.com/google-ai-edge/LiteRT-LM/issues/2545.
bool ktr_map_model(const char *path);

/// Gives the addresses back, unless LiteRT still uses some of them. Needed before the file is replaced or deleted.
void ktr_unmap_model(void);

/// What the app's addresses look like, to tell a lack of them from a lack of memory.
typedef struct {
    /// Whether LiteRT's calls reach this code.
    bool covered;
    /// Whether the whole model file is mapped.
    bool whole;
    /// The end of the addresses the app may use: 64 GB with one of the entitlements, otherwise far less.
    uint64_t limit;
    /// The longest free range now.
    uint64_t largest_free;
    /// The longest mapping that LiteRT was refused for want of addresses since the last [ktr_reset_mapping_failure], 0 if
    /// none was, and the longest free range at that moment.
    uint64_t failed_length;
    uint64_t failed_largest_free;
} KTRMappingState;

KTRMappingState ktr_mapping_state(void);
void ktr_reset_mapping_failure(void);

#ifdef __cplusplus
}
#endif
