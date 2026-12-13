/* Isolated Linux loopback pairing fixture. No application links this program. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include "kototoro_lan_pake.h"
#include "mbedtls/net_sockets.h"
#include "mbedtls/platform_util.h"

#define LIMIT 1024
static int valid(unsigned int type, unsigned int n) {
    return (type == 1 && n >= 1 && n <= LIMIT) || (type == 2 && n == 1);
}

/* Stdio is private fixture control; only the bounded frames cross the protected loopback socket. */
static int pump(koto_lan_pake *pair) {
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
            if (koto_lan_pake_write(pair, (enum koto_lan_message)head[0], data, n)) return -1;
            if (putchar('Y') == EOF || fflush(stdout)) return -1;
        } else if (command == 'R') {
            int n = koto_lan_pake_read(pair, (enum koto_lan_message)expected, data, sizeof(data));
            if (n < 0) return -1;
            head[1] = (unsigned char)(n >> 8);
            head[2] = (unsigned char)n;
            if (fwrite(head + 1, 1, 2, stdout) != 2 || fwrite(data, 1, (size_t)n, stdout) != (size_t)n || fflush(stdout)) return -1;
        } else return -1;
    }
    return 0;
}

static int fixture_send(void *context, const uint8_t *buf, size_t length) {
    return mbedtls_net_send(context, buf, length);
}
static int fixture_receive(void *context, uint8_t *buf, size_t length) {
    return mbedtls_net_recv_timeout(context, buf, length, 8000);
}

static unsigned int hex_digit(char c) {
    return c >= '0' && c <= '9' ? (unsigned int)(c - '0') : (unsigned int)(c - 'a' + 10);
}

static int exchange_selector(mbedtls_net_context *peer, int responder, const char *id, enum koto_lan_method method) {
    uint8_t expected[21] = { 'K', 'L', 'P', 1, (uint8_t)method };
    for (size_t at = 0; at < 16; at++) {
        expected[at + 5] = (uint8_t)((hex_digit(id[at * 2]) << 4) | hex_digit(id[at * 2 + 1]));
    }
    uint8_t received[21];
    for (size_t i = 0; i < sizeof(expected); ) {
        int result = responder ? fixture_receive(peer, received + i, sizeof(expected) - i)
                               : fixture_send(peer, expected + i, sizeof(expected) - i);
        if (result <= 0) return -1;
        i += (size_t)result;
    }
    return responder && memcmp(expected, received, sizeof(expected)) != 0 ? -1 : 0;
}

int main(int argc, char **argv) {
    if (argc != 2 && argc != 3) return 2;
    const char *role = argv[1];
    int prefaced = strncmp(role, "prefaced-", 9) == 0;
    if (prefaced) role += 9;
    int server = argc == 2 && strcmp(role, "responder") == 0;
    if (!server && !(argc == 3 && strcmp(role, "initiator") == 0)) return 2;
    unsigned char password[128] = {0};
    int result = 1;
    mbedtls_net_context peer, listener;
    koto_lan_pake *pair = NULL;
    mbedtls_net_init(&peer);
    mbedtls_net_init(&listener);
    if (server) {
        struct sockaddr_in bound;
        socklen_t len = sizeof(bound);
        if (mbedtls_net_bind(&listener, "127.0.0.1", "0", MBEDTLS_NET_PROTO_TCP) ||
            getsockname(listener.fd, (struct sockaddr *)&bound, &len)) goto done;
        if (printf("PORT %u\n", (unsigned)ntohs(bound.sin_port)) < 0 || fflush(stdout)) goto done;
    }
    int n = getchar();
    const char prefix[] = "kototoro-lan/pair/v1:";
    const size_t prefix_len = sizeof(prefix) - 1;
    if (n <= 0 || n >= (int)sizeof(password) || fread(password, 1, (size_t)n, stdin) != (size_t)n ||
        (size_t)n <= prefix_len + 32 || memcmp(password, prefix, prefix_len)) goto done;
    char id[33] = {0};
    memcpy(id, password + prefix_len, 32);
    const uint8_t *label = password + prefix_len + 32;
    enum koto_lan_method method;
    size_t label_len;
    if (!strncmp((const char *)label, ":CODE:", 6)) { method = KOTO_LAN_CODE; label_len = 6; }
    else if (!strncmp((const char *)label, ":QR:", 4)) { method = KOTO_LAN_QR; label_len = 4; }
    else goto done;
    if ((size_t)n <= prefix_len + 32 + label_len) goto done;
    const uint8_t *secret = label + label_len;
    size_t length = (size_t)n - prefix_len - 32 - label_len;
    pair = koto_lan_pake_create(!server, method, id, secret, length, fixture_send, fixture_receive, &peer);
    mbedtls_platform_zeroize(password, sizeof(password));
    if (!pair) goto done;
    if (server && mbedtls_net_poll(&listener, MBEDTLS_NET_POLL_READ, 8000) != MBEDTLS_NET_POLL_READ) goto done;
    if (server ? mbedtls_net_accept(&listener, &peer, NULL, 0, NULL)
               : mbedtls_net_connect(&peer, "127.0.0.1", argv[2], MBEDTLS_NET_PROTO_TCP)) goto done;
    if (prefaced && exchange_selector(&peer, server, id, method)) goto done;
    if (koto_lan_pake_handshake(pair)) goto done;
    if (puts("AUTH") == EOF || fflush(stdout)) goto done;
    result = pump(pair) ? 1 : 0;
done:
    mbedtls_platform_zeroize(password, sizeof(password));
    koto_lan_pake_destroy(pair);
    mbedtls_net_free(&peer);
    mbedtls_net_free(&listener);
    return result;
}
