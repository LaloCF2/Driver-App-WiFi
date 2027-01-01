/* SPDX-License-Identifier: GPL-2.0-only */
#include "noise.h"
#include <string.h>
typedef uint32_t u32; typedef uint64_t u64; typedef uint8_t u8; typedef int64_t i64;
static u32 l32(const u8 *p) { return p[0] | (u32)p[1] << 8 | (u32)p[2] << 16 | (u32)p[3] << 24; }
static void s32(u8 *p, u32 v) { p[0] = (u8)v; p[1] = (u8)(v >> 8); p[2] = (u8)(v >> 16); p[3] = (u8)(v >> 24); }

/* ---------- X25519: 16 limbos de 16 bits, siempre los mismos pasos ---------- */
typedef i64 gf[16];
static const gf _121665 = {0xDB41, 1};
static void acarrea(gf o) { for (int i = 0; i < 16; i++) { o[i] += 1LL << 16; i64 c = o[i] >> 16; o[(i + 1) * (i < 15)] += c - 1 + 37 * (c - 1) * (i == 15); o[i] -= c * 65536; } }
static void cambia(gf p, gf q, int b) { i64 c = ~((i64)b - 1); for (int i = 0; i < 16; i++) { i64 t = c & (p[i] ^ q[i]); p[i] ^= t; q[i] ^= t; } }
static void empaca(u8 *o, const gf n) {
    gf m, t; memcpy(t, n, sizeof t); acarrea(t); acarrea(t); acarrea(t);
    for (int j = 0; j < 2; j++) { m[0] = t[0] - 0xffed; for (int i = 1; i < 15; i++) { m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1); m[i - 1] &= 0xffff; } m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1); int b = (int)((m[15] >> 16) & 1); m[14] &= 0xffff; cambia(t, m, 1 - b); }
    for (int i = 0; i < 16; i++) { o[2 * i] = (u8)(t[i] & 0xff); o[2 * i + 1] = (u8)(t[i] >> 8); }
}
static void suma_(gf o, const gf a, const gf b) { for (int i = 0; i < 16; i++) o[i] = a[i] + b[i]; }
static void resta(gf o, const gf a, const gf b) { for (int i = 0; i < 16; i++) o[i] = a[i] - b[i]; }
static void por(gf o, const gf a, const gf b) { i64 t[31] = {0}; for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) t[i + j] += a[i] * b[j]; for (int i = 0; i < 15; i++) t[i] += 38 * t[i + 16]; memcpy(o, t, sizeof(gf)); acarrea(o); acarrea(o); }
static void inverso(gf o, const gf i) { gf c; memcpy(c, i, sizeof c); for (int a = 253; a >= 0; a--) { por(c, c, c); if (a != 2 && a != 4) por(c, c, i); } memcpy(o, c, sizeof c); }
void x25519(u8 q[32], const u8 n[32], const u8 p[32]) {
    u8 z[32]; gf x, a, b, c, d, e, f; memcpy(z, n, 32); z[31] = (z[31] & 127) | 64; z[0] &= 248;
    for (int i = 0; i < 16; i++) { x[i] = p[2 * i] + ((i64)p[2 * i + 1] << 8); b[i] = x[i]; d[i] = a[i] = c[i] = 0; } x[15] &= 0x7fff; b[15] &= 0x7fff; a[0] = d[0] = 1;
    for (int i = 254; i >= 0; i--) {
        int r = (z[i >> 3] >> (i & 7)) & 1; cambia(a, b, r); cambia(c, d, r);
        suma_(e, a, c); resta(a, a, c); suma_(c, b, d); resta(b, b, d); por(d, e, e); por(f, a, a); por(a, c, a); por(c, b, e); suma_(e, a, c); resta(a, a, c); por(b, a, a); resta(c, d, f); por(a, c, _121665); suma_(a, a, d); por(c, c, a); por(a, d, f); por(d, b, x); por(b, e, e);
        cambia(a, b, r); cambia(c, d, r);
    }
    inverso(c, c); por(a, a, c); empaca(q, a); memset(z, 0, 32);
}

/* ---------- BLAKE2s ---------- */
static const u32 IV[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
static const u8 S[10][16] = {{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}, {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3}, {11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4}, {7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8}, {9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13},
    {2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9}, {12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11}, {13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10}, {6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5}, {10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0}};
struct b2 { u32 h[8]; u64 t; u8 b[64]; size_t n; size_t on; };
static u32 gira(u32 x, int k) { return x >> k | x << (32 - k); }
static void bloque(struct b2 *s, bool fin) {
    u32 v[16], m[16]; for (int i = 0; i < 16; i++) m[i] = l32(s->b + 4 * i); for (int i = 0; i < 8; i++) { v[i] = s->h[i]; v[i + 8] = IV[i]; } v[12] ^= (u32)s->t; v[13] ^= (u32)(s->t >> 32); if (fin) v[14] = ~v[14];
#define G(r, i, a, b, c, d) a += b + m[S[r][2 * i]]; d = gira(d ^ a, 16); c += d; b = gira(b ^ c, 12); a += b + m[S[r][2 * i + 1]]; d = gira(d ^ a, 8); c += d; b = gira(b ^ c, 7);
    for (int r = 0; r < 10; r++) { G(r, 0, v[0], v[4], v[8], v[12]) G(r, 1, v[1], v[5], v[9], v[13]) G(r, 2, v[2], v[6], v[10], v[14]) G(r, 3, v[3], v[7], v[11], v[15]) G(r, 4, v[0], v[5], v[10], v[15]) G(r, 5, v[1], v[6], v[11], v[12]) G(r, 6, v[2], v[7], v[8], v[13]) G(r, 7, v[3], v[4], v[9], v[14]) }
    for (int i = 0; i < 8; i++) s->h[i] ^= v[i] ^ v[i + 8];
}
static void mete(struct b2 *s, const u8 *d, size_t n) { while (n) { if (s->n == 64) { s->t += 64; bloque(s, false); s->n = 0; } size_t k = 64 - s->n; if (k > n) k = n; memcpy(s->b + s->n, d, k); s->n += k; d += k; n -= k; } }
static void empieza(struct b2 *s, size_t on, const u8 *key, size_t kn) { memset(s, 0, sizeof *s); memcpy(s->h, IV, 32); s->h[0] ^= 0x01010000 ^ (u32)kn << 8 ^ (u32)on; s->on = on; if (kn) { u8 k[64] = {0}; memcpy(k, key, kn); mete(s, k, 64); } }
static void acaba(struct b2 *s, u8 *out) { s->t += s->n; memset(s->b + s->n, 0, 64 - s->n); bloque(s, true); u8 o[32]; for (int i = 0; i < 8; i++) s32(o + 4 * i, s->h[i]); memcpy(out, o, s->on); }
void blake2s(u8 *out, size_t on, const u8 *key, size_t kn, const u8 *d, size_t n) { struct b2 s; empieza(&s, on, key, kn); mete(&s, d, n); acaba(&s, out); }
void blake2s2(u8 out[32], const u8 *a, size_t an, const u8 *b, size_t bn) { struct b2 s; empieza(&s, 32, NULL, 0); mete(&s, a, an); mete(&s, b, bn); acaba(&s, out); }
void hmac_blake2s(u8 out[32], const u8 *key, size_t kn, const u8 *d, size_t n) {
    u8 k[64] = {0}, i[64], o[64], h[32]; if (kn > 64) blake2s(k, 32, NULL, 0, key, kn); else memcpy(k, key, kn);
    for (int j = 0; j < 64; j++) { i[j] = k[j] ^ 0x36; o[j] = k[j] ^ 0x5c; } blake2s2(h, i, 64, d, n); blake2s2(out, o, 64, h, 32);
}

/* ---------- ChaCha20 ---------- */
#define Q(a, b, c, d) a += b; d ^= a; d = d << 16 | d >> 16; c += d; b ^= c; b = b << 12 | b >> 20; a += b; d ^= a; d = d << 8 | d >> 24; c += d; b ^= c; b = b << 7 | b >> 25;
static void vueltas(u32 x[16]) { for (int i = 0; i < 10; i++) { Q(x[0], x[4], x[8], x[12]) Q(x[1], x[5], x[9], x[13]) Q(x[2], x[6], x[10], x[14]) Q(x[3], x[7], x[11], x[15]) Q(x[0], x[5], x[10], x[15]) Q(x[1], x[6], x[11], x[12]) Q(x[2], x[7], x[8], x[13]) Q(x[3], x[4], x[9], x[14]) } }
static void prepara(u32 s[16], const u8 key[32]) { static const u32 c[4] = {0x61707865, 0x3320646e, 0x79622d32, 0x6b206574}; memcpy(s, c, 16); for (int i = 0; i < 8; i++) s[4 + i] = l32(key + 4 * i); }
static void chacha(u8 *o, const u8 *d, size_t n, const u32 base[16]) {
    u32 s[16]; memcpy(s, base, 64);
    while (n) { u32 x[16]; memcpy(x, s, 64); vueltas(x); u8 k[64]; for (int i = 0; i < 16; i++) s32(k + 4 * i, x[i] + s[i]); size_t m = n < 64 ? n : 64; for (size_t i = 0; i < m; i++) o[i] = (d ? d[i] : 0) ^ k[i]; s[12]++; n -= m; o += m; if (d) d += m; }
}
/* ---------- Poly1305 (limbos de 26 bits) ---------- */
struct poly { u32 r[5], h[5], pad[4]; u8 b[16]; size_t n; };
static void p_bloque(struct poly *p, const u8 *m, u32 alto) {
    const u32 r0 = p->r[0], r1 = p->r[1], r2 = p->r[2], r3 = p->r[3], r4 = p->r[4], s1 = r1 * 5, s2 = r2 * 5, s3 = r3 * 5, s4 = r4 * 5; u32 h0 = p->h[0], h1 = p->h[1], h2 = p->h[2], h3 = p->h[3], h4 = p->h[4], c;
    h0 += l32(m) & 0x3ffffff; h1 += (l32(m + 3) >> 2) & 0x3ffffff; h2 += (l32(m + 6) >> 4) & 0x3ffffff; h3 += (l32(m + 9) >> 6) & 0x3ffffff; h4 += (l32(m + 12) >> 8) | alto;
    u64 d0 = (u64)h0 * r0 + (u64)h1 * s4 + (u64)h2 * s3 + (u64)h3 * s2 + (u64)h4 * s1, d1 = (u64)h0 * r1 + (u64)h1 * r0 + (u64)h2 * s4 + (u64)h3 * s3 + (u64)h4 * s2, d2 = (u64)h0 * r2 + (u64)h1 * r1 + (u64)h2 * r0 + (u64)h3 * s4 + (u64)h4 * s3, d3 = (u64)h0 * r3 + (u64)h1 * r2 + (u64)h2 * r1 + (u64)h3 * r0 + (u64)h4 * s4, d4 = (u64)h0 * r4 + (u64)h1 * r3 + (u64)h2 * r2 + (u64)h3 * r1 + (u64)h4 * r0;
    c = (u32)(d0 >> 26); h0 = (u32)d0 & 0x3ffffff; d1 += c; c = (u32)(d1 >> 26); h1 = (u32)d1 & 0x3ffffff; d2 += c; c = (u32)(d2 >> 26); h2 = (u32)d2 & 0x3ffffff; d3 += c; c = (u32)(d3 >> 26); h3 = (u32)d3 & 0x3ffffff; d4 += c; c = (u32)(d4 >> 26); h4 = (u32)d4 & 0x3ffffff; h0 += c * 5; c = h0 >> 26; h0 &= 0x3ffffff; h1 += c;
    p->h[0] = h0; p->h[1] = h1; p->h[2] = h2; p->h[3] = h3; p->h[4] = h4;
}
static void p_mete(struct poly *p, const u8 *d, size_t n) { while (n) { if (!p->n && n >= 16) { p_bloque(p, d, 1 << 24); d += 16; n -= 16; continue; } size_t k = 16 - p->n; if (k > n) k = n; memcpy(p->b + p->n, d, k); p->n += k; d += k; n -= k; if (p->n == 16) { p_bloque(p, p->b, 1 << 24); p->n = 0; } } }
static void p_rellena(struct poly *p) { if (p->n) { memset(p->b + p->n, 0, 16 - p->n); p_bloque(p, p->b, 1 << 24); p->n = 0; } }
static void p_acaba(struct poly *p, u8 t[16]) {
    u32 h0 = p->h[0], h1 = p->h[1], h2 = p->h[2], h3 = p->h[3], h4 = p->h[4], c, g0, g1, g2, g3, g4, m; u64 f;
    c = h1 >> 26; h1 &= 0x3ffffff; h2 += c; c = h2 >> 26; h2 &= 0x3ffffff; h3 += c; c = h3 >> 26; h3 &= 0x3ffffff; h4 += c; c = h4 >> 26; h4 &= 0x3ffffff; h0 += c * 5; c = h0 >> 26; h0 &= 0x3ffffff; h1 += c;
    g0 = h0 + 5; c = g0 >> 26; g0 &= 0x3ffffff; g1 = h1 + c; c = g1 >> 26; g1 &= 0x3ffffff; g2 = h2 + c; c = g2 >> 26; g2 &= 0x3ffffff; g3 = h3 + c; c = g3 >> 26; g3 &= 0x3ffffff; g4 = h4 + c - (1u << 26);
    m = (g4 >> 31) - 1; g0 &= m; g1 &= m; g2 &= m; g3 &= m; g4 &= m; m = ~m; h0 = (h0 & m) | g0; h1 = (h1 & m) | g1; h2 = (h2 & m) | g2; h3 = (h3 & m) | g3; h4 = (h4 & m) | g4;
    h0 |= h1 << 26; h1 = h1 >> 6 | h2 << 20; h2 = h2 >> 12 | h3 << 14; h3 = h3 >> 18 | h4 << 8;
    f = (u64)h0 + p->pad[0]; s32(t, (u32)f); f = (u64)h1 + p->pad[1] + (f >> 32); s32(t + 4, (u32)f); f = (u64)h2 + p->pad[2] + (f >> 32); s32(t + 8, (u32)f); f = (u64)h3 + p->pad[3] + (f >> 32); s32(t + 12, (u32)f);
}
static void sello(u8 t[16], const u32 s[16], const u8 *ad, size_t an, const u8 *x, size_t n) {
    u8 k[32], l[16]; chacha(k, NULL, 32, s); struct poly p = {0}; p.r[0] = l32(k) & 0x3ffffff; p.r[1] = (l32(k + 3) >> 2) & 0x3ffff03; p.r[2] = (l32(k + 6) >> 4) & 0x3ffc0ff; p.r[3] = (l32(k + 9) >> 6) & 0x3f03fff; p.r[4] = (l32(k + 12) >> 8) & 0x00fffff; for (int i = 0; i < 4; i++) p.pad[i] = l32(k + 16 + 4 * i);
    p_mete(&p, ad, an); p_rellena(&p); p_mete(&p, x, n); p_rellena(&p); s32(l, (u32)an); s32(l + 4, (u32)((u64)an >> 32)); s32(l + 8, (u32)n); s32(l + 12, (u32)((u64)n >> 32)); p_mete(&p, l, 16); p_acaba(&p, t);
}
void sella(u8 *o, const u8 key[32], u64 c, const u8 *ad, size_t an, const u8 *d, size_t n) { u32 s[16]; prepara(s, key); s[12] = 1; s[13] = 0; s[14] = (u32)c; s[15] = (u32)(c >> 32); chacha(o, d, n, s); s[12] = 0; sello(o + n, s, ad, an, o, n); }
static bool abre_con(u8 *o, u32 s[16], const u8 *ad, size_t an, const u8 *d, size_t n) { if (n < 16) return false; n -= 16; u8 t[16], x = 0; s[12] = 0; sello(t, s, ad, an, d, n); for (int i = 0; i < 16; i++) x |= t[i] ^ d[n + (size_t)i]; if (x) return false; s[12] = 1; chacha(o, d, n, s); return true; }
bool abre_sello(u8 *o, const u8 key[32], u64 c, const u8 *ad, size_t an, const u8 *d, size_t n) { u32 s[16]; prepara(s, key); s[13] = 0; s[14] = (u32)c; s[15] = (u32)(c >> 32); return abre_con(o, s, ad, an, d, n); }
bool abre_xsello(u8 *o, const u8 key[32], const u8 nonce[24], const u8 *ad, size_t an, const u8 *d, size_t n) {
    u32 s[16]; prepara(s, key); for (int i = 0; i < 4; i++) s[12 + i] = l32(nonce + 4 * i); vueltas(s); u8 k[32]; for (int i = 0; i < 4; i++) { s32(k + 4 * i, s[i]); s32(k + 16 + 4 * i, s[12 + i]); }
    prepara(s, k); s[13] = 0; s[14] = l32(nonce + 16); s[15] = l32(nonce + 20); return abre_con(o, s, ad, an, d, n);
}
