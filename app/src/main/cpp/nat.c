/* SPDX-License-Identifier: GPL-2.0-only */
#include "nat.h"
#include <pthread.h>
#include <string.h>

typedef uint8_t u8;
/* Un renglon por puerto prestado: al puerto NAT_DESDE + i le toca el renglon i */
static struct ent { uint32_t ip, casa, dns; uint16_t puerto; u8 proto; bool acaba; int64_t visto; int16_t sigue; } t[NAT_CUANTOS];
static int16_t cab[2048]; static int ultimo; static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER;

static unsigned b16(const u8 *p) { return (unsigned)p[0] << 8 | p[1]; }
static void w16(u8 *p, unsigned v) { p[0] = (u8)(v >> 8); p[1] = (u8)v; }
static unsigned cajon(int proto, uint32_t ip, unsigned puerto) { return ((ip * 2654435761u >> 16) ^ puerto * 31u ^ (unsigned)proto) & 2047; }
/* La suma se corrige con lo que cambio, sin recorrer todo el paquete (RFC 1624) */
static void corrige(u8 *s, const u8 *viejo, const u8 *nuevo, size_t n) {
    uint32_t x = ~b16(s) & 0xffff; for (size_t i = 0; i < n; i += 2) x += (~b16(viejo + i) & 0xffff) + b16(nuevo + i);
    while (x >> 16) x = (x & 0xffff) + (x >> 16);
    w16(s, ~x & 0xffff);
}
static void pone(u8 *donde, const void *v, size_t n, u8 *s1, u8 *s2) { u8 a[4]; memcpy(a, donde, n); if (s1) corrige(s1, a, v, n); if (s2) corrige(s2, a, v, n); memcpy(donde, v, n); }
/* Donde va la suma de TCP, UDP o ICMP; null si no lleva */
static u8 *suma_de(u8 *q, int proto) { if (proto == 6) return q + 16; if (proto == 17) return b16(q + 6) ? q + 6 : NULL; return q + 2; }
static size_t cabe(int proto) { return proto == 6 ? 20 : 8; }
static int64_t dura(const struct ent *e) { return e->acaba ? 15000 : e->proto == 6 ? 1800000 : e->proto == 17 ? (e->dns ? 20000 : 180000) : 30000; }
static void suelta(int i) {
    if (!t[i].ip) return;
    int16_t *q = &cab[cajon(t[i].proto, t[i].ip, t[i].puerto)]; while (*q && *q != i + 1) q = &t[*q - 1].sigue;
    if (*q) *q = t[i].sigue;
    memset(&t[i], 0, sizeof t[i]);
}
static int busca(int proto, uint32_t ip, unsigned puerto) { for (int i = cab[cajon(proto, ip, puerto)]; i; i = t[i - 1].sigue) if (t[i - 1].ip == ip && t[i - 1].puerto == puerto && t[i - 1].proto == proto) return i - 1; return -1; }
static int nuevo(int proto, uint32_t ip, unsigned puerto, int64_t ahora) {
    int peor = -1; for (int k = 0; k < NAT_CUANTOS; k++) {
        int i = (ultimo + 1 + k) % NAT_CUANTOS; if (!t[i].ip || ahora - t[i].visto > dura(&t[i])) { peor = i; break; }
        if (peor < 0 || t[i].visto < t[peor].visto) peor = i;
    }
    suelta(peor); ultimo = peor; unsigned c = cajon(proto, ip, puerto); t[peor] = (struct ent){.ip = ip, .puerto = (uint16_t)puerto, .proto = (u8)proto, .visto = ahora, .sigue = cab[c]}; cab[c] = (int16_t)(peor + 1); return peor;
}
void nat_limpia(void) { pthread_mutex_lock(&mx); memset(t, 0, sizeof t); memset(cab, 0, sizeof cab); ultimo = 0; pthread_mutex_unlock(&mx); }

/* Un TCP que ofrece pedazos mas grandes de lo que cabe por el router se queda trabado: se le baja desde el saludo */
static void ajusta_mss(u8 *q, size_t n, int mtu) {
    if (!(q[13] & 2)) return;
    size_t h = (size_t)(q[12] >> 4) * 4; if (h > n) return;
    for (size_t i = 20; i + 1 < h && q[i]; ) { if (q[i] == 1) { i++; continue; } size_t l = q[i + 1]; if (l < 2 || i + l > h) return;
        if (q[i] == 2 && l == 4) { unsigned tope = (unsigned)mtu - 40; if (b16(q + i + 2) > tope) { u8 v[2]; w16(v, tope); if (i & 1) { b16(q); u8 a[4] = {q[i + 1], q[i + 2], q[i + 3], i + 4 < h ? q[i + 4] : 0}, z[4]; memcpy(z, a, 4); z[1] = v[0]; z[2] = v[1]; corrige(q + 16, a, z, 4); q[i + 2] = v[0]; q[i + 3] = v[1]; } else pone(q + i + 2, v, 2, q + 16, NULL); } return; }
        i += l; }
}
static bool entero(const u8 *p, size_t n, size_t *h) { if (n < 28 || p[0] >> 4 != 4) return false; *h = (size_t)(p[0] & 15) * 4; return *h >= 20 && b16(p + 2) <= n && !(b16(p + 6) & 0x3fff) && (p[9] == 1 || p[9] == 6 || p[9] == 17) && n >= *h + cabe(p[9]); }

bool nat_sale(u8 *p, size_t n, uint32_t yo, uint32_t casa, uint32_t dns, int mtu, int64_t ahora) {
    size_t h; if (!entero(p, n, &h) || p[8] < 2) return false;
    u8 *q = p + h; int pr = p[9]; if (pr == 1 && q[0] != 8) return false;
    uint32_t src, dst; memcpy(&src, p + 12, 4); memcpy(&dst, p + 16, 4); u8 *s = suma_de(q, pr); bool pregunta = dst == casa; if (pregunta && (pr == 1 || b16(q + 2) != 53 || !dns)) return false;
    unsigned puerto = b16(pr == 1 ? q + 4 : q); pthread_mutex_lock(&mx); int i = busca(pr, src, puerto); if (i < 0) i = nuevo(pr, src, puerto, ahora);
    t[i].visto = ahora; if (pregunta) { t[i].casa = casa; t[i].dns = dns; } if (pr == 6) { if (q[13] & 2) t[i].acaba = false; else if (q[13] & 5) t[i].acaba = true; } pthread_mutex_unlock(&mx);
    u8 v[2]; w16(v, (unsigned)(NAT_DESDE + i)); if (pr == 6) ajusta_mss(q, n - h, mtu);
    pone(pr == 1 ? q + 4 : q, v, 2, s, NULL); pone(p + 12, &yo, 4, p + 10, pr == 1 ? NULL : s); if (pregunta) pone(p + 16, &dns, 4, p + 10, pr == 1 ? NULL : s);
    u8 tt[2] = {(u8)(p[8] - 1), p[9]}; pone(p + 8, tt, 2, p + 10, NULL); return true;
}
/* Un aviso de la red (no cabe, no se llega...) trae adentro el principio del paquete que lo causo */
static bool aviso(u8 *p, size_t h, size_t n) {
    u8 *q = p + h, *d = q + 8; if (n < h + 8 + 28 || d[0] >> 4 != 4) return false;
    size_t dh = (size_t)(d[0] & 15) * 4; if (dh < 20 || n < h + 8 + dh + 8 || (d[9] != 6 && d[9] != 17 && d[9] != 1)) return false;
    u8 *pt = d + dh + (d[9] == 1 ? 4 : 0); int i = (int)b16(pt) - NAT_DESDE; if (i < 0 || i >= NAT_CUANTOS) return false;
    pthread_mutex_lock(&mx); struct ent e = t[i]; pthread_mutex_unlock(&mx); if (!e.ip || e.proto != d[9]) return false;
    u8 v[2]; w16(v, e.puerto); pone(pt, v, 2, q + 2, NULL); u8 cs[2]; memcpy(cs, d + 10, 2); pone(d + 12, &e.ip, 4, d + 10, q + 2); corrige(q + 2, cs, d + 10, 2);
    pone(p + 16, &e.ip, 4, p + 10, NULL); return true;
}
bool nat_entra(u8 *p, size_t n, int64_t ahora) {
    size_t h; if (!entero(p, n, &h)) return false;
    u8 *q = p + h; int pr = p[9]; if (pr == 1 && (q[0] == 3 || q[0] == 11 || q[0] == 12)) return aviso(p, h, b16(p + 2));
    if (pr == 1 && q[0]) return false;
    u8 *pt = pr == 1 ? q + 4 : q + 2; int i = (int)b16(pt) - NAT_DESDE; if (i < 0 || i >= NAT_CUANTOS) return false;
    pthread_mutex_lock(&mx); bool si = t[i].ip && t[i].proto == pr; if (si) { t[i].visto = ahora; if (pr == 6 && q[13] & 5) t[i].acaba = true; } struct ent e = t[i]; pthread_mutex_unlock(&mx); if (!si) return false;
    u8 v[2], *s = suma_de(q, pr); uint32_t src; memcpy(&src, p + 12, 4); w16(v, e.puerto); pone(pt, v, 2, s, NULL); pone(p + 16, &e.ip, 4, p + 10, pr == 1 ? NULL : s);
    if (e.dns && src == e.dns && pr != 1 && b16(q) == 53) pone(p + 12, &e.casa, 4, p + 10, s);
    if (pr == 6) ajusta_mss(q, n - h, 1500);
    return true;
}
