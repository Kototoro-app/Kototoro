#include "kototoro_lan_pake.h"

#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include "mbedtls/net_sockets.h"
#include "mbedtls/platform_util.h"
#include "mbedtls/ssl.h"
#include "mbedtls/version.h"
#include "psa/crypto.h"

#if MBEDTLS_VERSION_NUMBER != 0x04010200
#error Review the PAKE behavior before changing the verified Mbed TLS version
#endif

#if !defined(MBEDTLS_THREADING_C) || !defined(MBEDTLS_THREADING_PTHREAD)
#error Pairing requires synchronized PSA operations
#endif

static pthread_once_t psa_once = PTHREAD_ONCE_INIT;
static int psa_ready;

static void initialize_psa(void) {
    psa_ready = psa_crypto_init() == PSA_SUCCESS;
}

static const int suites[] = { MBEDTLS_TLS_ECJPAKE_WITH_AES_128_CCM_8, 0 };

struct koto_lan_pake {
    mbedtls_ssl_context tls;
    mbedtls_ssl_config config;
    koto_lan_send send;
    koto_lan_receive receive;
    void *io_context;
    int state; /* 0 new, 1 authenticated, -1 closed or failed */
    unsigned int sent;
    unsigned int received;
};

static int ascii_hex(uint8_t c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
}

static int send_bytes(void *context, const unsigned char *buf, size_t n) {
    koto_lan_pake *p = context;
    int result = p->send(p->io_context, buf, n);
    return result > 0 && (size_t)result <= n ? result : MBEDTLS_ERR_NET_SEND_FAILED;
}

static int receive_bytes(void *context, unsigned char *buf, size_t n) {
    koto_lan_pake *p = context;
    int result = p->receive(p->io_context, buf, n);
    return result >= 0 && (size_t)result <= n ? result : MBEDTLS_ERR_NET_RECV_FAILED;
}

koto_lan_pake *koto_lan_pake_create(
    int initiator, enum koto_lan_method method, const char *discovery_id,
    const uint8_t *secret, size_t secret_length,
    koto_lan_send send, koto_lan_receive receive, void *io_context) {
    if ((initiator != 0 && initiator != 1) || !discovery_id || !secret || !send || !receive) return NULL;
    if (method != KOTO_LAN_CODE && method != KOTO_LAN_QR) return NULL;
    if (strlen(discovery_id) != 32 || secret_length != (method == KOTO_LAN_CODE ? 6u : 32u)) return NULL;
    for (size_t i = 0; i < 32; ++i) if (!ascii_hex((uint8_t)discovery_id[i])) return NULL;
    for (size_t i = 0; i < secret_length; ++i) {
        if (method == KOTO_LAN_CODE ? (secret[i] < '0' || secret[i] > '9') : !ascii_hex(secret[i])) return NULL;
    }

    /* Initialize once before both client and server paths can use the global PSA backend. */
    if (pthread_once(&psa_once, initialize_psa) != 0 || !psa_ready) return NULL;

    static const uint8_t prefix[] = "kototoro-lan/pair/v1:";
    const char *method_label = method == KOTO_LAN_CODE ? ":CODE:" : ":QR:";
    uint8_t password[96];
    size_t n = sizeof(prefix) - 1;
    memcpy(password, prefix, n);
    memcpy(password + n, discovery_id, 32);
    n += 32;
    memcpy(password + n, method_label, strlen(method_label));
    n += strlen(method_label);
    memcpy(password + n, secret, secret_length);
    n += secret_length;

    koto_lan_pake *p = calloc(1, sizeof(*p));
    if (!p) {
        mbedtls_platform_zeroize(password, sizeof(password));
        return NULL;
    }
    p->send = send;
    p->receive = receive;
    p->io_context = io_context;
    mbedtls_ssl_init(&p->tls);
    mbedtls_ssl_config_init(&p->config);
    if (mbedtls_ssl_config_defaults(&p->config, initiator ? MBEDTLS_SSL_IS_CLIENT : MBEDTLS_SSL_IS_SERVER,
                                   MBEDTLS_SSL_TRANSPORT_STREAM, MBEDTLS_SSL_PRESET_DEFAULT)) goto failed;
    mbedtls_ssl_conf_ciphersuites(&p->config, suites);
    mbedtls_ssl_conf_min_tls_version(&p->config, MBEDTLS_SSL_VERSION_TLS1_2);
    mbedtls_ssl_conf_max_tls_version(&p->config, MBEDTLS_SSL_VERSION_TLS1_2);
#if defined(MBEDTLS_SSL_RENEGOTIATION)
    mbedtls_ssl_conf_renegotiation(&p->config, MBEDTLS_SSL_RENEGOTIATION_DISABLED);
#endif
#if defined(MBEDTLS_SSL_SESSION_TICKETS) && defined(MBEDTLS_SSL_CLI_C)
    if (initiator) mbedtls_ssl_conf_session_tickets(&p->config, MBEDTLS_SSL_SESSION_TICKETS_DISABLED);
#endif
    if (mbedtls_ssl_setup(&p->tls, &p->config) ||
        mbedtls_ssl_set_hs_ecjpake_password(&p->tls, password, n)) goto failed;
    mbedtls_platform_zeroize(password, sizeof(password));
    mbedtls_ssl_set_bio(&p->tls, p, send_bytes, receive_bytes, NULL);
    return p;

failed:
    mbedtls_platform_zeroize(password, sizeof(password));
    koto_lan_pake_destroy(p);
    return NULL;
}

int koto_lan_pake_handshake(koto_lan_pake *p) {
    if (!p || p->state != 0) return -1;
    p->state = -1;
    if (mbedtls_ssl_handshake(&p->tls) != 0 ||
        mbedtls_ssl_get_ciphersuite_id_from_ssl(&p->tls) != suites[0]) return -1;
    p->state = 1;
    return 0;
}

static int exact(koto_lan_pake *p, uint8_t *buf, size_t size, int write) {
    while (size > 0) {
        int n = write ? mbedtls_ssl_write(&p->tls, buf, size) : mbedtls_ssl_read(&p->tls, buf, size);
        if (n <= 0) {
            p->state = -1;
            return -1;
        }
        size -= (size_t)n;
        buf += n;
    }
    return 0;
}

static int valid_message(enum koto_lan_message message, unsigned int phase, size_t size) {
    return (phase == 0 && message == KOTO_LAN_IDENTITY && size >= 1 && size <= KOTO_LAN_MAX_IDENTITY) ||
           (phase == 1 && message == KOTO_LAN_DECISION && size == 1);
}

int koto_lan_pake_write(koto_lan_pake *p, enum koto_lan_message message, const uint8_t *data, size_t size) {
    if (!p || p->state != 1) return -1;
    if (!data || !valid_message(message, p->sent, size) || (message == KOTO_LAN_DECISION && data[0] > 1)) goto failed;
    uint8_t header[3] = { (uint8_t)message, (uint8_t)(size >> 8), (uint8_t)size };
    if (exact(p, header, sizeof(header), 1) || exact(p, (uint8_t *)data, size, 1)) goto failed;
    p->sent++;
    return 0;
failed:
    p->state = -1;
    return -1;
}

int koto_lan_pake_read(koto_lan_pake *p, enum koto_lan_message message, uint8_t *data, size_t capacity) {
    if (!p || p->state != 1) return -1;
    if (!data || !valid_message(message, p->received, 1)) goto failed;
    uint8_t header[3];
    if (exact(p, header, sizeof(header), 0)) goto failed;
    size_t length = (((size_t)header[1]) << 8) | header[2];
    if (header[0] != (uint8_t)message || length > capacity || !valid_message(message, p->received, length) ||
        exact(p, data, length, 0) || (message == KOTO_LAN_DECISION && data[0] > 1)) goto failed;
    p->received++;
    return (int)length;
failed:
    p->state = -1;
    return -1;
}

void koto_lan_pake_destroy(koto_lan_pake *p) {
    if (!p) return;
    mbedtls_ssl_free(&p->tls);
    mbedtls_ssl_config_free(&p->config);
    mbedtls_platform_zeroize(p, sizeof(*p));
    free(p);
}
