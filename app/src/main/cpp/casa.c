/* SPDX-License-Identifier: GPL-2.0-only */
#include "casa.h"
#include "wg.h"
#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
enum { EQUIPOS = 60, IDAS = 1024 };
static struct { char s[64]; uint32_t ip; uint16_t puerto; } eq[EQUIPOS]; static volatile int n_eq; static bool inventa = true; static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER;
static struct { uint32_t ip; uint16_t aqui, alla, pedido; uint8_t proto, cual; } ida[IDAS];     /* alla: el puerto de verdad; pedido: el que escribio la app */
static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static unsigned cajon(uint32_t ip, unsigned a, unsigned b, unsigned pr) { return ((ip ^ (a << 16 | b) ^ pr * 77u) * 2654435761u) >> 22; }
void casa_nombres(const char *t) {
    pthread_mutex_lock(&mx); int k = 0; while (t && *t && k < EQUIPOS) {
        const char *f = strchr(t, '\n'); size_t l = f ? (size_t)(f - t) : strlen(t); char x[128]; if (l < sizeof x) { memcpy(x, t, l); x[l] = 0; char *a = strchr(x, '|'), *b = a ? strchr(a + 1, '|') : NULL; struct in_addr i; if (a) *a = 0; if (b) *b = 0; if (a && a - x > 0 && a - x < 64 && inet_aton(a + 1, &i)) { snprintf(eq[k].s, sizeof eq[k].s, "%.63s", x); eq[k].ip = i.s_addr; eq[k].puerto = (uint16_t)(b ? atoi(b + 1) : 0); k++; } }
        t = f ? f + 1 : NULL;
    }
    n_eq = k; pthread_mutex_unlock(&mx);
}
void casa_virtual(bool si) { inventa = si; }
uint32_t casa_busca(const char *s) {
    if (!n_eq) return 0;
    uint32_t r = 0; pthread_mutex_lock(&mx); for (int i = 0; i < n_eq && !r; i++) if (!strcasecmp(eq[i].s, s)) r = !inventa || (ntohl(eq[i].ip) >> 24) == 127 ? eq[i].ip : htonl(0xC6123500u + (uint32_t)i + 1); pthread_mutex_unlock(&mx); return r;
}
bool casa_es(const uint8_t *p) { return n_eq && p[0] >> 4 == 4 && p[16] == 198 && p[17] == 18 && p[18] == 53; }
bool casa_sale(uint8_t *p, size_t n) {
    if (n < 20 || !casa_es(p)) return false;
    int i = p[19] - 1; pthread_mutex_lock(&mx); if (i < 0 || i >= n_eq) { pthread_mutex_unlock(&mx); return false; }
    uint32_t ip = eq[i].ip; size_t h = (size_t)(p[0] & 15) * 4; bool pu = (p[9] == 6 || p[9] == 17) && !(p[6] & 0x1f) && !p[7] && n >= h + 8; unsigned a = pu ? r16(p + h) : 0, pide = pu ? r16(p + h + 2) : 0, va = pide == 80 && eq[i].puerto ? eq[i].puerto : pide, c = cajon(ip, a, va, p[9]);
    ida[c].ip = ip; ida[c].aqui = (uint16_t)a; ida[c].alla = (uint16_t)va; ida[c].pedido = (uint16_t)pide; ida[c].proto = p[9]; ida[c].cual = (uint8_t)(i + 1); pthread_mutex_unlock(&mx);
    ip_cambia(p, n, 16, ip); if (va != pide) ip_puerto(p, n, 2, va); return true;
}
void casa_entra(uint8_t *p, size_t n) {
    if (!n_eq || n < 20 || p[0] >> 4 != 4) return;
    uint32_t ip; memcpy(&ip, p + 12, 4); size_t h = (size_t)(p[0] & 15) * 4; bool pu = (p[9] == 6 || p[9] == 17) && !(p[6] & 0x1f) && !p[7] && n >= h + 8; unsigned a = pu ? r16(p + h + 2) : 0, alla = pu ? r16(p + h) : 0, c = cajon(ip, a, alla, p[9]);
    pthread_mutex_lock(&mx); bool es = ida[c].cual && ida[c].ip == ip && ida[c].aqui == a && ida[c].alla == alla && ida[c].proto == p[9]; int cual = ida[c].cual; unsigned pide = ida[c].pedido; pthread_mutex_unlock(&mx); if (!es) return;
    ip_cambia(p, n, 12, htonl(0xC6123500u + (uint32_t)cual)); if (pide != alla) ip_puerto(p, n, 0, pide);
}
