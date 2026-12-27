#pragma once

#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

/// Lets LiteRT map its weights where iOS refuses a writable mapping.
///
/// LiteRT maps gigabytes of weights as private and writable, though it never writes to them. iOS reserves memory for
/// the whole length of such a mapping and fails with ENOMEM, unless the app is signed with entitlements that free
/// accounts and many signing tools do not give it. A read-only mapping of the same file needs no reservation, so it is
/// tried after that failure. Returns whether LiteRT's calls are covered; further calls do nothing.
/// See https://github.com/google-ai-edge/LiteRT-LM/pull/2076.
bool ktr_allow_read_only_weights(void);

#ifdef __cplusplus
}
#endif
