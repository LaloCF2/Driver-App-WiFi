/* Saludo de cuatro pasos de WPA2-Personal (IEEE 802.11, 12.7.6), lado cliente.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "wpa.h"
#include "crypto.h"
#include <string.h>

/* Posiciones dentro de la trama EAPOL-Key */
enum { K_DESC = 4, K_INFO = 5, K_REPLAY = 9, K_NONCE = 17, K_MIC = 81, K_DLEN = 97, K_DATA = 99 };
enum { I_PAIRWISE = 1 << 3, I_INSTALL = 1 << 6, I_ACK = 1 << 7, I_MIC = 1 << 8, I_SECURE = 1 << 9, I_ERROR = 1 << 10, I_REQ = 1 << 11, I_ENC = 1 << 12 };

static unsigned be16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static void put16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }

static int hexval(char c) { return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1; }

void wpa_psk(const char *pass, const uint8_t *ssid, size_t ssid_len, uint8_t pmk[32]) {
    if (strlen(pass) == 64) {           /* 64 digitos hexadecimales: ya es la llave */
        int ok = 1;
        for (int i = 0; i < 32 && ok; i++) {
            int a = hexval(pass[i * 2]), b = hexval(pass[i * 2 + 1]);
            if (a < 0 || b < 0) ok = 0; else pmk[i] = (uint8_t)(a << 4 | b);
        }
        if (ok) return;
    }
    pbkdf2_sha1(pass, ssid, ssid_len, 4096, pmk, 32);
}

void wpa_start(struct wpa *w, const uint8_t aa[6], const uint8_t spa[6], const uint8_t snonce[32]) {
    memcpy(w->aa, aa, 6); memcpy(w->spa, spa, 6); memcpy(w->snonce, snonce, 32);
    w->replay_set = w->have_ptk = w->installed = w->has_igtk = false; w->gtk_len = 0;
}

static void derive(struct wpa *w) {
    uint8_t d[76]; int aa_first = memcmp(w->aa, w->spa, 6) < 0, an_first = memcmp(w->anonce, w->snonce, 32) < 0;
    memcpy(d, aa_first ? w->aa : w->spa, 6); memcpy(d + 6, aa_first ? w->spa : w->aa, 6);
    memcpy(d + 12, an_first ? w->anonce : w->snonce, 32); memcpy(d + 44, an_first ? w->snonce : w->anonce, 32);
    if (w->akm > 2) kdf_sha256(w->pmk, 32, "Pairwise key expansion", d, sizeof d, w->ptk, 48); else prf_sha1(w->pmk, 32, "Pairwise key expansion", d, sizeof d, w->ptk, 48);
    memcpy(w->tk, w->ptk + 32, 16);
}

static void sign(const struct wpa *w, const uint8_t *d, size_t n, uint8_t mic[20]) { if (w->akm > 2) aes_cmac(w->ptk, d, n, mic); else hmac_sha1(w->ptk, 16, d, n, mic); }

static void build(struct wpa *w, const uint8_t *rx, unsigned info, const uint8_t *nonce, const uint8_t *data, size_t dlen, struct wpa_out *o) {
    uint8_t *b = o->buf; memset(b, 0, sizeof o->buf);
    size_t len = K_DATA + dlen; uint8_t mic[20];
    b[0] = 1;                       /* EAPOL v1, como wpa_supplicant */
    b[1] = 3; put16(b + 2, (unsigned)(len - 4));
    b[K_DESC] = 2; put16(b + K_INFO, info);
    memcpy(b + K_REPLAY, rx + K_REPLAY, 8);
    if (nonce) memcpy(b + K_NONCE, nonce, 32);
    put16(b + K_DLEN, (unsigned)dlen);
    if (dlen) memcpy(b + K_DATA, data, dlen);
    sign(w, b, len, mic); memcpy(b + K_MIC, mic, 16);
    o->len = len;
}

static int mic_ok(struct wpa *w, const uint8_t *e, size_t len) {
    uint8_t t[1024], mic[20]; if (len > sizeof t) return 0;
    memcpy(t, e, len); memset(t + K_MIC, 0, 16); sign(w, t, len, mic);
    return ct_equal(mic, e + K_MIC, 16);
}

/* Busca las llaves de grupo dentro de los datos ya descifrados */
static int find_gtk(struct wpa *w, const uint8_t *d, size_t n) {
    int found = -1;
    while (n >= 2) {
        size_t l = d[1];
        if (d[0] == 0xdd && l == 0) break;      /* relleno */
        if (l + 2 > n) return found;
        if (d[0] == 0xdd && l >= 6 && d[2] == 0x00 && d[3] == 0x0f && d[4] == 0xac && d[5] == 1) {
            size_t k = l - 6; if (k != 16 && k != 32) return -1;
            w->gtk_idx = d[6] & 3; w->gtk_len = k; memcpy(w->gtk, d + 8, k); found = 0;
        }
        if (d[0] == 0xdd && l == 28 && d[2] == 0x00 && d[3] == 0x0f && d[4] == 0xac && d[5] == 9) { w->igtk_idx = d[6]; memcpy(w->igtk, d + 14, 16); w->has_igtk = true; }
        d += l + 2; n -= l + 2;
    }
    return found;
}

static int key_data(struct wpa *w, const uint8_t *e, unsigned info) {
    uint8_t plain[512]; size_t dlen = be16(e + K_DLEN);
    if (!(info & I_ENC)) return find_gtk(w, e + K_DATA, dlen);
    if (dlen < 24 || dlen > sizeof plain || dlen % 8) return -1;
    if (aes_unwrap(w->ptk + 16, e + K_DATA, plain, dlen - 8)) return -1;
    return find_gtk(w, plain, dlen - 8);
}

enum wpa_result wpa_rx(struct wpa *w, const uint8_t *e, size_t len, struct wpa_out *o) {
    o->len = 0;
    if (len < K_DATA || e[1] != 3) return WPA_IGNORED;
    size_t total = be16(e + 2) + 4u;
    if (total > len || total < K_DATA) return WPA_IGNORED;
    len = total;
    if (K_DATA + be16(e + K_DLEN) > len || e[K_DESC] != 2) return WPA_IGNORED;
    unsigned info = be16(e + K_INFO), ver = info & 7;
    if (ver != (w->akm == 8 ? 0u : w->akm == 6 ? 3u : 2u)) return WPA_ERROR;     /* HMAC-SHA1 + AES, o AES-CMAC */
    if (!(info & I_ACK) || (info & (I_REQ | I_ERROR))) return WPA_IGNORED;
    if (w->replay_set && memcmp(e + K_REPLAY, w->replay, 8) <= 0) return WPA_IGNORED;

    if ((info & I_PAIRWISE) && !(info & I_MIC)) {               /* mensaje 1 */
        memcpy(w->anonce, e + K_NONCE, 32); derive(w); w->have_ptk = true;
        build(w, e, ver | I_PAIRWISE | I_MIC, w->snonce, w->rsn_ie, w->rsn_ie_len, o);
        return WPA_REPLY;
    }
    if (!(info & I_MIC) || !w->have_ptk) return WPA_IGNORED;
    if (!mic_ok(w, e, len)) return WPA_BAD_MIC;
    memcpy(w->replay, e + K_REPLAY, 8); w->replay_set = true;

    if (info & I_PAIRWISE) {                                    /* mensaje 3 */
        if (memcmp(w->anonce, e + K_NONCE, 32)) return WPA_IGNORED;
        build(w, e, ver | I_PAIRWISE | I_MIC | I_SECURE, NULL, NULL, 0, o);
        /* Si repiten el mensaje 3 solo se contesta: reinstalar la llave abre el ataque KRACK */
        if (w->installed) return WPA_REPLY;
        if (key_data(w, e, info)) return WPA_ERROR;
        w->installed = true;
        return WPA_INSTALL;
    }
    uint8_t old[32]; size_t old_len = w->gtk_len; memcpy(old, w->gtk, 32);
    if (key_data(w, e, info)) return WPA_ERROR;                 /* cambio de llave de grupo */
    build(w, e, ver | I_MIC | I_SECURE, NULL, NULL, 0, o);
    return old_len == w->gtk_len && !memcmp(old, w->gtk, w->gtk_len) ? WPA_REPLY : WPA_GROUP_REKEY;
}
