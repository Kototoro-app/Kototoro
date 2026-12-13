/* Isolated Linux loopback pairing fixture. No application links this program. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include "mbedtls/ctr_drbg.h"
#include "mbedtls/entropy.h"
#include "mbedtls/net_sockets.h"
#include "mbedtls/platform_util.h"
#include "mbedtls/ssl.h"

#define LIMIT 1024
static const int suites[] = { MBEDTLS_TLS_ECJPAKE_WITH_AES_128_CCM_8, 0 };

static int exact(mbedtls_ssl_context *ssl, unsigned char *dst, size_t n, int writing) {
    while (n > 0) {
        int got = writing ? mbedtls_ssl_write(ssl, dst, n) : mbedtls_ssl_read(ssl, dst, n);
        if (got <= 0) return -1;
        dst += got;
        n -= (size_t)got;
    }
    return 0;
}

static int valid(unsigned int type, unsigned int n) {
    return (type == 1 && n >= 1 && n <= LIMIT) || (type == 2 && n == 1);
}

/* Stdio is private fixture control; only the bounded frames cross the protected loopback socket. */
static int pump(mbedtls_ssl_context *ssl) {
    unsigned char head[3], data[LIMIT];
    int command;
    while ((command = getchar()) != EOF) {
        int expected = getchar();
        if (expected != 1 && expected != 2) return -1;
        if (command == 'S') {
            head[0] = (unsigned char)expected;
            if (fread(head + 1, 1, 2, stdin) != 2) return -1;
            unsigned int n = ((unsigned int)head[1] << 8) | head[2];
            if (!valid(head[0], n) || fread(data, 1, n, stdin) != n) return -1;
            if ((head[0] == 2 && data[0] > 1) || exact(ssl, head, 3, 1) || exact(ssl, data, n, 1)) return -1;
            if (putchar('Y') == EOF || fflush(stdout)) return -1;
        } else if (command == 'R') {
            if (exact(ssl, head, 3, 0)) return -1;
            unsigned int n = ((unsigned int)head[1] << 8) | head[2];
            if (head[0] != expected || !valid(head[0], n) || exact(ssl, data, n, 0)) return -1;
            if (head[0] == 2 && data[0] > 1) return -1;
            if (fwrite(head + 1, 1, 2, stdout) != 2 || fwrite(data, 1, n, stdout) != n || fflush(stdout)) return -1;
        } else return -1;
    }
    return 0;
}

int main(int argc, char **argv) {
    int server = argc == 2 && strcmp(argv[1], "responder") == 0;
    if (!server && !(argc == 3 && strcmp(argv[1], "initiator") == 0)) return 2;
    unsigned char password[127] = {0};
    int result = 1;
    mbedtls_ssl_context ssl;
    mbedtls_ssl_config conf;
    mbedtls_net_context peer, listener;
    mbedtls_entropy_context entropy;
    mbedtls_ctr_drbg_context rng;
    mbedtls_ssl_init(&ssl);
    mbedtls_ssl_config_init(&conf);
    mbedtls_net_init(&peer);
    mbedtls_net_init(&listener);
    mbedtls_entropy_init(&entropy);
    mbedtls_ctr_drbg_init(&rng);
    if (server) {
        struct sockaddr_in bound;
        socklen_t len = sizeof(bound);
        if (mbedtls_net_bind(&listener, "127.0.0.1", "0", MBEDTLS_NET_PROTO_TCP) ||
            getsockname(listener.fd, (struct sockaddr *)&bound, &len)) goto done;
        if (printf("PORT %u\n", (unsigned)ntohs(bound.sin_port)) < 0 || fflush(stdout)) goto done;
    }
    int n = getchar();
    if (n <= 0 || n > (int)sizeof(password) || fread(password, 1, (size_t)n, stdin) != (size_t)n) goto done;
    if (mbedtls_ctr_drbg_seed(&rng, mbedtls_entropy_func, &entropy, NULL, 0) ||
        mbedtls_ssl_config_defaults(&conf, server ? MBEDTLS_SSL_IS_SERVER : MBEDTLS_SSL_IS_CLIENT,
                                   MBEDTLS_SSL_TRANSPORT_STREAM, MBEDTLS_SSL_PRESET_DEFAULT)) goto done;
    mbedtls_ssl_conf_rng(&conf, mbedtls_ctr_drbg_random, &rng);
    mbedtls_ssl_conf_read_timeout(&conf, 8000);
    mbedtls_ssl_conf_ciphersuites(&conf, suites);
    mbedtls_ssl_conf_min_tls_version(&conf, MBEDTLS_SSL_VERSION_TLS1_2);
    mbedtls_ssl_conf_max_tls_version(&conf, MBEDTLS_SSL_VERSION_TLS1_2);
    if (mbedtls_ssl_setup(&ssl, &conf) ||
        mbedtls_ssl_set_hs_ecjpake_password(&ssl, password, (size_t)n)) goto done;
    mbedtls_platform_zeroize(password, sizeof(password));
    if (server && mbedtls_net_poll(&listener, MBEDTLS_NET_POLL_READ, 8000) != MBEDTLS_NET_POLL_READ) goto done;
    if (server ? mbedtls_net_accept(&listener, &peer, NULL, 0, NULL)
               : mbedtls_net_connect(&peer, "127.0.0.1", argv[2], MBEDTLS_NET_PROTO_TCP)) goto done;
    mbedtls_ssl_set_bio(&ssl, &peer, mbedtls_net_send, NULL, mbedtls_net_recv_timeout);
    if (mbedtls_ssl_handshake(&ssl)) goto done;
    if (puts("AUTH") == EOF || fflush(stdout)) goto done;
    result = pump(&ssl) ? 1 : 0;
done:
    mbedtls_platform_zeroize(password, sizeof(password));
    mbedtls_ssl_free(&ssl);
    mbedtls_ssl_config_free(&conf);
    mbedtls_net_free(&peer);
    mbedtls_net_free(&listener);
    mbedtls_ctr_drbg_free(&rng);
    mbedtls_entropy_free(&entropy);
    return result;
}
