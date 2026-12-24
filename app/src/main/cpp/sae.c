/* SPDX-License-Identifier: GPL-2.0-only */
#include "sae.h"
#include "crypto.h"
#include <string.h>

/* ---------- numeros de 256 bits, del menos al mas significativo. En el campo van en forma de Montgomery ---------- */
typedef uint32_t fe[8];
static const fe P = {0xffffffff, 0xffffffff, 0xffffffff, 0, 0, 0, 1, 0xffffffff};
static const fe R = {0xfc632551, 0xf3b9cac2, 0xa7179e84, 0xbce6faad, 0xffffffff, 0xffffffff, 0, 0xffffffff};
static const fe B = {0x27d2604b, 0x3bce3c3e, 0xcc53b0f6, 0x651d06b0, 0x769886bc, 0xb3ebbd55, 0xaa3a93e7, 0x5ac635d8};
static const fe RR = {3, 0, 0xffffffff, 0xfffffffb, 0xfffffffe, 0xffffffff, 0xfffffffd, 4};       /* 2^512 mod p */
static const fe UNO = {1};

static void leer(fe o, const uint8_t *b) { for (int i = 0; i < 8; i++) { const uint8_t *p = b + 28 - 4 * i; o[i] = (uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3]; } }
static void poner(uint8_t *b, const fe a) { for (int i = 0; i < 8; i++) { uint8_t *p = b + 28 - 4 * i; p[0] = (uint8_t)(a[i] >> 24); p[1] = (uint8_t)(a[i] >> 16); p[2] = (uint8_t)(a[i] >> 8); p[3] = (uint8_t)a[i]; } }
static uint32_t suma(fe o, const fe a, const fe b) { uint64_t c = 0; for (int i = 0; i < 8; i++) { c += (uint64_t)a[i] + b[i]; o[i] = (uint32_t)c; c >>= 32; } return (uint32_t)c; }
static uint32_t resta(fe o, const fe a, const fe b) { int64_t c = 0; for (int i = 0; i < 8; i++) { c += (int64_t)a[i] - b[i]; o[i] = (uint32_t)c; c >>= 32; } return (uint32_t)-c; }
static void elige(fe o, const fe a, const fe b, uint32_t m) { for (int i = 0; i < 8; i++) o[i] = (a[i] & m) | (b[i] & ~m); }     /* m = todo unos: a. Sin saltos que delaten el secreto */
static uint32_t cero(const fe a) { uint32_t x = 0; for (int i = 0; i < 8; i++) x |= a[i]; return (uint32_t)(((uint64_t)x - 1) >> 32); }
static void sumam(fe o, const fe a, const fe b, const fe m) { fe t, u; uint32_t c = suma(t, a, b), d = resta(u, t, m); elige(o, u, t, 0u - (c | !d)); }
static void restam(fe o, const fe a, const fe b, const fe m) { fe t, u; uint32_t d = resta(t, a, b); suma(u, t, m); elige(o, u, t, 0u - d); }
static bool menor(const fe a, const fe m) { fe t; return resta(t, a, m); }
static void mul(fe o, const fe a, const fe b) {
    uint32_t t[10] = {0};
    for (int i = 0; i < 8; i++) {
        uint64_t c = 0; for (int j = 0; j < 8; j++) { c += (uint64_t)a[i] * b[j] + t[j]; t[j] = (uint32_t)c; c >>= 32; }
        c += t[8]; t[8] = (uint32_t)c; t[9] = (uint32_t)(c >> 32);
        uint32_t k = t[0]; c = ((uint64_t)k * P[0] + t[0]) >> 32;            /* -1/p mod 2^32 es 1 */
        for (int j = 1; j < 8; j++) { c += (uint64_t)k * P[j] + t[j]; t[j - 1] = (uint32_t)c; c >>= 32; }
        c += t[8]; t[7] = (uint32_t)c; t[8] = t[9] + (uint32_t)(c >> 32);
    }
    fe u; uint32_t d = resta(u, t, P); elige(o, u, t, 0u - (uint32_t)(t[8] | !d));
}
static void potencia(fe o, const fe a, const fe e) { fe r; mul(r, UNO, RR); fe b; memcpy(b, a, 32); for (int i = 255; i >= 0; i--) { mul(r, r, r); if (e[i / 32] >> (i % 32) & 1) mul(r, r, b); } memcpy(o, r, 32); }     /* e es publico */
static void inverso(fe o, const fe a) { fe e, dos = {2}; resta(e, P, dos); potencia(o, a, e); }
static void raiz(fe o, const fe a) { static const fe e = {0, 0, 0x40000000, 0, 0, 0x40000000, 0xc0000000, 0x3fffffff}; potencia(o, a, e); }         /* (p+1)/4 */
/* x^3 - 3x + b */
static void curva(fe o, const fe x) { fe t, u, b; mul(b, B, RR); mul(t, x, x); mul(t, t, x); sumam(u, x, x, P); sumam(u, u, x, P); restam(t, t, u, P); sumam(o, t, b, P); }

/* ---------- puntos en coordenadas de Jacobi; z = 0 es el infinito ---------- */
struct pt { fe x, y, z; };
static void dobla(struct pt *o, const struct pt *a) {
    fe d, g, b, al, t, u; mul(d, a->z, a->z); mul(g, a->y, a->y); mul(b, a->x, g); restam(t, a->x, d, P); sumam(u, a->x, d, P); mul(t, t, u); sumam(al, t, t, P); sumam(al, al, t, P);
    fe b8, z; sumam(b8, b, b, P); sumam(b8, b8, b8, P); memcpy(b, b8, 32); sumam(b8, b8, b8, P);
    sumam(z, a->y, a->z, P); mul(z, z, z); restam(z, z, g, P); restam(z, z, d, P);
    mul(o->x, al, al); restam(o->x, o->x, b8, P); restam(t, b, o->x, P); mul(t, al, t); mul(g, g, g); sumam(g, g, g, P); sumam(g, g, g, P); sumam(g, g, g, P); restam(o->y, t, g, P); memcpy(o->z, z, 32);
}
static void junta(struct pt *o, const struct pt *a, const struct pt *b) {
    if (cero(a->z)) { *o = *b; return; }
    if (cero(b->z)) { *o = *a; return; }
    fe z1, z2, u1, u2, s1, s2, h, r, t, h2, h3; mul(z1, a->z, a->z); mul(z2, b->z, b->z); mul(u1, a->x, z2); mul(u2, b->x, z1); mul(s1, a->y, b->z); mul(s1, s1, z2); mul(s2, b->y, a->z); mul(s2, s2, z1);
    restam(h, u2, u1, P); restam(r, s2, s1, P);
    if (cero(h)) { if (cero(r)) dobla(o, a); else memset(o, 0, sizeof *o); return; }
    mul(h2, h, h); mul(h3, h2, h); mul(u1, u1, h2); mul(t, a->z, b->z); mul(o->z, t, h);
    mul(o->x, r, r); restam(o->x, o->x, h3, P); restam(o->x, o->x, u1, P); restam(o->x, o->x, u1, P); restam(t, u1, o->x, P); mul(t, t, r); mul(s1, s1, h3); restam(o->y, t, s1, P);
}
static void por(struct pt *o, const struct pt *a, const fe k) {
    struct pt r[2] = {{{0}}}; r[1] = *a;            /* escalera de Montgomery: los mismos pasos con cualquier k */
    for (int i = 255; i >= 0; i--) { uint32_t b = k[i / 32] >> (i % 32) & 1; junta(&r[!b], &r[0], &r[1]); dobla(&r[b], &r[b]); }
    *o = r[0];
}
static void afin(const struct pt *a, fe x, fe y) { fe i, j; inverso(i, a->z); mul(j, i, i); mul(x, a->x, j); mul(j, j, i); mul(y, a->y, j); mul(x, x, UNO); mul(y, y, UNO); }
static bool punto(struct pt *o, const uint8_t *b) {
    fe x, y, t, u; leer(x, b); leer(y, b + 32); if (!menor(x, P) || !menor(y, P)) return false;
    mul(o->x, x, RR); mul(o->y, y, RR); mul(o->z, UNO, RR); curva(t, o->x); mul(u, o->y, o->y); restam(t, t, u, P); return cero(t);
}

/* ---------- la contrasena convertida en un punto de la curva ("hunting and pecking") ---------- */
static bool pwe(struct sae *s, const uint8_t a[6], const uint8_t b[6], const char *pass) {
    uint8_t k[12], in[65], seed[32], v[32], pr[32]; size_t n = strlen(pass); if (n > 64) n = 64;
    bool aa = memcmp(a, b, 6) > 0; memcpy(k, aa ? a : b, 6); memcpy(k + 6, aa ? b : a, 6); memcpy(in, pass, n); poner(pr, P); uint32_t ya = 0; fe gx = {0}, gy = {0};
    for (int i = 1; i <= 40; i++) {             /* siempre 40 vueltas, aunque ya haya salido */
        in[n] = (uint8_t)i; hmac_sha256(k, 12, in, n + 1, seed); kdf_sha256(seed, 32, "SAE Hunting and Pecking", pr, 32, v, 32);
        fe x, m, y2, y, t, ny; leer(x, v); uint32_t bien = menor(x, P); mul(m, x, RR); curva(y2, m); raiz(y, y2); mul(t, y, y); restam(t, t, y2, P); bien &= cero(t);
        mul(t, y, UNO); fe z = {0}; restam(ny, z, y, P); elige(y, y, ny, 0u - (uint32_t)((t[0] & 1) == (seed[31] & 1)));
        uint32_t toma = 0u - (bien & !ya); elige(gx, m, gx, toma); elige(gy, y, gy, toma); ya |= bien;
    }
    memcpy(s->pwe[0], gx, 32); memcpy(s->pwe[1], gy, 32); memset(in, 0, sizeof in); return ya;
}
bool sae_start(struct sae *s, const uint8_t me[6], const uint8_t ap[6], const char *pass, const uint8_t rnd[32], const uint8_t mask[32]) {
    memset(s, 0, sizeof *s); fe m, sc, x, y, z = {0}; leer(s->rnd, rnd); leer(m, mask); uint32_t c = cero(s->rnd) | cero(m);
    if (c || !menor(s->rnd, R) || !menor(m, R)) return false;
    sumam(sc, s->rnd, m, R); if (cero(sc) || !memcmp(sc, UNO, 32) || !pwe(s, me, ap, pass)) return false;
    struct pt p, e; memcpy(p.x, s->pwe[0], 32); memcpy(p.y, s->pwe[1], 32); mul(p.z, UNO, RR); por(&e, &p, m); restam(e.y, z, e.y, P); afin(&e, x, y);
    s->commit[0] = 19; poner(s->commit + 2, sc); poner(s->commit + 34, x); poner(s->commit + 66, y); memset(m, 0, 32); return true;
}
bool sae_peer(struct sae *s, const uint8_t *c, size_t n) {
    if (n < SAE_COMMIT || c[0] != 19 || c[1] || !memcmp(c + 2, s->commit + 2, 96)) return false;       /* un eco del nuestro es un ataque */
    fe ps, x, y; struct pt p, e, k; leer(ps, c + 2); if (cero(ps) || !memcmp(ps, UNO, 32) || !menor(ps, R) || !punto(&e, c + 34)) return false;
    memcpy(p.x, s->pwe[0], 32); memcpy(p.y, s->pwe[1], 32); mul(p.z, UNO, RR); por(&k, &p, ps); junta(&k, &k, &e); por(&k, &k, s->rnd); if (cero(k.z)) return false;
    afin(&k, x, y); uint8_t kb[32], seed[32], z[32] = {0}, ctx[32], o[64]; poner(kb, x); hmac_sha256(z, 32, kb, 32, seed);
    fe t, own; leer(own, s->commit + 2); sumam(t, own, ps, R); poner(ctx, t); kdf_sha256(seed, 32, "SAE KCK and PMK", ctx, 32, o, 64);
    memcpy(s->kck, o, 32); memcpy(s->pmk, o + 32, 32); memcpy(s->pmkid, ctx, 16); memcpy(s->peer, c, SAE_COMMIT); s->have_peer = true; memset(o, 0, 64); return true;
}
static void firma(const struct sae *s, const uint8_t n[2], const uint8_t *a, const uint8_t *b, uint8_t o[32]) { uint8_t d[2 + 96 + 96]; memcpy(d, n, 2); memcpy(d + 2, a + 2, 96); memcpy(d + 98, b + 2, 96); hmac_sha256(s->kck, 32, d, sizeof d, o); }
void sae_confirm(struct sae *s, uint8_t o[SAE_CONFIRM]) { s->sent++; o[0] = (uint8_t)s->sent; o[1] = (uint8_t)(s->sent >> 8); firma(s, o, s->commit, s->peer, o + 2); }
bool sae_check(struct sae *s, const uint8_t *c, size_t n) { uint8_t o[32]; if (n < SAE_CONFIRM || !s->have_peer) return false; firma(s, c, s->peer, s->commit, o); return s->done = ct_equal(o, c + 2, 32); }
