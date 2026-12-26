/* Lo minimo de criptografia que pide WPA2-Personal.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "crypto.h"
#include <string.h>

typedef struct { uint32_t h[5]; uint64_t len; uint8_t buf[64]; size_t fill; } sha1_ctx;
static uint32_t rol(uint32_t v, int n) { return (v << n) | (v >> (32 - n)); }

static void sha1_block(uint32_t h[5], const uint8_t *p) {
    uint32_t w[80], a = h[0], b = h[1], c = h[2], d = h[3], e = h[4];
    for (int i = 0; i < 16; i++)
        w[i] = (uint32_t)p[i * 4] << 24 | (uint32_t)p[i * 4 + 1] << 16 | (uint32_t)p[i * 4 + 2] << 8 | p[i * 4 + 3];
    for (int i = 16; i < 80; i++) w[i] = rol(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
    for (int i = 0; i < 80; i++) {
        uint32_t f, k;
        if (i < 20) { f = (b & c) | (~b & d); k = 0x5A827999; }
        else if (i < 40) { f = b ^ c ^ d; k = 0x6ED9EBA1; }
        else if (i < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8F1BBCDC; }
        else { f = b ^ c ^ d; k = 0xCA62C1D6; }
        uint32_t t = rol(a, 5) + f + e + k + w[i];
        e = d; d = c; c = rol(b, 30); b = a; a = t;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e;
}
static void sha1_init(sha1_ctx *c) {
    static const uint32_t iv[5] = {0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0};
    memcpy(c->h, iv, sizeof iv); c->len = 0; c->fill = 0;
}
static void sha1_update(sha1_ctx *c, const uint8_t *d, size_t n) {
    c->len += n;
    while (n) {
        size_t k = 64 - c->fill; if (k > n) k = n;
        memcpy(c->buf + c->fill, d, k); c->fill += k; d += k; n -= k;
        if (c->fill == 64) { sha1_block(c->h, c->buf); c->fill = 0; }
    }
}
static void sha1_final(sha1_ctx *c, uint8_t out[20]) {
    uint64_t bits = c->len * 8; uint8_t one = 0x80, z = 0, l[8];
    sha1_update(c, &one, 1);
    while (c->fill != 56) sha1_update(c, &z, 1);
    for (int i = 0; i < 8; i++) l[i] = (uint8_t)(bits >> (56 - 8 * i));
    sha1_update(c, l, 8);
    for (int i = 0; i < 5; i++) for (int j = 0; j < 4; j++) out[i * 4 + j] = (uint8_t)(c->h[i] >> (24 - 8 * j));
}
void sha1(const uint8_t *d, size_t n, uint8_t out[20]) { sha1_ctx c; sha1_init(&c); sha1_update(&c, d, n); sha1_final(&c, out); }

typedef struct { sha1_ctx in, out; } hmac_ctx;
static void hmac_init(hmac_ctx *h, const uint8_t *key, size_t klen) {
    uint8_t k[64] = {0}, p[64];
    if (klen > 64) sha1(key, klen, k); else memcpy(k, key, klen);
    for (int i = 0; i < 64; i++) p[i] = k[i] ^ 0x36;
    sha1_init(&h->in); sha1_update(&h->in, p, 64);
    for (int i = 0; i < 64; i++) p[i] = k[i] ^ 0x5c;
    sha1_init(&h->out); sha1_update(&h->out, p, 64);
}
static void hmac_final(const hmac_ctx *base, sha1_ctx *in, uint8_t out[20]) {
    uint8_t t[20]; sha1_final(in, t);
    sha1_ctx o = base->out; sha1_update(&o, t, 20); sha1_final(&o, out);
}
void hmac_sha1(const uint8_t *key, size_t klen, const uint8_t *d, size_t n, uint8_t out[20]) {
    hmac_ctx h; hmac_init(&h, key, klen); sha1_ctx in = h.in; sha1_update(&in, d, n); hmac_final(&h, &in, out);
}
void pbkdf2_sha1(const char *pass, const uint8_t *salt, size_t slen, int iter, uint8_t *out, size_t olen) {
    hmac_ctx h; hmac_init(&h, (const uint8_t *)pass, strlen(pass));
    for (uint32_t blk = 1; olen; blk++) {
        uint8_t u[20], t[20], be[4] = {(uint8_t)(blk >> 24), (uint8_t)(blk >> 16), (uint8_t)(blk >> 8), (uint8_t)blk};
        sha1_ctx in = h.in; sha1_update(&in, salt, slen); sha1_update(&in, be, 4); hmac_final(&h, &in, u);
        memcpy(t, u, 20);
        for (int i = 1; i < iter; i++) {
            in = h.in; sha1_update(&in, u, 20); hmac_final(&h, &in, u);
            for (int j = 0; j < 20; j++) t[j] ^= u[j];
        }
        size_t k = olen < 20 ? olen : 20; memcpy(out, t, k); out += k; olen -= k;
    }
}
void prf_sha1(const uint8_t *key, size_t klen, const char *label, const uint8_t *data, size_t dlen, uint8_t *out, size_t olen) {
    hmac_ctx h; hmac_init(&h, key, klen);
    for (uint8_t i = 0; olen; i++) {
        uint8_t zero = 0, d[20]; sha1_ctx in = h.in;
        sha1_update(&in, (const uint8_t *)label, strlen(label)); sha1_update(&in, &zero, 1);
        sha1_update(&in, data, dlen); sha1_update(&in, &i, 1); hmac_final(&h, &in, d);
        size_t k = olen < 20 ? olen : 20; memcpy(out, d, k); out += k; olen -= k;
    }
}

static uint8_t sbox[256], inv[256]; static int tables;
static uint8_t mul(uint8_t a, uint8_t b) { uint8_t r = 0; while (b) { if (b & 1) r ^= a; a = (uint8_t)((a << 1) ^ ((a >> 7) * 0x1b)); b >>= 1; } return r; }
static void mk_tables(void) {
    if (tables) return;
    uint8_t p = 1, q = 1;
    do {
        p = (uint8_t)(p ^ (p << 1) ^ ((p >> 7) * 0x1b));
        q ^= (uint8_t)(q << 1); q ^= (uint8_t)(q << 2); q ^= (uint8_t)(q << 4); if (q & 0x80) q ^= 0x09;
        uint8_t x = (uint8_t)(q ^ (uint8_t)(q << 1 | q >> 7) ^ (uint8_t)(q << 2 | q >> 6) ^ (uint8_t)(q << 3 | q >> 5) ^ (uint8_t)(q << 4 | q >> 4));
        sbox[p] = x ^ 0x63;
    } while (p != 1);
    sbox[0] = 0x63;
    for (int i = 0; i < 256; i++) inv[sbox[i]] = (uint8_t)i;
    tables = 1;
}
static void aes_expand(const uint8_t k[16], uint8_t rk[176]) {
    uint8_t rc = 1; memcpy(rk, k, 16);
    for (int i = 16; i < 176; i += 4) {
        uint8_t t[4]; memcpy(t, rk + i - 4, 4);
        if (i % 16 == 0) { uint8_t a = t[0]; t[0] = sbox[t[1]] ^ rc; t[1] = sbox[t[2]]; t[2] = sbox[t[3]]; t[3] = sbox[a]; rc = mul(rc, 2); }
        for (int j = 0; j < 4; j++) rk[i + j] = rk[i - 16 + j] ^ t[j];
    }
}
static void aes_dec(const uint8_t rk[176], uint8_t s[16]) {
    for (int i = 0; i < 16; i++) s[i] ^= rk[160 + i];
    for (int r = 9; r >= 0; r--) {
        uint8_t t[16];
        for (int c = 0; c < 4; c++) for (int w = 0; w < 4; w++) t[((c + w) % 4) * 4 + w] = s[c * 4 + w];
        for (int i = 0; i < 16; i++) s[i] = inv[t[i]] ^ rk[r * 16 + i];
        if (r) for (int c = 0; c < 4; c++) {
            uint8_t *p = s + c * 4, a = p[0], b = p[1], d = p[2], e = p[3];
            p[0] = mul(a, 14) ^ mul(b, 11) ^ mul(d, 13) ^ mul(e, 9);
            p[1] = mul(a, 9) ^ mul(b, 14) ^ mul(d, 11) ^ mul(e, 13);
            p[2] = mul(a, 13) ^ mul(b, 9) ^ mul(d, 14) ^ mul(e, 11);
            p[3] = mul(a, 11) ^ mul(b, 13) ^ mul(d, 9) ^ mul(e, 14);
        }
    }
}
int aes_unwrap(const uint8_t kek[16], const uint8_t *in, uint8_t *out, size_t n) {
    uint8_t rk[176], a[8], b[16]; size_t blocks = n / 8;
    if (n % 8 || !blocks) return -1;
    mk_tables(); aes_expand(kek, rk);
    memcpy(a, in, 8); memmove(out, in + 8, n);
    for (int j = 5; j >= 0; j--) for (size_t i = blocks; i >= 1; i--) {
        size_t t = blocks * (size_t)j + i;
        memcpy(b, a, 8);
        for (int k = 0; k < 4; k++) b[7 - k] ^= (uint8_t)(t >> (8 * k));
        memcpy(b + 8, out + (i - 1) * 8, 8); aes_dec(rk, b);
        memcpy(a, b, 8); memcpy(out + (i - 1) * 8, b + 8, 8);
    }
    for (int i = 0; i < 8; i++) if (a[i] != 0xA6) return -1;
    return 0;
}
int ct_equal(const uint8_t *a, const uint8_t *b, size_t n) { uint8_t d = 0; while (n--) d |= *a++ ^ *b++; return d == 0; }

/* ---------- SHA-256 y AES-CMAC ---------- */
typedef struct { uint32_t h[8]; uint64_t len; uint8_t buf[64]; size_t fill; } sha2_ctx;
static const uint32_t K2[64] = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2};
#define ROR(v, n) ((v) >> (n) | (v) << (32 - (n)))
static void sha2_block(uint32_t h[8], const uint8_t *p) {
    uint32_t w[64], s[8]; memcpy(s, h, 32);
    for (int i = 0; i < 16; i++) w[i] = (uint32_t)p[i * 4] << 24 | (uint32_t)p[i * 4 + 1] << 16 | (uint32_t)p[i * 4 + 2] << 8 | p[i * 4 + 3];
    for (int i = 16; i < 64; i++) w[i] = w[i - 16] + (ROR(w[i - 15], 7) ^ ROR(w[i - 15], 18) ^ w[i - 15] >> 3) + w[i - 7] + (ROR(w[i - 2], 17) ^ ROR(w[i - 2], 19) ^ w[i - 2] >> 10);
    for (int i = 0; i < 64; i++) {
        uint32_t t1 = s[7] + (ROR(s[4], 6) ^ ROR(s[4], 11) ^ ROR(s[4], 25)) + ((s[4] & s[5]) ^ (~s[4] & s[6])) + K2[i] + w[i];
        uint32_t t2 = (ROR(s[0], 2) ^ ROR(s[0], 13) ^ ROR(s[0], 22)) + ((s[0] & s[1]) ^ (s[0] & s[2]) ^ (s[1] & s[2]));
        memmove(s + 1, s, 28); s[4] += t1; s[0] = t1 + t2;
    }
    for (int i = 0; i < 8; i++) h[i] += s[i];
}
static void sha2_init(sha2_ctx *c) {
    static const uint32_t iv[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
    memcpy(c->h, iv, 32); c->len = 0; c->fill = 0;
}
static void sha2_update(sha2_ctx *c, const uint8_t *d, size_t n) {
    c->len += n;
    while (n) { size_t k = 64 - c->fill; if (k > n) k = n; memcpy(c->buf + c->fill, d, k); c->fill += k; d += k; n -= k; if (c->fill == 64) { sha2_block(c->h, c->buf); c->fill = 0; } }
}
static void sha2_final(sha2_ctx *c, uint8_t out[32]) {
    uint64_t bits = c->len * 8; uint8_t one = 0x80, z = 0, l[8]; sha2_update(c, &one, 1); while (c->fill != 56) sha2_update(c, &z, 1);
    for (int i = 0; i < 8; i++) l[i] = (uint8_t)(bits >> (56 - 8 * i));
    sha2_update(c, l, 8); for (int i = 0; i < 32; i++) out[i] = (uint8_t)(c->h[i / 4] >> (24 - 8 * (i % 4)));
}
static void hmac2_init(sha2_ctx *in, sha2_ctx *out, const uint8_t *key, size_t klen) {
    uint8_t k[64] = {0}, p[64]; if (klen > 64) { sha2_ctx t; sha2_init(&t); sha2_update(&t, key, klen); sha2_final(&t, k); } else memcpy(k, key, klen);
    for (int i = 0; i < 64; i++) p[i] = k[i] ^ 0x36;
    sha2_init(in); sha2_update(in, p, 64);
    for (int i = 0; i < 64; i++) p[i] = k[i] ^ 0x5c;
    sha2_init(out); sha2_update(out, p, 64);
}
void hmac_sha256(const uint8_t *key, size_t klen, const uint8_t *d, size_t n, uint8_t o[32]) {
    sha2_ctx in, out; uint8_t t[32]; hmac2_init(&in, &out, key, klen); sha2_update(&in, d, n); sha2_final(&in, t); sha2_update(&out, t, 32); sha2_final(&out, o);
}
void kdf_sha256(const uint8_t *key, size_t klen, const char *label, const uint8_t *data, size_t dlen, uint8_t *o, size_t olen) {
    sha2_ctx bi, bo; hmac2_init(&bi, &bo, key, klen); uint8_t bits[2] = {(uint8_t)(olen * 8), (uint8_t)(olen * 8 >> 8)};
    for (unsigned i = 1; olen; i++) {
        uint8_t n[2] = {(uint8_t)i, (uint8_t)(i >> 8)}, t[32]; sha2_ctx in = bi, out = bo;
        sha2_update(&in, n, 2); sha2_update(&in, (const uint8_t *)label, strlen(label)); sha2_update(&in, data, dlen); sha2_update(&in, bits, 2);
        sha2_final(&in, t); sha2_update(&out, t, 32); sha2_final(&out, t); size_t k = olen < 32 ? olen : 32; memcpy(o, t, k); o += k; olen -= k;
    }
}
static void aes_enc(const uint8_t rk[176], uint8_t s[16]) {
    for (int i = 0; i < 16; i++) s[i] ^= rk[i];
    for (int r = 1; r <= 10; r++) {
        uint8_t t[16]; for (int c = 0; c < 4; c++) for (int w = 0; w < 4; w++) t[c * 4 + w] = sbox[s[((c + w) % 4) * 4 + w]];
        if (r < 10) for (int c = 0; c < 4; c++) { uint8_t *p = t + c * 4, a = p[0], b = p[1], d = p[2], e = p[3]; p[0] = mul(a, 2) ^ mul(b, 3) ^ d ^ e; p[1] = a ^ mul(b, 2) ^ mul(d, 3) ^ e; p[2] = a ^ b ^ mul(d, 2) ^ mul(e, 3); p[3] = mul(a, 3) ^ b ^ d ^ mul(e, 2); }
        for (int i = 0; i < 16; i++) s[i] = t[i] ^ rk[r * 16 + i];
    }
}
void aes_wrap(const uint8_t kek[16], const uint8_t *in, uint8_t *out, size_t n) {
    uint8_t rk[176], b[16]; size_t blocks = n / 8; mk_tables(); aes_expand(kek, rk); memmove(out + 8, in, n); memset(out, 0xA6, 8);
    for (int j = 0; j < 6; j++) for (size_t i = 1; i <= blocks; i++) { size_t t = blocks * (size_t)j + i; memcpy(b, out, 8); memcpy(b + 8, out + i * 8, 8); aes_enc(rk, b); for (int k = 0; k < 4; k++) b[7 - k] ^= (uint8_t)(t >> (8 * k)); memcpy(out, b, 8); memcpy(out + i * 8, b + 8, 8); }
}
static void doble(uint8_t k[16]) { uint8_t c = k[0] >> 7; for (int i = 0; i < 15; i++) k[i] = (uint8_t)(k[i] << 1 | k[i + 1] >> 7); k[15] = (uint8_t)(k[15] << 1 ^ c * 0x87); }
void aes_cmac(const uint8_t key[16], const uint8_t *d, size_t n, uint8_t o[16]) {
    uint8_t rk[176], k[16] = {0}, x[16] = {0}; mk_tables(); aes_expand(key, rk); aes_enc(rk, k); doble(k);
    while (n > 16) { for (int i = 0; i < 16; i++) x[i] ^= d[i]; aes_enc(rk, x); d += 16; n -= 16; }
    if (n < 16) { doble(k); x[n] ^= 0x80; }
    for (size_t i = 0; i < n; i++) x[i] ^= d[i];
    for (int i = 0; i < 16; i++) x[i] ^= k[i];
    aes_enc(rk, x); memcpy(o, x, 16);
}
