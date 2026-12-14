#ifndef KOTOTORO_PSA_CONFIG_H
#define KOTOTORO_PSA_CONFIG_H

/* Multiple pairing sockets can use PSA concurrently; keys remain volatile. */
#define MBEDTLS_THREADING_C
#define MBEDTLS_THREADING_PTHREAD
#undef MBEDTLS_PSA_CRYPTO_STORAGE_C
#undef MBEDTLS_PSA_ITS_FILE_C

#endif
