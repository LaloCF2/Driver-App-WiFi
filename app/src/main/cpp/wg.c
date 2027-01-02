/* WireGuard, solo del lado que saluda. Las apps siguen viendo la direccion del adaptador: aqui se cambia por la que da la VPN y de regreso,
 * asi se puede cambiar de servidor sin rehacer nada.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "wg.h"
#include "noise.h"
#include <arpa/inet.h>
#include <poll.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/random.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
typedef uint8_t u8; typedef uint32_t u32; typedef uint64_t u64;
enum { RENUEVA = 120000, MUERE = 180000, REINTENTA = 5000, CALLADO = 15000, PUERTO_SONDA = 1053, PUERTO_AIRE = 1054, VENTANA = 2048 };
struct sesion { bool hay; u32 mio, suyo; u8 manda[32], recibe[32]; u64 n; int64_t nace; u64 tope; u64 vistos[VENTANA / 64]; };
struct tunel {
    pthread_mutex_t mx; bool on, solo; int fd, fd2; struct wg_conf k; struct sesion ses[2];       /* 0: la de ahora; 1: la anterior, solo para lo que venia en camino. fd: el socket, si va por el telefono. fd2: el del telefono cuando se manda lo mismo por los dos */
    struct { bool va; u32 mio; u8 e[32], c[32], h[32]; int64_t t; int veces; } sal;
    u8 publica[32], h0[32], c0[32], mac1k[32], cookiek[32], cookie[16], ultimo_mac1[16]; int64_t cookie_t;
    uint16_t puerto, ident; uint32_t casa; int64_t pide_t, oyo, sin_resp, mando, tardo, bajo, subio, listo_t, sonda_t;
    struct { u8 b[1500]; size_t n; } espera[16]; int n_espera;           /* lo que mandan las apps mientras se saluda */
    struct { uint16_t p; uint32_t de; } pregunta[256];                   /* a que DNS creia la app que le preguntaba */
};
static struct wg_ops op; static struct tunel tu[WG_TUNELES] = {[0 ... WG_TUNELES - 1] = {.mx = PTHREAD_MUTEX_INITIALIZER, .fd = -1, .fd2 = -1}};
static pthread_mutex_t gx = PTHREAD_MUTEX_INITIALIZER; static bool hilo; static volatile int via; static struct { int fd; struct tunel *T; int64_t hasta; } adios[24]; static int n_adios, despierta = -1;       /* sockets que ya no mandan: se oyen un poco mas, por lo que venia en camino */
static volatile int64_t aire_oyo;
enum { ECO_ID = 0x5744 }; static struct { volatile int64_t t; volatile int ms10; } eco[32];        /* pings por un tunel, para comparar caminos */
static volatile int doble; static volatile int64_t por_tel, llego[2], dobles;      /* bytes por el telefono; paquetes que llegaron por cada lado mandando doble */
static volatile int p_afuera, p_udp, p_tcp; static uint32_t fuera[64]; static int n_fuera; static int64_t tocan; static struct { uint32_t ip; uint16_t p; u8 proto; int64_t nace, t, entra, sale; } gente[256];      /* los que entran por el puerto abierto. Con gx */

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
static void arregla(u8 *p, size_t n, u32 d, bool dir) {     /* d: lo que cambio, en complemento a uno */
    size_t h = (size_t)(p[0] & 15) * 4; if (dir) { u32 c = 0xffff - pliega((0xffff - b16(p + 10)) + d); p[10] = (u8)(c >> 8); p[11] = (u8)c; } if ((p[6] & 0x1f) || p[7]) return;
    size_t o = p[9] == 6 ? 16 : p[9] == 17 ? 6 : 0; if (!o || n < h + o + 2 || (p[9] == 17 && !b16(p + h + o))) return;
    u32 c = 0xffff - pliega((0xffff - b16(p + h + o)) + d); if (p[9] == 17 && !c) c = 0xffff; p[h + o] = (u8)(c >> 8); p[h + o + 1] = (u8)c;
}
void ip_cambia(u8 *p, size_t n, int donde, uint32_t nueva) { u8 v[4]; memcpy(v, p + donde, 4); u32 d = 0; for (int i = 0; i < 4; i += 2) d += 0xffff - b16(v + i); memcpy(p + donde, &nueva, 4); arregla(p, n, d + junta(p + donde, 4), true); }
void ip_puerto(u8 *p, size_t n, int donde, unsigned nuevo) { size_t h = (size_t)(p[0] & 15) * 4; if ((p[6] & 0x1f) || p[7] || n < h + 8 || (p[9] != 6 && p[9] != 17)) return; u32 d = 0xffff - b16(p + h + donde); p[h + donde] = (u8)(nuevo >> 8); p[h + donde + 1] = (u8)nuevo; arregla(p, n, d + nuevo, false); }
/* Cabeceras IP y UDP en los 28 bytes libres que b trae delante */
static void arma(u8 *b, size_t n, uint32_t de, uint32_t a, unsigned p, unsigned q, uint16_t id) {
    size_t t = 28 + n; memset(b, 0, 28); b[0] = 0x45; b[2] = (u8)(t >> 8); b[3] = (u8)t; b[4] = (u8)(id >> 8); b[5] = (u8)id; b[8] = 64; b[9] = 17; memcpy(b + 12, &de, 4); memcpy(b + 16, &a, 4);
    u32 c = 0xffff - pliega(junta(b, 20)); b[10] = (u8)(c >> 8); b[11] = (u8)c; b[20] = (u8)(p >> 8); b[21] = (u8)p; b[22] = (u8)(q >> 8); b[23] = (u8)q; size_t u = 8 + n; b[24] = (u8)(u >> 8); b[25] = (u8)u;
    u32 s = 17 + (u32)u + junta(b + 12, 8) + junta(b + 20, u); s = 0xffff - pliega(s); if (!s) s = 0xffff; b[26] = (u8)(s >> 8); b[27] = (u8)s;
}
/* Una pregunta de DNS: lo unico que cualquier red y cualquier VPN contestan siempre. Regresa cuanto mide con cabeceras */
static size_t pregunta_dns(u8 b[28 + 29], uint32_t de, uint32_t a, unsigned p, uint16_t id) {
    static const u8 Q[29] = "\0\0\1\0\0\1\0\0\0\0\0\0\7example\3com\0\0\1\0"; memcpy(b + 28, Q, 29); b[28] = (u8)(id >> 8); b[29] = (u8)id; b[56] = 1; arma(b, 29, de, a, p, 53, id); return 57;
}
/* Envuelve un mensaje para el servidor. b trae 28 bytes libres delante */
enum { NADIE = -1, AIRE = -2 };     /* el segundo camino: ninguno, el adaptador, o un socket del telefono */
static void envia(u8 *b, size_t n, const struct wg_conf *q, uint32_t yo, uint16_t p, uint16_t id, int fd, int otro) {
    /* El mismo paquete, con el mismo numero, por los dos lados: el servidor se queda con el que llegue primero, tira el otro por repetido y contesta por donde llego */
    if (otro >= 0 || fd >= 0) { ssize_t r = send(otro >= 0 ? otro : fd, b + 28, n, MSG_NOSIGNAL | MSG_DONTWAIT); if (r > 0) __atomic_add_fetch(&por_tel, r + 28, __ATOMIC_RELAXED); if (fd >= 0 && otro != AIRE) return; }
    if (!yo) return;
    arma(b, n, yo, q->server, p, q->port, id); op.sale(b, 28 + n);
}
static int64_t micro(void) { struct timespec t; clock_gettime(CLOCK_BOOTTIME, &t); return t.tv_sec * 1000000LL + t.tv_nsec / 1000; }
/* Respuesta a uno de esos pings */
static bool es_eco(const u8 *p, size_t n) {
    size_t h = (size_t)(p[0] & 15) * 4; if (p[9] != 1 || (p[6] & 0x3f) || p[7] || n < h + 8 || p[h] || b16(p + h + 4) != ECO_ID) return false;
    unsigned k = b16(p + h + 6) & 31; int64_t t = eco[k].t; if (t && eco[k].ms10 < 0) { int64_t d = (micro() - t) / 100; eco[k].ms10 = d > 60000 ? 60000 : (int)d; } return true;
}
/* La direccion del adaptador; por el telefono no hace falta */
static bool hay_ip(const struct tunel *T, struct drv_ip *y) { memset(y, 0, sizeof *y); bool si = op.mi_ip(y) && y->ip; if (T->fd >= 0) { if (!si) y->ip = 0; return true; } return si; }
static bool de_casa(struct drv_ip *y) { memset(y, 0, sizeof *y); return (op.casa ? op.casa(y) : op.mi_ip(y)) && y->ip; }
/* con mx. Arma el saludo y lo manda */
static void saluda(struct tunel *T, int64_t t) {
    struct drv_ip y; if (!hay_ip(T, &y)) return;
    u8 m[28 + 148], *b = m + 28, pub[32], d[32], key[32]; memset(m, 0, sizeof m); azar(T->sal.e, 32); azar(&T->sal.mio, 4); static const u8 nueve[32] = {9};
    x25519(pub, T->sal.e, nueve); b[0] = 1; w32(b + 4, T->sal.mio); memcpy(b + 8, pub, 32); kdf(T->c0, pub, 32, T->sal.c, NULL, NULL); blake2s2(T->sal.h, T->h0, 32, pub, 32);
    x25519(d, T->sal.e, T->k.pub); kdf(T->sal.c, d, 32, T->sal.c, key, NULL); sella(b + 40, key, 0, T->sal.h, 32, T->publica, 32); blake2s2(T->sal.h, T->sal.h, 32, b + 40, 48);
    x25519(d, T->k.priv, T->k.pub); kdf(T->sal.c, d, 32, T->sal.c, key, NULL); struct timespec z; clock_gettime(CLOCK_REALTIME, &z); u64 s = 0x400000000000000aULL + (u64)z.tv_sec; u8 ts[12]; for (int i = 0; i < 8; i++) ts[i] = (u8)(s >> (56 - 8 * i)); for (int i = 0; i < 4; i++) ts[8 + i] = (u8)((u32)z.tv_nsec >> (24 - 8 * i));
    sella(b + 88, key, 0, T->sal.h, 32, ts, 12); blake2s2(T->sal.h, T->sal.h, 32, b + 88, 28); blake2s(b + 116, 16, T->mac1k, 32, b, 116); memcpy(T->ultimo_mac1, b + 116, 16); if (T->cookie_t && t - T->cookie_t < 115000) blake2s(b + 132, 16, T->cookie, 16, b, 132);
    memset(d, 0, 32); memset(key, 0, 32); T->sal.va = true; T->sal.t = t; T->sal.veces++; envia(m, 148, &T->k, y.ip, T->puerto, T->ident++, T->fd, NADIE);
}
/* Tiene llave, pero el servidor ya no contesta ni los saludos. La llave dura tres minutos: no se esperan */
static bool perdido(const struct tunel *T, int64_t t) { return T->sal.va && T->sal.veces > 3 && t - T->oyo > CALLADO; }
/* con mx. Escoge la llave y el numero para un paquete; false: todavia no hay */
/* [dato]: se espera respuesta. Un pulso vacio nadie lo contesta */
static bool toma(struct tunel *T, struct sesion *s, int64_t t, bool dato) { if (!T->ses[0].hay || t - T->ses[0].nace > MUERE || perdido(T, t)) return false; *s = T->ses[0]; T->ses[0].n++; T->mando = t; if (dato && !T->sin_resp) T->sin_resp = t; if (t - T->ses[0].nace > RENUEVA && !T->sal.va) { T->sal.veces = 0; T->pide_t = t; saluda(T, t); } return true; }
static void cifra(const struct sesion *s, const struct wg_conf *q, const u8 *p, size_t n, uint32_t yo, uint16_t pto, uint16_t id, int fd, int otro) {
    u8 m[28 + 16 + 2048 + 32], claro[2064]; size_t g = (n + 15) & ~(size_t)15; if (g > 2048) return;
    if (n) memcpy(claro, p, n);
    memset(claro + n, 0, g - n); u8 *b = m + 28; memset(b, 0, 16); b[0] = 4; w32(b + 4, s->suyo); w32(b + 8, (u32)s->n); w32(b + 12, (u32)(s->n >> 32)); sella(b + 16, s->manda, s->n, NULL, 0, claro, g); envia(m, 16 + g + 16, q, yo, pto, id, fd, otro);
}
/* La red de la casa. Sin adaptador no se sabe cual es, y cuenta cualquiera de las privadas */
static bool cerca(const struct tunel *T, const u8 *p, const struct drv_ip *y) {
    uint32_t d; memcpy(&d, p + 16, 4); if (d == T->k.dns) return false;
    const u8 *a = p + 16; if (a[0] >= 224 || a[0] == 127 || (a[0] == 169 && a[1] == 254)) return true;
    if (y->prefix >= 32) return a[0] == 10 || (a[0] == 192 && a[1] == 168) || (a[0] == 172 && (a[1] & 0xf0) == 16);
    uint32_t m = htonl(y->prefix ? 0xffffffffu << (32 - y->prefix) : 0); return (d & m) == (y->ip & m);
}
/* ---- el puerto abierto ---- */
static int gente_de(const u8 *p, int dir, unsigned pto, bool pon, int64_t t, size_t n) {
    uint32_t ip; memcpy(&ip, p + dir, 4); pthread_mutex_lock(&gx); int r = -1, v = 0; for (int i = 0; i < 256; i++) { if (gente[i].ip == ip && gente[i].p == pto && gente[i].proto == p[9]) { r = i; break; } if (gente[i].t < gente[v].t) v = i; }
    if (r < 0 && pon) { r = v; gente[r].ip = ip; gente[r].p = (uint16_t)pto; gente[r].proto = p[9]; gente[r].nace = t; gente[r].entra = gente[r].sale = 0; } if (r >= 0) { if (t - gente[r].t > 600000) gente[r].nace = t; gente[r].t = t; if (pon) gente[r].entra += (int64_t)n; else gente[r].sale += (int64_t)n; } pthread_mutex_unlock(&gx); return r;
}
static bool con_puertos(const u8 *p, size_t n) { return (p[9] == 6 || p[9] == 17) && !(p[6] & 0x1f) && !p[7] && n >= (size_t)(p[0] & 15) * 4 + 8; }
static bool no_pasa(const u8 *ip) { uint32_t v; memcpy(&v, ip, 4); bool r = false; pthread_mutex_lock(&gx); for (int i = 0; i < n_fuera && !r; i++) r = fuera[i] == v; if (r) tocan++; pthread_mutex_unlock(&gx); return r; }
void wg_puerta(int publico, int udp, int tcp) { p_udp = udp; p_tcp = tcp; p_afuera = publico; }
void wg_fuera(const uint32_t *ip, int n) { pthread_mutex_lock(&gx); n_fuera = n > 64 ? 64 : n; memcpy(fuera, ip, (size_t)n_fuera * 4); for (int i = 0; i < 256; i++) for (int k = 0; k < n_fuera; k++) if (gente[i].ip == fuera[k]) memset(&gente[i], 0, sizeof gente[i]); pthread_mutex_unlock(&gx); }
size_t wg_visitas(char *b, size_t n) {
    size_t z = 0; int64_t t = ahora(); pthread_mutex_lock(&gx); z += (size_t)snprintf(b, n, "%lld\n", (long long)tocan);
    for (int i = 0; i < 256 && z + 96 < n; i++) if (gente[i].ip && t - gente[i].t < 600000) { u8 a[4]; memcpy(a, &gente[i].ip, 4); z += (size_t)snprintf(b + z, n - z, "%d.%d.%d.%d|%d|%d|%lld|%lld|%lld|%lld\n", a[0], a[1], a[2], a[3], gente[i].proto, gente[i].p, (long long)((t - gente[i].nace) / 1000), (long long)((t - gente[i].t) / 1000), (long long)gente[i].entra, (long long)gente[i].sale); }
    pthread_mutex_unlock(&gx); return z;
}
int wg_visitantes(void) { int n = 0; int64_t t = ahora(); pthread_mutex_lock(&gx); for (int i = 0; i < 256; i++) n += gente[i].ip && gente[i].t && t - gente[i].t < 60000; pthread_mutex_unlock(&gx); return n; }

bool wg_sale(int cual, const u8 *p, size_t n) {
    if (cual < 0 || cual >= WG_TUNELES) return false;
    struct tunel *T = &tu[cual]; if (!T->on) return false;
    struct drv_ip y, c; if (n < 20 || p[0] >> 4 != 4) return p[0] >> 4 == 6; if (n > 1500 || !de_casa(&c)) return false;
    u8 b[1504]; pthread_mutex_lock(&T->mx); size_t h = (size_t)(p[0] & 15) * 4; bool puertos = con_puertos(p, n), nombres = puertos && p[9] == 17 && b16(p + h + 2) == 53 && (cual || c.prefix >= 32);
    if (!T->on || (!nombres && cerca(T, p, &c)) || !memcmp(p + 16, &T->k.server, 4)) { pthread_mutex_unlock(&T->mx); return false; }
    bool hay = hay_ip(T, &y); if (!hay && !T->solo) { pthread_mutex_unlock(&T->mx); return false; }
    int64_t t = ahora(); struct sesion s; struct wg_conf q = T->k; memcpy(b, p, n); T->casa = c.ip; ip_cambia(b, n, 12, T->k.ip);
    if (nombres) { unsigned a = b16(p + h); uint32_t d; memcpy(&d, p + 16, 4); T->pregunta[a & 255].p = (uint16_t)a; T->pregunta[a & 255].de = d; ip_cambia(b, n, 16, T->k.dns); }        /* cada tunel tiene su propio DNS */
    if (!cual && p_afuera && puertos && (int)b16(p + h) == (p[9] == 17 ? p_udp : p_tcp) && gente_de(p, 16, b16(p + h + 2), false, t, n) >= 0) ip_puerto(b, n, 0, (unsigned)p_afuera);
    if (!hay || !toma(T, &s, t, true)) {
        bool rapido = T->pide_t && t - T->pide_t < 8000, tira = T->solo || rapido; if (tira && T->n_espera < 16) { memcpy(T->espera[T->n_espera].b, b, n); T->espera[T->n_espera++].n = n; } pthread_mutex_unlock(&T->mx); return tira;        /* un momento se espera el saludo; si no llega, sale como siempre */
    }
    uint16_t id = T->ident++; T->subio += (int64_t)n; uint16_t pto = T->puerto; int fd = T->fd, otro = NADIE;
    if (doble && (doble > 1 || (puertos && p[9] == 17 && b16(p + h + 2) != 443)) && (fd < 0 ? T->fd2 >= 0 : y.ip != 0)) { otro = fd < 0 ? T->fd2 : AIRE; __atomic_add_fetch(&dobles, 1, __ATOMIC_RELAXED); }        /* 443 en UDP es lo pesado de las paginas: no corre prisa */
    pthread_mutex_unlock(&T->mx); cifra(&s, &q, b, n, y.ip, pto, id, fd, otro); return true;
}
static void contesta(struct tunel *T, const u8 *b, size_t n, int64_t t) {       /* con mx */
    if (n != 92 || !T->sal.va || r32(b + 8) != T->sal.mio) return;
    u8 m[16], c[32], h[32], d[32], tau[32], key[32], nada[1]; blake2s(m, 16, (blake2s2(key, (const u8 *)"mac1----", 8, T->publica, 32), key), 32, b, 60); if (memcmp(m, b + 60, 16)) return;
    kdf(T->sal.c, b + 12, 32, c, NULL, NULL); blake2s2(h, T->sal.h, 32, b + 12, 32); x25519(d, T->sal.e, b + 12); kdf(c, d, 32, c, NULL, NULL); x25519(d, T->k.priv, b + 12); kdf(c, d, 32, c, NULL, NULL); kdf(c, T->k.psk, 32, c, tau, key); blake2s2(h, h, 32, tau, 32);
    if (!abre_sello(nada, key, 0, h, 32, b + 44, 16)) return;
    T->ses[1] = T->ses[0]; struct sesion *s = &T->ses[0]; memset(s, 0, sizeof *s); s->hay = true; s->mio = T->sal.mio; s->suyo = r32(b + 4); s->nace = t; kdf(c, NULL, 0, s->manda, s->recibe, NULL); if (!T->listo_t) T->listo_t = t; T->tardo = t - T->sal.t; T->oyo = t; T->sin_resp = 0; T->sal.va = false; T->sal.veces = 0; memset(T->sal.e, 0, 32); memset(c, 0, 32); memset(d, 0, 32);
}
static bool nuevo(struct sesion *s, u64 c) { if (c + VENTANA < s->tope) return false; if (c >= s->tope) { u64 a = s->tope, z = c + 1; if (z - a >= VENTANA) memset(s->vistos, 0, sizeof s->vistos); else for (u64 i = a; i < z; i++) s->vistos[i / 64 % (VENTANA / 64)] &= ~(1ULL << (i & 63)); s->tope = z; } u64 *w = &s->vistos[c / 64 % (VENTANA / 64)], b = 1ULL << (c & 63); if (*w & b) return false; *w |= b; return true; }
/* Un mensaje del servidor, haya llegado por donde haya llegado */
static void recibe(struct tunel *T, const u8 *b, size_t n) {
    if (n < 16) return;
    int64_t t = ahora(); pthread_mutex_lock(&T->mx); if (!T->on) { pthread_mutex_unlock(&T->mx); return; }
    if (b[0] == 2) {
        contesta(T, b, n, t); struct { u8 b[1500]; size_t n; } v[16]; int c = 0; struct sesion s[16]; struct wg_conf q = T->k; struct drv_ip y; uint16_t id = T->ident; int fd = T->fd; bool va = !T->sal.va && T->ses[0].hay && hay_ip(T, &y);
        if (va) { while (c < T->n_espera && toma(T, &s[c], t, true)) { memcpy(v[c].b, T->espera[c].b, T->espera[c].n); v[c].n = T->espera[c].n; c++; } T->n_espera = 0; if (!c && toma(T, &s[0], t, false)) { v[0].n = 0; c = 1; } T->ident = (uint16_t)(id + c); } uint16_t pto = T->puerto; pthread_mutex_unlock(&T->mx);
        for (int i = 0; i < c; i++) cifra(&s[i], &q, v[i].b, v[i].n, y.ip, pto, id++, fd, NADIE);
        return;
    }
    if (b[0] == 3 && n == 64 && T->sal.va && r32(b + 4) == T->sal.mio) { u8 x[16]; if (abre_xsello(x, T->cookiek, b + 8, T->ultimo_mac1, 16, b + 32, 32)) { memcpy(T->cookie, x, 16); T->cookie_t = t; T->sal.t = t - REINTENTA + 300; } pthread_mutex_unlock(&T->mx); return; }
    if (b[0] != 4 || n < 32) { pthread_mutex_unlock(&T->mx); return; }
    struct sesion *s = NULL; for (int i = 0; i < 2; i++) if (T->ses[i].hay && T->ses[i].mio == r32(b + 4) && t - T->ses[i].nace < MUERE) s = &T->ses[i];
    if (!s) { pthread_mutex_unlock(&T->mx); return; }
    u8 key[32]; memcpy(key, s->recibe, 32); u32 cual = s->mio; pthread_mutex_unlock(&T->mx); u64 c = r32(b + 8) | (u64)r32(b + 12) << 32; u8 o[2048]; if (n - 32 > sizeof o || !abre_sello(o, key, c, NULL, 0, b + 16, n - 16)) return;
    struct drv_ip z; uint32_t yo = de_casa(&z) ? z.ip : 0;
    pthread_mutex_lock(&T->mx); s = T->ses[0].mio == cual ? &T->ses[0] : T->ses[1].mio == cual ? &T->ses[1] : NULL; bool bien = s && s->hay && nuevo(s, c); if (bien) { T->sin_resp = 0; T->oyo = ahora(); } if (!yo) yo = T->casa; uint32_t suya = T->k.ip; size_t l = n - 32; bool dato = bien && l >= 20 && o[0] >> 4 == 4 && b16(o + 2) >= 20 && b16(o + 2) <= l && (size_t)(o[0] & 15) * 4 <= b16(o + 2) && !memcmp(o + 16, &suya, 4) && yo;
    uint32_t dns = 0; if (dato) { l = b16(o + 2); T->bajo += (int64_t)l; if (es_eco(o, l)) { pthread_mutex_unlock(&T->mx); return; } size_t h = (size_t)(o[0] & 15) * 4; if (con_puertos(o, l) && o[9] == 17 && b16(o + h) == 53 && !memcmp(o + 12, &T->k.dns, 4)) { unsigned a = b16(o + h + 2); if (T->pregunta[a & 255].p == a) dns = T->pregunta[a & 255].de; } } pthread_mutex_unlock(&T->mx);
    if (!dato || (o[9] == 17 && con_puertos(o, l) && b16(o + (size_t)(o[0] & 15) * 4 + 2) == PUERTO_SONDA)) return;
    size_t h = (size_t)(o[0] & 15) * 4; if (T == tu && p_afuera && con_puertos(o, l)) { int a = (int)b16(o + h + 2); if (a == p_afuera) { int d = o[9] == 17 ? p_udp : p_tcp; if (!d || no_pasa(o + 12)) return; gente_de(o, 12, b16(o + h), true, t, l); ip_puerto(o, l, 2, (unsigned)d); } }
    if (dns) ip_cambia(o, l, 12, dns);
    ip_cambia(o, l, 16, yo); op.entra(o, l);
}
bool wg_entra(const u8 *p, size_t n) {
    if (n >= 28 && p[0] >> 4 == 4 && p[9] == 1 && es_eco(p, n)) return true;
    if (n < 28 || p[9] != 17 || p[0] >> 4 != 4 || (p[6] & 0x3f) || p[7]) return false;
    size_t h = (size_t)(p[0] & 15) * 4, l = b16(p + 2); if (l < n) n = l; if (n < h + 8 + 16) return false;
    if (b16(p + h) == 53 && b16(p + h + 2) == PUERTO_AIRE) { aire_oyo = ahora(); return true; }
    if (doble) __atomic_add_fetch(&llego[0], 1, __ATOMIC_RELAXED);
    for (int i = 0; i < WG_TUNELES; i++) { struct tunel *T = &tu[i]; if (!T->on || b16(p + h + 2) != T->puerto || b16(p + h) != T->k.port || memcmp(p + 12, &T->k.server, 4)) continue; recibe(T, p + h + 8, n - h - 8); return true; }
    return false;
}
static void *late(void *x) {
    (void)x; for (;;) {
        usleep(250000); for (int i = 0; i < WG_TUNELES; i++) {
            struct tunel *T = &tu[i]; if (!T->on) continue;
            pthread_mutex_lock(&T->mx); if (!T->on) { pthread_mutex_unlock(&T->mx); continue; }
            int64_t t = ahora(); bool viva = T->ses[0].hay && t - T->ses[0].nace < MUERE, callado = viva && T->sin_resp && t - T->sin_resp > CALLADO; struct sesion s; struct drv_ip y; bool pulso = false, sonda = false; struct wg_conf q = T->k; uint16_t id = 0, pto = T->puerto; int fd = T->fd;
            if (T->sal.va) { if (t - T->sal.t >= REINTENTA) { if (T->sal.veces > 3) T->puerto = pto = (uint16_t)(20000 + (T->ident * 7919u + (u32)t) % 40000); saluda(T, t); } }       /* otro puerto: hay routers que se quedan pegados con el viejo */
            else if (!viva || callado) { if (callado) T->sin_resp = 0; T->pide_t = viva ? T->pide_t : t; T->sal.veces = 0; saluda(T, t); }
            /* Lo ultimo que se mando sigue sin respuesta. Puede ser que no la llevara, o que ya no llegue nada: se pregunta algo que siempre la lleva */
            else if (T->sin_resp && t - T->sin_resp > 900 && t - T->sonda_t > 600 && hay_ip(T, &y) && toma(T, &s, t, true)) { sonda = true; T->sonda_t = t; id = T->ident++; }
            else if (q.keepalive > 0 && t - T->mando > q.keepalive * 1000LL && hay_ip(T, &y) && toma(T, &s, t, false)) { pulso = true; id = T->ident++; }
            pthread_mutex_unlock(&T->mx); if (sonda) { u8 d[57]; cifra(&s, &q, d, pregunta_dns(d, q.ip, q.dns, PUERTO_SONDA, id), y.ip, pto, id, fd, NADIE); } if (pulso) cifra(&s, &q, NULL, 0, y.ip, pto, id, fd, NADIE);
        }
    }
    return NULL;
}
/* ---- lo cifrado por el internet del telefono ---- */
static void tira(struct tunel *T, int fd) { if (fd < 0) return; pthread_mutex_lock(&gx); if (n_adios < 24) { adios[n_adios].fd = fd; adios[n_adios].T = T; adios[n_adios++].hasta = ahora() + 2500; } else adios[0].hasta = 0; pthread_mutex_unlock(&gx); uint64_t uno = 1; ssize_t r = write(despierta, &uno, 8); (void)r; }        /* lo cierra quien lo esta escuchando */
static void *oye(void *x) {
    (void)x; u8 b[2048]; for (;;) {
        struct pollfd p[2 * WG_TUNELES + 25] = {{despierta, POLLIN, 0}}; struct tunel *de[2 * WG_TUNELES + 25]; int n = 1, van; int64_t t = ahora();
        pthread_mutex_lock(&gx); for (int i = 0; i < n_adios;) if (t >= adios[i].hasta) { close(adios[i].fd); adios[i] = adios[--n_adios]; } else { p[n] = (struct pollfd){adios[i].fd, POLLIN, 0}; de[n++] = adios[i++].T; } van = n_adios; pthread_mutex_unlock(&gx);
        for (int i = 0; i < 2 * WG_TUNELES; i++) { int f = i & 1 ? tu[i / 2].fd2 : tu[i / 2].fd; if (f >= 0) { p[n] = (struct pollfd){f, POLLIN, 0}; de[n++] = &tu[i / 2]; } }
        if (poll(p, (nfds_t)n, van ? 400 : 2000) <= 0) continue;
        if (p[0].revents) { uint64_t v; ssize_t r = read(despierta, &v, 8); (void)r; }
        for (int i = 1; i < n; i++) if (p[i].revents) { ssize_t r; int k = 0; while (k++ < 64 && (r = recv(p[i].fd, b, sizeof b, MSG_DONTWAIT)) > 0) { __atomic_add_fetch(&por_tel, r + 28, __ATOMIC_RELAXED); if (doble) __atomic_add_fetch(&llego[1], 1, __ATOMIC_RELAXED); recibe(de[i], b, (size_t)r); } if (k == 1) { int e; socklen_t l = sizeof e; getsockopt(p[i].fd, SOL_SOCKET, SO_ERROR, &e, &l); usleep(2000); } }
    }
    return NULL;
}
static int socket_de(const struct wg_conf *q) {
    int f = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0); if (f < 0) return -1;
    int v = 2 << 20; setsockopt(f, SOL_SOCKET, SO_RCVBUF, &v, sizeof v); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(q->port), .sin_addr.s_addr = q->server};
    if (!op.prepara || op.prepara(f) || connect(f, (void *)&a, sizeof a)) { close(f); return -1; }
    return f;
}
int wg_camino(int v) {
    int mal = 0; for (int i = 0; i < WG_TUNELES; i++) {
        struct tunel *T = &tu[i]; pthread_mutex_lock(&T->mx); bool on = T->on; struct wg_conf q = T->k; pthread_mutex_unlock(&T->mx); if (!on) continue;
        int f = -1; if (v == WG_TELEFONO && (f = socket_de(&q)) < 0) { mal = -1; continue; }
        pthread_mutex_lock(&T->mx); int vieja = T->fd, v2 = T->fd2; T->fd = f; T->fd2 = -1; T->sin_resp = 0; struct sesion s; struct drv_ip y; uint16_t id = T->ident++, pto = T->puerto; int64_t t = ahora(); bool ya = hay_ip(T, &y) && toma(T, &s, t, true); T->sonda_t = t; if (!ya && T->sal.va) T->sal.t = t - REINTENTA; pthread_mutex_unlock(&T->mx);
        tira(T, vieja); tira(T, v2); if (ya) { u8 d[57]; cifra(&s, &q, d, pregunta_dns(d, q.ip, q.dns, PUERTO_SONDA, id), y.ip, pto, id, f, NADIE); }        /* el servidor sabe ya a donde contestar, y de paso se ve si por aqui llega */
    }
    if (!mal || v == WG_ADAPTADOR) via = v;
    uint64_t uno = 1; ssize_t r = write(despierta, &uno, 8); (void)r; return mal;
}
int wg_va_por(void) { return via; }
/* Un ping por ese tunel, o directo por el adaptador con -1. false: no hay por donde */
bool wg_eco(int cual, uint32_t a, int k) {
    u8 b[60]; memset(b, 0, sizeof b); struct drv_ip y; uint32_t de; struct tunel *T = cual >= 0 && cual < WG_TUNELES ? &tu[cual] : NULL; struct sesion s; struct wg_conf q; uint16_t id = (uint16_t)micro(), pto = 0; int fd = -1; k &= 31; eco[k].ms10 = -1; eco[k].t = 0;
    if (T) { pthread_mutex_lock(&T->mx); bool si = T->on && hay_ip(T, &y) && toma(T, &s, ahora(), true); q = T->k; pto = T->puerto; fd = T->fd; pthread_mutex_unlock(&T->mx); if (!si) return false; de = q.ip; }
    else { memset(&y, 0, sizeof y); if (!op.mi_ip || !op.mi_ip(&y) || !y.ip) return false; de = y.ip; }
    b[0] = 0x45; b[3] = sizeof b; b[4] = (u8)(id >> 8); b[5] = (u8)id; b[8] = 64; b[9] = 1; memcpy(b + 12, &de, 4); memcpy(b + 16, &a, 4); u32 c = 0xffff - pliega(junta(b, 20)); b[10] = (u8)(c >> 8); b[11] = (u8)c;
    b[20] = 8; b[24] = ECO_ID >> 8; b[25] = ECO_ID & 255; b[27] = (u8)k; c = 0xffff - pliega(junta(b + 20, sizeof b - 20)); b[22] = (u8)(c >> 8); b[23] = (u8)c;
    eco[k].t = micro(); if (T) cifra(&s, &q, b, sizeof b, y.ip, pto, id, fd, NADIE); else op.sale(b, sizeof b); return true;
}
int wg_eco_ms10(int k) { return eco[k & 31].t ? eco[k & 31].ms10 : -1; }
/* con [on]: deja listo el socket del telefono de cada tunel para mandar doble. Por el telefono ya esta, y el otro lado es el adaptador */
int wg_doble(int modo) {
    int mal = 0; if (!modo) doble = 0;
    for (int i = 0; i < WG_PRUEBA; i++) {
        struct tunel *T = &tu[i]; pthread_mutex_lock(&T->mx); bool on = T->on && modo && T->fd < 0; struct wg_conf q = T->k; pthread_mutex_unlock(&T->mx);
        int f = on ? socket_de(&q) : -1; if (on && f < 0) mal = -1;
        pthread_mutex_lock(&T->mx); int vieja = T->fd2; T->fd2 = f; pthread_mutex_unlock(&T->mx); tira(T, vieja);
    }
    if (modo && !doble) { llego[0] = llego[1] = dobles = 0; }
    doble = mal ? 0 : modo; uint64_t uno = 1; ssize_t r = write(despierta, &uno, 8); (void)r; return mal;
}
void wg_cuentas(int64_t v[5]) { v[0] = por_tel; v[1] = llego[0]; v[2] = llego[1]; v[3] = dobles; v[4] = doble && (tu[0].fd >= 0 || tu[0].fd2 >= 0) ? doble : 0; }
/* Con la VPN por el telefono: pregunta por el adaptador, sin VPN, si ya hay internet. Regresa hace cuantos ms contesto la ultima vez, o -1 */
int wg_aire(void) { struct drv_ip y; memset(&y, 0, sizeof y); if (!op.mi_ip(&y) || !y.ip) return -1; static uint16_t id; static const u8 uno[4] = {1, 1, 1, 1}; uint32_t a; memcpy(&a, uno, 4); u8 b[57]; id++; op.sale(b, pregunta_dns(b, y.ip, a, PUERTO_AIRE, id)); int64_t o = aire_oyo; return o ? (int)(ahora() - o) : -1; }
int wg_iniciar(const struct wg_ops *o) { op = *o; pthread_mutex_lock(&gx); int r = 0; if (!hilo) { pthread_t h; despierta = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK); r = pthread_create(&h, NULL, late, NULL); if (!r) { pthread_detach(h); hilo = true; if (!pthread_create(&h, NULL, oye, NULL)) pthread_detach(h); } } pthread_mutex_unlock(&gx); return r; }
void wg_publica(const u8 priv[32], u8 pub[32]) { static const u8 nueve[32] = {9}; x25519(pub, priv, nueve); }
void wg_poner(int cual, const struct wg_conf *q, bool s) {
    if (cual < 0 || cual >= WG_TUNELES) return;
    static const char NOM[] = "Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s", ID[] = "WireGuard v1 zx2c4 Jason@zx2c4.com"; struct tunel *T = &tu[cual]; int f = q && via == WG_TELEFONO ? socket_de(q) : -1; pthread_mutex_lock(&T->mx);
    int vieja = T->fd, v2 = T->fd2; T->fd = f; T->fd2 = -1; T->on = false; memset(T->ses, 0, sizeof T->ses); memset(&T->sal, 0, sizeof T->sal); memset(T->pregunta, 0, sizeof T->pregunta); T->n_espera = 0; T->cookie_t = 0; T->bajo = T->subio = T->listo_t = T->tardo = 0; T->pide_t = 0; T->solo = s; if (!q) { memset(&T->k, 0, sizeof T->k); pthread_mutex_unlock(&T->mx); tira(T, vieja); tira(T, v2); return; }
    T->k = *q; wg_publica(T->k.priv, T->publica); blake2s(T->c0, 32, NULL, 0, (const u8 *)NOM, sizeof NOM - 1); blake2s2(T->h0, T->c0, 32, (const u8 *)ID, sizeof ID - 1); blake2s2(T->h0, T->h0, 32, T->k.pub, 32); blake2s2(T->mac1k, (const u8 *)"mac1----", 8, T->k.pub, 32); blake2s2(T->cookiek, (const u8 *)"cookie--", 8, T->k.pub, 32);
    uint16_t z; azar(&z, 2); T->puerto = (uint16_t)(20000 + z % 40000); azar(&T->ident, 2); int64_t t = ahora(); T->sin_resp = 0; T->mando = T->pide_t = T->oyo = t; T->on = true; saluda(T, t); pthread_mutex_unlock(&T->mx); tira(T, vieja); tira(T, v2); if (f >= 0) { uint64_t uno = 1; ssize_t r = write(despierta, &uno, 8); (void)r; }
}
void wg_estado(int cual, int64_t v[6]) { memset(v, 0, 6 * sizeof *v); if (cual < 0 || cual >= WG_TUNELES) return; struct tunel *T = &tu[cual]; pthread_mutex_lock(&T->mx); int64_t t = ahora(); bool viva = T->on && T->ses[0].hay && t - T->ses[0].nace < MUERE && !perdido(T, t); v[0] = !T->on ? WG_NADA : viva ? WG_LISTO : WG_SALUDA; v[1] = viva ? (t - T->ses[0].nace) / 1000 : -1; v[2] = T->bajo; v[3] = T->subio; v[4] = T->tardo; v[5] = T->on && T->sin_resp ? t - T->sin_resp : 0; pthread_mutex_unlock(&T->mx); }
