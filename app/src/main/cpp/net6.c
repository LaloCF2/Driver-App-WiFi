/* SPDX-License-Identifier: GPL-2.0-only */
#include "net6.h"
#include "crypto.h"
#include <string.h>

const uint8_t ALL_NODES6[16] = {0xff, 2, [15] = 1}, ALL_ROUTERS6[16] = {0xff, 2, [15] = 2};
static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static uint32_t r32(const uint8_t *p) { return (uint32_t)r16(p) << 16 | r16(p + 2); }
static void w16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }
static unsigned suma6(const uint8_t *ip, const uint8_t *d, size_t n, int proto) {
    uint32_t s = (uint32_t)n + (uint32_t)proto; for (int i = 8; i < 40; i += 2) s += r16(ip + i);
    for (size_t i = 0; i + 1 < n; i += 2) s += r16(d + i);
    if (n & 1) s += (uint32_t)d[n - 1] << 8;
    while (s >> 16) s = (s & 0xffff) + (s >> 16);
    return ~s & 0xffff;
}
static void cabeza(uint8_t *b, const uint8_t *src, const uint8_t *dst, size_t n, int proto, int saltos) { memset(b, 0, 40); b[0] = 0x60; w16(b + 4, (unsigned)n); b[6] = (uint8_t)proto; b[7] = (uint8_t)saltos; memcpy(b + 8, src, 16); memcpy(b + 24, dst, 16); }
size_t icmp6(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t dst[16], int type, const uint8_t *body, size_t n) {
    if (44 + n > cap) return 0;
    cabeza(b, src, dst, 4 + n, 58, 255); b[40] = (uint8_t)type; b[41] = b[42] = b[43] = 0; memcpy(b + 44, body, n); w16(b + 42, suma6(b, b + 40, 4 + n, 58)); return 44 + n;
}
void mac6(const uint8_t ip[16], uint8_t m[6]) { m[0] = m[1] = 0x33; memcpy(m + 2, ip + 12, 4); }
void group6(const uint8_t a[16], uint8_t o[16]) { static const uint8_t g[13] = {0xff, 2, [11] = 1, [12] = 0xff}; memcpy(o, g, 13); memcpy(o + 13, a + 13, 3); }
size_t nd_rs(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t mac[6]) { uint8_t d[12] = {0, 0, 0, 0, 1, 1}; memcpy(d + 6, mac, 6); return icmp6(b, cap, src, ALL_ROUTERS6, ND_RS, d, 12); }
size_t nd_ns(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t mac[6], const uint8_t t[16]) { uint8_t d[28] = {0}, g[16]; memcpy(d + 4, t, 16); d[20] = 1; d[21] = 1; memcpy(d + 22, mac, 6); group6(t, g); return icmp6(b, cap, src, g, ND_NS, d, 28); }
size_t nd_na(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t mac[6], const uint8_t dst[16], bool sol) { uint8_t d[28] = {(uint8_t)(0x20 | (sol ? 0x40 : 0))}; memcpy(d + 4, src, 16); d[20] = 2; d[21] = 1; memcpy(d + 22, mac, 6); return icmp6(b, cap, src, dst, ND_NA, d, 28); }
size_t mld_join(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t addr[16]) {
    static const uint8_t todos[16] = {0xff, 2, [15] = 0x16}; if (cap < 40 + 8 + 28) return 0;
    cabeza(b, src, todos, 36, 0, 1); static const uint8_t h[8] = {58, 0, 5, 2, 0, 0, 1, 0}; memcpy(b + 40, h, 8);      /* alerta para el router */
    uint8_t *m = b + 48; memset(m, 0, 28); m[0] = 143; m[7] = 1; m[8] = 4; group6(addr, m + 12); w16(m + 2, suma6(b, m, 28, 58)); return 76;
}
int nd_type(const uint8_t *p, size_t n) {
    if (n < 44 || p[0] >> 4 != 6 || p[6] != 58 || p[7] != 255 || p[41]) return 0;
    size_t l = r16(p + 4); if (l + 40 > n || l < 8 || suma6(p, p + 40, l, 58)) return 0;
    int t = p[40]; return t >= ND_RS && t <= ND_NA && (t == ND_RS || t == ND_RA || l >= 24) ? t : 0;
}
static const uint8_t *opcion(const uint8_t *p, size_t desde, int id, int len) {
    size_t fin = 40 + r16(p + 4); for (size_t i = desde; i + 2 <= fin && p[i + 1] && i + p[i + 1] * 8u <= fin; i += p[i + 1] * 8u) if (p[i] == id && p[i + 1] >= len) return p + i;
    return NULL;
}
bool nd_mac(const uint8_t *p, size_t n, int id, uint8_t mac[6]) { (void)n; const uint8_t *o = opcion(p, 64, id, 1); if (o) memcpy(mac, o + 2, 6); return o != NULL; }
bool ra_parse(const uint8_t *p, size_t n, struct ra6 *o) {
    memset(o, 0, sizeof *o); if (nd_type(p, n) != ND_RA || r16(p + 4) < 16 || p[8] != 0xfe || (p[9] & 0xc0) != 0x80) return false;
    memcpy(o->src, p + 8, 16); o->router_s = r16(p + 46); const uint8_t *x; size_t fin = 40 + r16(p + 4);
    if ((x = opcion(p, 56, 1, 1))) { memcpy(o->mac, x + 2, 6); o->has_mac = true; }
    if ((x = opcion(p, 56, 5, 1)) && r32(x + 4) >= 1280 && r32(x + 4) <= 1500) o->mtu = (int)r32(x + 4);
    if ((x = opcion(p, 56, 25, 3)) && r32(x + 4)) { o->n_dns = (x[1] - 1) / 2; if (o->n_dns > 2) o->n_dns = 2; memcpy(o->dns, x + 8, 16u * (unsigned)o->n_dns); }
    for (size_t i = 56; i + 32 <= fin && p[i + 1] && i + p[i + 1] * 8u <= fin; i += p[i + 1] * 8u) {
        x = p + i; if (x[0] != 3 || x[1] != 4 || x[2] != 64 || !(x[3] & 0x40) || !r32(x + 4) || (x[16] == 0xfe && (x[17] & 0xc0) == 0x80)) continue;
        bool global = (x[16] & 0xe0) == 0x20; if (o->has_prefix && !global) continue;      /* si hay una publica, esa */
        memcpy(o->prefix, x + 16, 8); o->plen = 64; o->valid_s = r32(x + 4); o->has_prefix = true; if (global) break;
    }
    return true;
}
void addr6(uint8_t out[16], const uint8_t prefix[16], const uint8_t mac[6]) { uint8_t d[8 + 6 + 2], h[20]; memcpy(d, prefix, 8); memcpy(d + 8, mac, 6); d[14] = 'v'; d[15] = '6'; sha1(d, 16, h); memcpy(out, prefix, 8); memcpy(out + 8, h, 8); out[8] &= 0xfd; }
