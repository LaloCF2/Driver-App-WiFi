/* WireGuard, solo del lado que saluda. Las apps siguen viendo la direccion del adaptador: aqui se cambia por la que da la VPN y de regreso,
 * asi se puede cambiar de servidor sin rehacer nada.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "wg.h"
#include "noise.h"
#include <arpa/inet.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/random.h>
#include <time.h>
#include <unistd.h>
typedef uint8_t u8; typedef uint32_t u32; typedef uint64_t u64;
enum { RENUEVA = 120000, MUERE = 180000, REINTENTA = 5000, CALLADO = 15000, VENTANA = 2048 };
struct sesion { bool hay; u32 mio, suyo; u8 manda[32], recibe[32]; u64 n; int64_t nace; u64 tope; u64 vistos[VENTANA / 64]; };
static struct wg_ops op; static struct wg_conf k; static bool on, solo; static struct sesion ses[2];       /* 0: la de ahora; 1: la anterior, solo para lo que venia en camino */
static struct { bool va; u32 mio; u8 e[32], c[32], h[32]; int64_t t; int veces; } sal;
static u8 publica[32], h0[32], c0[32], mac1k[32], cookiek[32], cookie[16], ultimo_mac1[16]; static int64_t cookie_t;
static uint16_t puerto; static uint32_t casa; static uint16_t ident; static int64_t pide_t, oyo, sin_resp, mando, tardo, bajo, subio, listo_t; static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static bool hilo;
static struct { u8 b[1500]; size_t n; } espera[16]; static int n_espera;           /* lo que mandan las apps mientras se saluda */

static int64_t ahora(void) { struct timespec t; clock_gettime(CLOCK_BOOTTIME, &t); return t.tv_sec * 1000LL + t.tv_nsec / 1000000; }
static u32 r32(const u8 *p) { return p[0] | (u32)p[1] << 8 | (u32)p[2] << 16 | (u32)p[3] << 24; }
static void w32(u8 *p, u32 v) { p[0] = (u8)v; p[1] = (u8)(v >> 8); p[2] = (u8)(v >> 16); p[3] = (u8)(v >> 24); }
static unsigned b16(const u8 *p) { return (unsigned)p[0] << 8 | p[1]; }
#ifdef __ANDROID__
static void azar(void *p, size_t n) { arc4random_buf(p, n); }        /* getrandom no esta antes de Android 9 */
#else
static void azar(void *p, size_t n) { u8 *b = p; while (n) { ssize_t r = getrandom(b, n, 0); if (r > 0) { b += r; n -= (size_t)r; } } }
#endif
static void kdf(const u8 c[32], const u8 *d, size_t n, u8 *a, u8 *b, u8 *x) {       /* hasta tres llaves; a puede ser c */
    u8 s[32], t[33], u[33]; hmac_blake2s(s, c, 32, d, n); u8 uno = 1; hmac_blake2s(t, s, 32, &uno, 1); memcpy(a, t, 32); if (!b) goto fin;
    t[32] = 2; hmac_blake2s(u, s, 32, t, 33); memcpy(b, u, 32); if (!x) goto fin; u[32] = 3; hmac_blake2s(x, s, 32, u, 33);
fin: memset(s, 0, 32); memset(t, 0, 33); memset(u, 0, 33);
}
static u32 pliega(u32 s) { while (s >> 16) s = (s & 0xffff) + (s >> 16); return s; }
static u32 junta(const u8 *p, size_t n) { u32 s = 0; for (; n > 1; n -= 2, p += 2) s += b16(p); return n ? s + ((u32)*p << 8) : s; }
/* Cambia una direccion del paquete y arregla las sumas sin recorrerlo */
static void cambia_ip(u8 *p, size_t n, int donde, uint32_t nueva) {
    size_t h = (size_t)(p[0] & 15) * 4; u8 v[4]; memcpy(v, p + donde, 4); u32 d = 0; for (int i = 0; i < 4; i += 2) d += 0xffff - b16(v + i); memcpy(p + donde, &nueva, 4); d += junta(p + donde, 4);
    u32 c = pliega((0xffff - b16(p + 10)) + d); c = 0xffff - c; p[10] = (u8)(c >> 8); p[11] = (u8)c; if ((p[6] & 0x1f) || p[7]) return;
    size_t o = p[9] == 6 ? 16 : p[9] == 17 ? 6 : 0; if (!o || n < h + o + 2 || (p[9] == 17 && !b16(p + h + o))) return;
    c = 0xffff - pliega((0xffff - b16(p + h + o)) + d); if (p[9] == 17 && !c) c = 0xffff; p[h + o] = (u8)(c >> 8); p[h + o + 1] = (u8)c;
}
/* Envuelve un mensaje para el servidor. b trae 28 bytes libres delante */
static void envia(u8 *b, size_t n, const struct wg_conf *q, uint32_t yo, uint16_t p, uint16_t id) {
    size_t t = 28 + n; memset(b, 0, 28); b[0] = 0x45; b[2] = (u8)(t >> 8); b[3] = (u8)t; b[4] = (u8)(id >> 8); b[5] = (u8)id; b[8] = 64; b[9] = 17; memcpy(b + 12, &yo, 4); memcpy(b + 16, &q->server, 4);
    u32 c = 0xffff - pliega(junta(b, 20)); b[10] = (u8)(c >> 8); b[11] = (u8)c; b[20] = (u8)(p >> 8); b[21] = (u8)p; b[22] = (u8)(q->port >> 8); b[23] = (u8)q->port; size_t u = 8 + n; b[24] = (u8)(u >> 8); b[25] = (u8)u;
    u32 s = 17 + (u32)u + junta(b + 12, 8) + junta(b + 20, u); s = 0xffff - pliega(s); if (!s) s = 0xffff; b[26] = (u8)(s >> 8); b[27] = (u8)s; op.sale(b, t);
}
static bool hay_ip(struct drv_ip *y) { return op.mi_ip(y) && y->ip; }
/* con mx. Arma el saludo y lo manda */
static void saluda(int64_t t) {
    struct drv_ip y; if (!hay_ip(&y)) return;
    u8 m[28 + 148], *b = m + 28, pub[32], d[32], key[32]; memset(m, 0, sizeof m); azar(sal.e, 32); azar(&sal.mio, 4); static const u8 nueve[32] = {9};
    x25519(pub, sal.e, nueve); b[0] = 1; w32(b + 4, sal.mio); memcpy(b + 8, pub, 32); kdf(c0, pub, 32, sal.c, NULL, NULL); blake2s2(sal.h, h0, 32, pub, 32);
    x25519(d, sal.e, k.pub); kdf(sal.c, d, 32, sal.c, key, NULL); sella(b + 40, key, 0, sal.h, 32, publica, 32); blake2s2(sal.h, sal.h, 32, b + 40, 48);
    x25519(d, k.priv, k.pub); kdf(sal.c, d, 32, sal.c, key, NULL); struct timespec z; clock_gettime(CLOCK_REALTIME, &z); u64 s = 0x400000000000000aULL + (u64)z.tv_sec; u8 ts[12]; for (int i = 0; i < 8; i++) ts[i] = (u8)(s >> (56 - 8 * i)); for (int i = 0; i < 4; i++) ts[8 + i] = (u8)((u32)z.tv_nsec >> (24 - 8 * i));
    sella(b + 88, key, 0, sal.h, 32, ts, 12); blake2s2(sal.h, sal.h, 32, b + 88, 28); blake2s(b + 116, 16, mac1k, 32, b, 116); memcpy(ultimo_mac1, b + 116, 16); if (cookie_t && t - cookie_t < 115000) blake2s(b + 132, 16, cookie, 16, b, 132);
    memset(d, 0, 32); memset(key, 0, 32); sal.va = true; sal.t = t; sal.veces++; envia(m, 148, &k, y.ip, puerto, ident++);
}
/* Tiene llave, pero el servidor ya no contesta ni los saludos. La llave dura tres minutos: no se esperan */
static bool perdido(int64_t t) { return sal.va && sal.veces > 3 && t - oyo > CALLADO; }
/* con mx. Escoge la llave y el numero para un paquete; false: todavia no hay */
static bool toma(struct sesion *s, int64_t t) { if (!ses[0].hay || t - ses[0].nace > MUERE || perdido(t)) return false; *s = ses[0]; ses[0].n++; mando = t; if (!sin_resp) sin_resp = t; if (t - ses[0].nace > RENUEVA && !sal.va) { sal.veces = 0; pide_t = t; saluda(t); } return true; }
static void cifra(const struct sesion *s, const struct wg_conf *q, const u8 *p, size_t n, uint32_t yo, uint16_t pto, uint16_t id) {
    u8 m[28 + 16 + 2048 + 32], claro[2064]; size_t g = (n + 15) & ~(size_t)15; if (g > 2048) return;
    if (n) memcpy(claro, p, n);
    memset(claro + n, 0, g - n); u8 *b = m + 28; memset(b, 0, 16); b[0] = 4; w32(b + 4, s->suyo); w32(b + 8, (u32)s->n); w32(b + 12, (u32)(s->n >> 32)); sella(b + 16, s->manda, s->n, NULL, 0, claro, g); envia(m, 16 + g + 16, q, yo, pto, id);
}
static bool cerca(const u8 *p, const struct drv_ip *y) { uint32_t d; memcpy(&d, p + 16, 4); uint32_t m = htonl(y->prefix ? 0xffffffffu << (32 - y->prefix) : 0); if (d == k.dns) return false; return (d & m) == (y->ip & m) || p[16] >= 224 || p[16] == 127 || (p[16] == 169 && p[17] == 254); }
bool wg_sale(const u8 *p, size_t n) {
    if (!on) return false;
    struct drv_ip y; if (n < 20 || p[0] >> 4 != 4) return p[0] >> 4 == 6; if (!hay_ip(&y) || n > 1500) return false;
    u8 b[1504]; pthread_mutex_lock(&mx); if (!on || cerca(p, &y) || !memcmp(p + 16, &k.server, 4)) { pthread_mutex_unlock(&mx); return false; }
    int64_t t = ahora(); struct sesion s; struct wg_conf q = k; memcpy(b, p, n); casa = y.ip; cambia_ip(b, n, 12, k.ip);
    if (!toma(&s, t)) {
        bool rapido = pide_t && t - pide_t < 8000, tira = solo || rapido; if (tira && n_espera < 16) { memcpy(espera[n_espera].b, b, n); espera[n_espera++].n = n; } pthread_mutex_unlock(&mx); return tira;        /* un momento se espera el saludo; si no llega, sale como siempre */
    }
    uint16_t id = ident++; subio += (int64_t)n; uint16_t pto = puerto; pthread_mutex_unlock(&mx); cifra(&s, &q, b, n, y.ip, pto, id); return true;
}
static void contesta(const u8 *b, size_t n, int64_t t) {       /* con mx */
    if (n != 92 || !sal.va || r32(b + 8) != sal.mio) return;
    u8 m[16], c[32], h[32], d[32], tau[32], key[32], nada[1]; blake2s(m, 16, (blake2s2(key, (const u8 *)"mac1----", 8, publica, 32), key), 32, b, 60); if (memcmp(m, b + 60, 16)) return;
    kdf(sal.c, b + 12, 32, c, NULL, NULL); blake2s2(h, sal.h, 32, b + 12, 32); x25519(d, sal.e, b + 12); kdf(c, d, 32, c, NULL, NULL); x25519(d, k.priv, b + 12); kdf(c, d, 32, c, NULL, NULL); kdf(c, k.psk, 32, c, tau, key); blake2s2(h, h, 32, tau, 32);
    if (!abre_sello(nada, key, 0, h, 32, b + 44, 16)) return;
    ses[1] = ses[0]; struct sesion *s = &ses[0]; memset(s, 0, sizeof *s); s->hay = true; s->mio = sal.mio; s->suyo = r32(b + 4); s->nace = t; kdf(c, NULL, 0, s->manda, s->recibe, NULL); if (!listo_t) listo_t = t; tardo = t - sal.t; oyo = t; sin_resp = 0; sal.va = false; sal.veces = 0; memset(sal.e, 0, 32); memset(c, 0, 32); memset(d, 0, 32);
}
static bool nuevo(struct sesion *s, u64 c) { if (c + VENTANA < s->tope) return false; if (c >= s->tope) { u64 a = s->tope, z = c + 1; if (z - a >= VENTANA) memset(s->vistos, 0, sizeof s->vistos); else for (u64 i = a; i < z; i++) s->vistos[i / 64 % (VENTANA / 64)] &= ~(1ULL << (i & 63)); s->tope = z; } u64 *w = &s->vistos[c / 64 % (VENTANA / 64)], b = 1ULL << (c & 63); if (*w & b) return false; *w |= b; return true; }
bool wg_entra(const u8 *p, size_t n) {
    if (!on || n < 28 || p[9] != 17 || (p[6] & 0x3f) || p[7]) return false;
    size_t h = (size_t)(p[0] & 15) * 4; if (n < h + 8 + 16 || b16(p + h + 2) != puerto) return false;
    pthread_mutex_lock(&mx); if (memcmp(p + 12, &k.server, 4) || b16(p + h) != k.port) { pthread_mutex_unlock(&mx); return false; }
    const u8 *b = p + h + 8; n -= h + 8; int64_t t = ahora();
    if (b[0] == 2) {
        contesta(b, n, t); static struct { u8 b[1500]; size_t n; } v[16]; int c = 0; struct sesion s[16]; struct wg_conf q = k; struct drv_ip y; uint16_t id = ident; bool va = !sal.va && ses[0].hay && hay_ip(&y);
        if (va) { while (c < n_espera && toma(&s[c], t)) { memcpy(v[c].b, espera[c].b, espera[c].n); v[c].n = espera[c].n; c++; } n_espera = 0; if (!c && toma(&s[0], t)) { v[0].n = 0; c = 1; } ident = (uint16_t)(id + c); } uint16_t pto = puerto; pthread_mutex_unlock(&mx);
        for (int i = 0; i < c; i++) cifra(&s[i], &q, v[i].b, v[i].n, y.ip, pto, id++);
        return true;
    }
    if (b[0] == 3 && n == 64 && sal.va && r32(b + 4) == sal.mio) { u8 x[16]; if (abre_xsello(x, cookiek, b + 8, ultimo_mac1, 16, b + 32, 32)) { memcpy(cookie, x, 16); cookie_t = t; sal.t = t - REINTENTA + 300; } pthread_mutex_unlock(&mx); return true; }
    if (b[0] != 4 || n < 32) { pthread_mutex_unlock(&mx); return true; }
    struct sesion *s = NULL; for (int i = 0; i < 2; i++) if (ses[i].hay && ses[i].mio == r32(b + 4) && t - ses[i].nace < MUERE) s = &ses[i];
    if (!s) { pthread_mutex_unlock(&mx); return true; }
    u8 key[32]; memcpy(key, s->recibe, 32); u32 cual = s->mio; pthread_mutex_unlock(&mx); u64 c = r32(b + 8) | (u64)r32(b + 12) << 32; u8 o[2048]; if (n - 32 > sizeof o || !abre_sello(o, key, c, NULL, 0, b + 16, n - 16)) return true;
    pthread_mutex_lock(&mx); s = ses[0].mio == cual ? &ses[0] : ses[1].mio == cual ? &ses[1] : NULL; bool bien = s && s->hay && nuevo(s, c); if (bien) { sin_resp = 0; oyo = ahora(); } uint32_t yo = casa; uint32_t suya = k.ip; size_t l = n - 32; bool dato = bien && l >= 20 && o[0] >> 4 == 4 && b16(o + 2) >= 20 && b16(o + 2) <= l && !memcmp(o + 16, &suya, 4) && yo; if (dato) bajo += (int64_t)b16(o + 2); pthread_mutex_unlock(&mx);
    if (dato) { l = b16(o + 2); cambia_ip(o, l, 16, yo); op.entra(o, l); }
    return true;
}
static void *late(void *x) {
    (void)x; for (;;) {
        usleep(250000); pthread_mutex_lock(&mx); if (!on) { pthread_mutex_unlock(&mx); continue; }
        int64_t t = ahora(); bool viva = ses[0].hay && t - ses[0].nace < MUERE, callado = viva && sin_resp && t - sin_resp > CALLADO; struct sesion s; struct drv_ip y; bool pulso = false; struct wg_conf q = k; uint16_t id = 0, pto = puerto;
        if (sal.va) { if (t - sal.t >= REINTENTA) { if (sal.veces > 3) puerto = pto = (uint16_t)(20000 + (ident * 7919u + (u32)t) % 40000); saluda(t); } }       /* otro puerto: hay routers que se quedan pegados con el viejo */
        else if (!viva || callado) { if (callado) sin_resp = 0; pide_t = viva ? pide_t : t; sal.veces = 0; saluda(t); }
        else if (q.keepalive > 0 && t - mando > q.keepalive * 1000LL && hay_ip(&y) && toma(&s, t)) { pulso = true; id = ident++; }
        pthread_mutex_unlock(&mx); if (pulso) cifra(&s, &q, NULL, 0, y.ip, pto, id);
    }
    return NULL;
}
int wg_iniciar(const struct wg_ops *o) { op = *o; pthread_mutex_lock(&mx); int r = 0; if (!hilo) { pthread_t h; r = pthread_create(&h, NULL, late, NULL); if (!r) { pthread_detach(h); hilo = true; } } pthread_mutex_unlock(&mx); return r; }
void wg_publica(const u8 priv[32], u8 pub[32]) { static const u8 nueve[32] = {9}; x25519(pub, priv, nueve); }
void wg_poner(const struct wg_conf *q, bool s) {
    static const char NOM[] = "Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s", ID[] = "WireGuard v1 zx2c4 Jason@zx2c4.com"; pthread_mutex_lock(&mx);
    on = false; memset(ses, 0, sizeof ses); memset(&sal, 0, sizeof sal); n_espera = 0; cookie_t = 0; bajo = subio = listo_t = tardo = 0; pide_t = 0; solo = s; if (!q) { memset(&k, 0, sizeof k); pthread_mutex_unlock(&mx); return; }
    k = *q; wg_publica(k.priv, publica); blake2s(c0, 32, NULL, 0, (const u8 *)NOM, sizeof NOM - 1); blake2s2(h0, c0, 32, (const u8 *)ID, sizeof ID - 1); blake2s2(h0, h0, 32, k.pub, 32); blake2s2(mac1k, (const u8 *)"mac1----", 8, k.pub, 32); blake2s2(cookiek, (const u8 *)"cookie--", 8, k.pub, 32);
    uint16_t z; azar(&z, 2); puerto = (uint16_t)(20000 + z % 40000); azar(&ident, 2); int64_t t = ahora(); sin_resp = 0; mando = pide_t = t; on = true; saluda(t); pthread_mutex_unlock(&mx);
}
void wg_estado(int64_t v[5]) { pthread_mutex_lock(&mx); int64_t t = ahora(); bool viva = on && ses[0].hay && t - ses[0].nace < MUERE && !perdido(t); v[0] = !on ? WG_NADA : viva ? WG_LISTO : WG_SALUDA; v[1] = viva ? (t - ses[0].nace) / 1000 : -1; v[2] = bajo; v[3] = subio; v[4] = tardo; pthread_mutex_unlock(&mx); }
