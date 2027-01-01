/* SPDX-License-Identifier: GPL-2.0-only */
#include "net.h"
#include <arpa/inet.h>
#include <string.h>

static uint16_t csum(const uint8_t *p, size_t n) {
    uint32_t s = 0; for (size_t i = 0; i + 1 < n; i += 2) s += (uint32_t)p[i] << 8 | p[i + 1];
    if (n & 1) s += (uint32_t)p[n - 1] << 8;
    while (s >> 16) s = (s & 0xffff) + (s >> 16);
    return (uint16_t)~s;
}
static void w16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }
static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }

size_t dhcp_build(uint8_t *b, size_t cap, int type, uint32_t xid, const uint8_t mac[6], uint32_t want, uint32_t server, uint32_t ciaddr, const uint8_t id[6], const char *nombre) {
    const size_t opt = 28 + 240; if (cap < 400) return 0;
    memset(b, 0, 400);
    uint8_t *d = b + 28;
    d[0] = 1; d[1] = 1; d[2] = 6; memcpy(d + 4, &xid, 4); memcpy(d + 12, &ciaddr, 4); memcpy(d + 28, mac, 6);
    static const uint8_t cookie[4] = {99, 130, 83, 99}; memcpy(d + 236, cookie, 4);
    uint8_t *o = b + opt;
    *o++ = 53; *o++ = 1; *o++ = (uint8_t)type;
    *o++ = 61; *o++ = 7; *o++ = memcmp(id, mac, 6) ? 0 : 1; memcpy(o, id, 6); o += 6;
    if (want) { *o++ = 50; *o++ = 4; memcpy(o, &want, 4); o += 4; }
    if (server) { *o++ = 54; *o++ = 4; memcpy(o, &server, 4); o += 4; }
    size_t nl = strlen(nombre); if (nl > 32) nl = 32; if (nl) { *o++ = 12; *o++ = (uint8_t)nl; memcpy(o, nombre, nl); o += nl; }
    static const uint8_t req[] = {55, 6, 1, 3, 6, 26, 51, 54}; memcpy(o, req, sizeof req); o += sizeof req;
    *o++ = 255;
    size_t len = (size_t)(o - b); if (len < 328) len = 328;
    b[0] = 0x45; w16(b + 2, (unsigned)len); b[8] = 64; b[9] = 17;
    memcpy(b + 12, &ciaddr, 4);
    if (ciaddr && server) memcpy(b + 16, &server, 4); else memset(b + 16, 0xff, 4);
    w16(b + 10, csum(b, 20));
    w16(b + 20, 68); w16(b + 22, 67); w16(b + 24, (unsigned)(len - 20));   /* sin suma UDP: es opcional en IPv4 */
    return len;
}

bool is_dhcp_reply(const uint8_t *p, size_t len) {
    if (len < 28 || p[0] >> 4 != 4 || p[9] != 17) return false;
    size_t h = (size_t)(p[0] & 15) * 4;
    return h >= 20 && len >= h + 8 && r16(p + h) == 67 && r16(p + h + 2) == 68;
}

int dhcp_parse(const uint8_t *p, size_t len, uint32_t xid, const uint8_t mac[6], struct dhcp_lease *l) {
    if (!is_dhcp_reply(p, len)) return DHCP_NONE;
    size_t h = (size_t)(p[0] & 15) * 4; const uint8_t *d = p + h + 8; size_t n = len - h - 8;
    if (n < 244 || d[0] != 2 || memcmp(d + 4, &xid, 4) || memcmp(d + 28, mac, 6)) return DHCP_NONE;
    memset(l, 0, sizeof *l); memcpy(&l->ip.ip, d + 16, 4); l->ip.prefix = 24; l->ip.mtu = 1500; l->seconds = 3600;
    int type = DHCP_NONE;
    for (size_t i = 240; i < n && d[i] != 255;) {
        if (d[i] == 0) { i++; continue; }
        if (i + 2 > n || i + 2 + d[i + 1] > n) break;
        const uint8_t *v = d + i + 2; size_t vl = d[i + 1]; uint32_t t;
        switch (d[i]) {
        case 53: if (vl) type = v[0]; break;
        case 1: if (vl == 4) { memcpy(&t, v, 4); l->ip.prefix = __builtin_popcount(t); } break;
        case 3: if (vl >= 4) memcpy(&l->ip.gw, v, 4); break;
        case 6: if (vl >= 4) memcpy(&l->ip.dns1, v, 4); if (vl >= 8) memcpy(&l->ip.dns2, v + 4, 4); break;
        case 26: if (vl == 2 && r16(v) >= 576 && r16(v) <= 1500) l->ip.mtu = (int)r16(v); break;
        case 51: if (vl == 4) { memcpy(&t, v, 4); l->seconds = ntohl(t); } break;
        case 54: if (vl == 4) memcpy(&l->server, v, 4); break;
        default: break;
        }
        i += 2 + vl;
    }
    return type;
}

size_t arp_build(uint8_t b[28], int op, const uint8_t smac[6], uint32_t sip, const uint8_t dmac[6], uint32_t dip) {
    static const uint8_t head[6] = {0, 1, 8, 0, 6, 4};
    memcpy(b, head, 6); w16(b + 6, (unsigned)op); memcpy(b + 8, smac, 6); memcpy(b + 14, &sip, 4);
    if (dmac) memcpy(b + 18, dmac, 6); else memset(b + 18, 0, 6);
    memcpy(b + 24, &dip, 4); return 28;
}

/* Acuse puro: IPv4 sin fragmentar, TCP con solo ACK, sin datos y sin SACK (esos llevan informacion propia) */
static const uint8_t *pure_ack(const struct pkt *k) {
    const uint8_t *p = k->p, *t; if (k->n < 40 || p[0] != 0x45 || p[9] != 6 || (p[6] & 0x3f) || p[7]) return NULL;
    t = p + 20; size_t h = (size_t)(t[12] >> 4) * 4; if (h < 20 || r16(p + 2) != 20 + h || k->n < 20 + h || t[13] != 0x10) return NULL;
    for (size_t i = 20; i < h;) { if (t[i] == 0) break; if (t[i] == 1) { i++; continue; } if (t[i] != 8 || i + 1 >= h || t[i + 1] < 2) return NULL; i += t[i + 1]; }
    return t;
}
void thin_acks(struct pkt *v, int count) {
    for (int i = 0; i + 1 < count; i++) {
        const uint8_t *a = pure_ack(&v[i]), *b; if (!a) continue;
        for (int j = i + 1; j < count; j++) {
            if (!(b = pure_ack(&v[j])) || memcmp(v[i].p + 12, v[j].p + 12, 8) || memcmp(a, b, 4)) continue;
            uint32_t x, y; memcpy(&x, a + 8, 4); memcpy(&y, b + 8, 4);
            if ((int32_t)(ntohl(y) - ntohl(x)) > 0) v[i].skip = true;       /* los repetidos se quedan: avisan de perdidas */
            break;
        }
    }
}

bool is_urgent(const uint8_t *p, size_t n) {
    if (n >= 48 && p[0] >> 4 == 6) return p[6] == 58 || (p[6] == 17 && r16(p + 40) != 443 && r16(p + 42) != 443);
    if (n < 28 || p[0] >> 4 != 4) return false;
    if (p[9] == 1) return true;
    if (p[9] != 17 || (p[6] & 0x1f) || p[7]) return false;
    size_t h = (size_t)(p[0] & 15) * 4; if (n < h + 8) return false;
    unsigned a = r16(p + h), b = r16(p + h + 2); return a != 443 && b != 443;
}
