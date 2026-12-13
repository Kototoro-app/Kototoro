#ifndef KOTOTORO_LAN_PAKE_H
#define KOTOTORO_LAN_PAKE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct koto_lan_pake koto_lan_pake;

/* Callbacks perform bounded blocking I/O on one fresh LAN socket. Return bytes
 * transferred, 0 at EOF, negative on timeout or failure. The owner closes the
 * socket to cancel; call this API serially and destroy only after I/O returns. */
typedef int (*koto_lan_send)(void *context, const uint8_t *buffer, size_t length);
typedef int (*koto_lan_receive)(void *context, uint8_t *buffer, size_t length);

enum koto_lan_method { KOTO_LAN_CODE = 1, KOTO_LAN_QR = 2 };
enum koto_lan_message { KOTO_LAN_IDENTITY = 1, KOTO_LAN_DECISION = 2 };

#define KOTO_LAN_MAX_IDENTITY 1024

/* Only the PAKE backend consumes the secret. No credential is transmitted in clear.
 * The 32-character discovery ID and method are domain-separated into the input. */
koto_lan_pake *koto_lan_pake_create(
    int initiator, enum koto_lan_method method, const char *discovery_id,
    const uint8_t *secret, size_t secret_length,
    koto_lan_send send, koto_lan_receive receive, void *io_context);

/* Status 0 = success, -1 = failure. Errors do not expose a password, key or transcript. */
int koto_lan_pake_handshake(koto_lan_pake *session);
int koto_lan_pake_write(koto_lan_pake *session, enum koto_lan_message message,
                        const uint8_t *data, size_t length);
/* Returns received length or -1. This channel never carries progress or arbitrary app traffic. */
int koto_lan_pake_read(koto_lan_pake *session, enum koto_lan_message message,
                       uint8_t *data, size_t capacity);
void koto_lan_pake_destroy(koto_lan_pake *session);

#ifdef __cplusplus
}
#endif
#endif
