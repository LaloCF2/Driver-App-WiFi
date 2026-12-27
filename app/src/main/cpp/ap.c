/* SPDX-License-Identifier: GPL-2.0-only */
#include "ap.h"
#include "crypto.h"
#include "wpa.h"
#include "net.h"
#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef uint8_t u8;
enum { T_IP = 0x0800, T_ARP = 0x0806, T_PAE = 0x888e, COLA = 96 };
enum { NADA = 0, AUTENTICADO, SALUDO1, SALUDO3, DENTRO };
enum { K_INFO = 5, K_REPLAY = 9, K_NONCE = 17, K_MIC = 81, K_DLEN = 97, K_DATA = 99 };
struct paq { u8 *p, dst[6], src[6]; size_t n; uint16_t tipo; };
struct cli {
    int est, idx; u8 mac[6]; uint16_t aid; bool qos, duerme, tim, tim_va; uint32_t ip; int senal, intentos; int64_t visto, desde, otra; uint64_t baja, sube;
    u8 an[32], ptk[48], ie[64]; size_t ie_n; uint64_t rc, rc0; char nombre[33]; struct paq cola[COLA]; int ini, n;
};
static struct ap_env e; static struct ap_red r; static struct cli k[AP_MAX + 1];     /* el ultimo es "todos": lo que se manda a cualquiera */
static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static bool on; static u8 pmk[32], gtk[16]; static u8 fuera[64][6]; static int n_fuera;
/* Tope por aparato: velocidad (cubo que se llena a kbps, uno por sentido) y cuanto puede gastar */
static struct tope { u8 mac[6]; int kbps; uint64_t cuota, usado; double cubo[2]; int64_t t[2]; } tp[64]; static int n_tp, general;
static struct { u8 mac[6]; } apartada[200];         /* al mismo aparato siempre le toca la misma direccion */
static const u8 TODOS[6] = {0xff, 0xff, 0xff, 0xff, 0xff, 0xff};
static const u8 RSN[22] = {48, 20, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, 2, 0, 0};

static unsigned b16(const u8 *p) { return (unsigned)p[0] << 8 | p[1]; }
static void w16(u8 *p, unsigned v) { p[0] = (u8)(v >> 8); p[1] = (u8)v; }
static unsigned l16(const u8 *p) { return p[0] | (unsigned)p[1] << 8; }
static const u8 *ie_de(const u8 *p, size_t n, int id, const u8 *oui) {
    while (n >= 2 && (size_t)p[1] + 2 <= n) { if (p[0] == id && (!oui || (p[1] >= 4 && !memcmp(p + 2, oui, 4)))) return p; n -= p[1] + 2u; p += p[1] + 2u; } return NULL;
}
static struct cli *de_mac(const u8 m[6]) { for (int i = 0; i < AP_MAX; i++) if (k[i].est && !memcmp(k[i].mac, m, 6)) return &k[i]; return NULL; }
static struct cli *de_idx(int s) { for (int i = 0; i <= AP_MAX; i++) if (k[i].est && k[i].idx == s && s >= 0) return &k[i]; return NULL; }
static bool sacado(const u8 m[6]) { for (int i = 0; i < n_fuera; i++) if (!memcmp(fuera[i], m, 6)) return true; return false; }
static void vacia(struct cli *c) { while (c->n) { free(c->cola[c->ini].p); c->ini = (c->ini + 1) % COLA; c->n--; } }

/* ---------- lo que se anuncia ---------- */
static int canal(void) { return r.freq == 2484 ? 14 : (r.freq - 2407) / 5; }
static size_t pone(u8 *b, const void *p, size_t n) { memcpy(b, p, n); return n; }
static size_t extras(u8 *b, bool resp) {        /* lo que va despues del mapa de dormidos; resp: respuesta a quien entra */
    static const u8 wmm[26] = {221, 24, 0, 0x50, 0xf2, 2, 1, 1, 0, 0, 0x03, 0xa4, 0, 0, 0x27, 0xa4, 0, 0, 0x42, 0x43, 0x5e, 0, 0x62, 0x32, 0x2f, 0};
    static const u8 erp[3] = {42, 1, 0}, mas[6] = {50, 4, 0x30, 0x48, 0x60, 0x6c}; size_t n = 0;
    if (!resp) n += pone(b + n, erp, 3);
    n += pone(b + n, mas, 6); if (!resp) n += pone(b + n, RSN, 22);
    u8 ht[28] = {45, 26, 0x2d, 0x01, 0x17, 0xff}, op[24] = {61, 22, (u8)canal()}; n += pone(b + n, ht, 28); n += pone(b + n, op, 24); return n + pone(b + n, wmm, 26);
}
static size_t cabeza(u8 *b, int tipo, const u8 *dst) {
    static const u8 vel[10] = {1, 8, 0x82, 0x84, 0x8b, 0x96, 0x0c, 0x12, 0x18, 0x24}; memset(b, 0, 36); b[0] = (u8)tipo; memcpy(b + 4, dst, 6); memcpy(b + 10, r.mac, 6); memcpy(b + 16, r.mac, 6);
    b[32] = 100; b[34] = 0x31; b[35] = 0x04; size_t n = 36; b[n++] = 0; b[n++] = (u8)r.ssid_n; n += pone(b + n, r.ssid, (size_t)r.ssid_n); n += pone(b + n, vel, 10); b[n++] = 3; b[n++] = 1; b[n++] = (u8)canal(); return n;
}
size_t ap_anuncio(u8 *b, size_t cap, size_t *tim) {
    if (cap < 300) return 0;
    size_t n = cabeza(b, 0x80, TODOS); *tim = n; static const u8 t[6] = {5, 4, 0, 2, 0, 0}; n += pone(b + n, t, 6); return n + extras(b + n, false);
}
static void mgmt(int tipo, const u8 *dst, const u8 *cuerpo, size_t n) { u8 f[400] = {(u8)tipo}; memcpy(f + 4, dst, 6); memcpy(f + 10, r.mac, 6); memcpy(f + 16, r.mac, 6); memcpy(f + 24, cuerpo, n); e.mgmt(f, 24 + n); }

/* ---------- envio, con cola para los que duermen ---------- */
static void pide_tim(struct cli *c, bool hay) { if (c->tim != hay) { c->tim = hay; c->tim_va = true; e.despierta(); } }
static void manda_a(struct cli *c, const u8 *dst, const u8 *src, uint16_t tipo, const u8 *p, size_t n) {         /* con mx */
    if (!c->duerme) { e.data(c->idx, dst, src, tipo, p, n, c->qos, false); return; }
    if (c->n == COLA) { free(c->cola[c->ini].p); c->ini = (c->ini + 1) % COLA; c->n--; }
    struct paq *q = &c->cola[(c->ini + c->n) % COLA]; q->p = malloc(n); if (!q->p) return;
    memcpy(q->p, p, n); q->n = n; q->tipo = tipo; memcpy(q->src, src, 6); memcpy(q->dst, dst, 6); c->n++; pide_tim(c, true);
}
static void manda(struct cli *c, const u8 *src, uint16_t tipo, const u8 *p, size_t n) { manda_a(c, c->mac, src, tipo, p, n); }
static void suelta(struct cli *c, int cuantos) {        /* con mx */
    if (cuantos <= 0 || cuantos > c->n) cuantos = c->n;
    while (cuantos--) { struct paq *q = &c->cola[c->ini]; e.data(c->idx, q->dst, q->src, q->tipo, q->p, q->n, c->qos, c->duerme && c->n > 1); free(q->p); c->ini = (c->ini + 1) % COLA; c->n--; }
    if (!c->n) pide_tim(c, false);
}
void ap_duerme(int s, bool si) { pthread_mutex_lock(&mx); struct cli *c = de_idx(s); if (c) { c->duerme = si; if (!si) suelta(c, 0); } pthread_mutex_unlock(&mx); }
void ap_pide(int s, int n) { pthread_mutex_lock(&mx); struct cli *c = de_idx(s); if (c) suelta(c, n); pthread_mutex_unlock(&mx); }
void ap_senal(int s, int v) { if (v >= 0 || v < -110) return; pthread_mutex_lock(&mx); struct cli *c = de_idx(s); if (c) { c->senal = c->senal ? c->senal + (v * 16 - c->senal) / 6 : v * 16; c->visto = e.ahora(); } pthread_mutex_unlock(&mx); }

/* ---------- saludo de cuatro pasos, del lado del punto de acceso ---------- */
static void eapol(struct cli *c, unsigned info, const u8 *data, size_t n) {
    u8 b[256] = {2, 3, 0, 0, 2}, mic[20]; size_t t = K_DATA + n; w16(b + 2, (unsigned)t - 4); w16(b + K_INFO, info); b[8] = 16; c->rc++; for (int i = 0; i < 8; i++) b[K_REPLAY + i] = (u8)(c->rc >> (56 - 8 * i));
    memcpy(b + K_NONCE, c->an, 32); w16(b + K_DLEN, (unsigned)n); if (n) memcpy(b + K_DATA, data, n);
    if (info & 0x100) { hmac_sha1(c->ptk, 16, b, t, mic); memcpy(b + K_MIC, mic, 16); }
    e.data(c->idx, c->mac, r.mac, T_PAE, b, t, c->qos, false); c->otra = e.ahora() + 1000; c->intentos++;
}
static void tercero(struct cli *c) {
    u8 d[64] = {0}, w[72]; size_t n = pone(d, RSN, 22); static const u8 kde[8] = {0xdd, 22, 0, 0x0f, 0xac, 1, 1, 0}; n += pone(d + n, kde, 8); n += pone(d + n, gtk, 16); if (n % 8) { d[n++] = 0xdd; n = (n + 7) & ~(size_t)7; }
    aes_wrap(c->ptk + 16, d, w, n); eapol(c, 0x13ca, w, n + 8);
}
static void echa(struct cli *c, int motivo) {       /* (control) sin mx */
    u8 m[2] = {(u8)motivo, 0}; mgmt(0xc0, c->mac, m, 2); int s = c->idx; pthread_mutex_lock(&mx); vacia(c); memset(c, 0, sizeof *c); c->idx = -1; pthread_mutex_unlock(&mx); if (s >= 0) e.sta_del(s);
}
void ap_eapol(const u8 mac[6], const u8 *p, size_t n) {
    struct cli *c = de_mac(mac); if (!on || !c || c->est < SALUDO1 || n < K_DATA || p[1] != 3) return;
    size_t t = b16(p + 2) + 4u, dl = b16(p + K_DLEN); unsigned info = b16(p + K_INFO); if (t > n || t > 512 || K_DATA + dl > t || (info & 7) != 2 || !(info & 0x100) || !(info & 8)) return;
    uint64_t rc = 0; for (int i = 0; i < 8; i++) rc = rc << 8 | p[K_REPLAY + i];
    if (rc < c->rc0 || rc > c->rc) return;
    u8 z[512], mic[20]; memcpy(z, p, t); memset(z + K_MIC, 0, 16);
    if (c->est == SALUDO1) {
        u8 d[76], ptk[48]; bool a = memcmp(r.mac, mac, 6) < 0, b = memcmp(c->an, p + K_NONCE, 32) < 0; memcpy(d, a ? r.mac : mac, 6); memcpy(d + 6, a ? mac : r.mac, 6); memcpy(d + 12, b ? c->an : p + K_NONCE, 32); memcpy(d + 44, b ? p + K_NONCE : c->an, 32);
        prf_sha1(pmk, 32, "Pairwise key expansion", d, 76, ptk, 48); hmac_sha1(ptk, 16, z, t, mic);
        if (!ct_equal(mic, p + K_MIC, 16)) { e.dice("repetidor: contrasena equivocada"); return; }
        if (dl != c->ie_n || memcmp(p + K_DATA, c->ie, dl)) { echa(c, 17); return; }
        memcpy(c->ptk, ptk, 48); c->est = SALUDO3; c->intentos = 0; c->rc0 = c->rc + 1; tercero(c);
    } else if (c->est == SALUDO3) {
        hmac_sha1(c->ptk, 16, z, t, mic); if (!ct_equal(mic, p + K_MIC, 16) || !(info & 0x200)) return;
        if (e.key(c->idx, c->ptk + 32, 0) || e.abre(c->idx)) { echa(c, 1); return; }
        pthread_mutex_lock(&mx); c->est = DENTRO; c->otra = 0; c->desde = c->visto = e.ahora(); pthread_mutex_unlock(&mx); e.dice("repetidor: entro un aparato");
    }
}

/* ---------- quien llega ---------- */
static void entra(const u8 *f, size_t n) {
    bool otra = f[0] == 0x20; size_t h = otra ? 34 : 28; struct cli *c = de_mac(f + 10); if (n < h) return;
    if (!c) { u8 m[2] = {6, 0}; mgmt(0xc0, f + 10, m, 2); return; }
    const u8 *ie = f + h, *x, *rs; size_t il = n - h; struct ap_nuevo s = {.aid = c->aid}; memcpy(s.mac, c->mac, 6);
    int mal = !(x = ie_de(ie, il, 0, NULL)) || x[1] != r.ssid_n || memcmp(x + 2, r.ssid, x[1]) ? 1 : 0; rs = ie_de(ie, il, 48, NULL); bool psk = false;
    if (rs && rs[1] >= 18 && rs[1] <= 62) { const u8 *q = rs + 2 + 6, *fin = rs + 2 + rs[1]; unsigned a = l16(q); q += 2 + a * 4u; if (q + 2 <= fin) { a = l16(q); q += 2; while (a-- && q + 4 <= fin) { if (!memcmp(q, "\x00\x0f\xac\x02", 4)) psk = true; q += 4; } } }
    if (!mal && !psk) mal = 43;
    if (!mal) {
        for (int id = 1; id <= 50; id += 49) if ((x = ie_de(ie, il, id, NULL))) for (int i = 0; i < x[1] && s.n_rates < 12; i++) s.rates[s.n_rates++] = x[2 + i];
        if ((x = ie_de(ie, il, 45, NULL)) && x[1] >= 26) { s.con_ht = true; memcpy(s.ht, x + 2, 26); }
        s.qos = ie_de(ie, il, 221, (const u8 *)"\x00\x50\xf2\x02") != NULL; if (!s.qos) s.con_ht = false;
        if (c->idx >= 0) { e.sta_del(c->idx); c->idx = -1; }
        int v = e.sta_add(&s); if (v < 0) mal = 17; else { pthread_mutex_lock(&mx); vacia(c); c->idx = v; c->qos = s.qos; c->duerme = c->tim = c->tim_va = false; c->ie_n = rs[1] + 2u; memcpy(c->ie, rs, c->ie_n); pthread_mutex_unlock(&mx); }
    }
    u8 b[200] = {0x31, 0x04, (u8)mal, 0, c->aid & 0xff, 0xc0}; size_t m = 6; static const u8 vel[10] = {1, 8, 0x82, 0x84, 0x8b, 0x96, 0x0c, 0x12, 0x18, 0x24}; m += pone(b + m, vel, 10); if (!mal) m += extras(b + m, true);
    mgmt(otra ? 0x30 : 0x10, c->mac, b, m); if (mal) { pthread_mutex_lock(&mx); memset(c, 0, sizeof *c); c->idx = -1; pthread_mutex_unlock(&mx); return; }
    c->est = SALUDO1; c->intentos = 0; c->rc0 = c->rc + 1; e.azar(c->an, 32); c->otra = e.ahora() + 30;       /* primero que le llegue la bienvenida */
}
void ap_mgmt(const u8 *f, size_t n) {
    if (!on || n < 24) return;
    const u8 *sa = f + 10; int t = f[0];
    if (t == 0x40) {        /* pregunta que redes hay */
        const u8 *s = ie_de(f + 24, n - 24, 0, NULL); if (!s || (s[1] && (s[1] != r.ssid_n || memcmp(s + 2, r.ssid, s[1])))) return;
        u8 b[400]; size_t m = cabeza(b, 0x50, sa); m += extras(b + m, false); e.mgmt(b, m); return;
    }
    if (memcmp(f + 4, r.mac, 6)) return;
    struct cli *c = de_mac(sa);
    if (t == 0xb0 && n >= 30) {
        u8 b[6] = {f[24], f[25], 2, 0}; if (f[26] != 1) return;
        if (f[24] || f[25]) b[4] = 13; else if (sacado(sa)) b[4] = 1;
        if (!b[4]) {
            if (c && c->idx >= 0) e.sta_del(c->idx);
            pthread_mutex_lock(&mx); if (!c) for (int i = 0; i < AP_MAX && !c; i++) if (!k[i].est || (k[i].est == AUTENTICADO && e.ahora() - k[i].desde > 5000)) c = &k[i];
            if (c) { vacia(c); memset(c, 0, sizeof *c); memcpy(c->mac, sa, 6); c->idx = -1; c->est = AUTENTICADO; c->aid = (uint16_t)(c - k + 1); c->desde = c->visto = e.ahora(); } pthread_mutex_unlock(&mx); if (!c) b[4] = 17;
        }
        mgmt(0xb0, sa, b, 6);
    } else if (t == 0x00 || t == 0x20) entra(f, n);
    else if ((t == 0xa0 || t == 0xc0) && c) { int s = c->idx; pthread_mutex_lock(&mx); vacia(c); memset(c, 0, sizeof *c); c->idx = -1; pthread_mutex_unlock(&mx); if (s >= 0) e.sta_del(s); }
}
void ap_perdido(int s) { struct cli *c = de_idx(s); if (c && c != &k[AP_MAX]) echa(c, 4); }
void ap_saca(const u8 m[6]) { struct cli *c = de_mac(m); if (c) echa(c, 1); }
void ap_tick(void) {
    if (!on) return;
    int64_t t = e.ahora();
    for (int i = 0; i <= AP_MAX; i++) {
        struct cli *c = &k[i]; if (!c->est) continue;
        if (c->tim_va) { pthread_mutex_lock(&mx); c->tim_va = false; bool hay = c->tim; int s = c->idx; pthread_mutex_unlock(&mx); if (s >= 0) e.tim(s, hay); }
        if (i == AP_MAX) continue;
        if ((c->est == SALUDO1 || c->est == SALUDO3) && c->otra && t > c->otra) { if (c->intentos >= 5) { echa(c, 15); continue; } if (c->est == SALUDO1) eapol(c, 0x008a, NULL, 0); else tercero(c); }
        if (c->est == DENTRO && t - c->visto > 600000) echa(c, 4);
    }
}

/* ---------- topes ---------- */
static struct tope *tope_de(const u8 m[6]) { for (int i = 0; i < n_tp; i++) if (!memcmp(tp[i].mac, m, 6)) return &tp[i]; return NULL; }
static bool acabado(const struct tope *q) { return q && q->cuota && q->usado >= q->cuota; }
/* Prioridad: mientras el escogido use la red, los demas se reparten "resto" kbps en cada sentido */
static struct { u8 mac[6]; bool hay; int resto, n; int64_t desde, visto, t[2]; double cubo[2]; } vip;
static bool usando(int64_t t) { return vip.hay && vip.visto && t - vip.visto < 3000; }
/* con mx. Ocho paquetes en un segundo ya es usarla: un juego manda pocos y chicos, y un telefono guardado, casi ninguno */
static bool cede(const u8 m[6], int sentido, size_t n) {
    if (!vip.hay) return true;
    int64_t t = e.ahora(); if (!memcmp(m, vip.mac, 6)) { if (t - vip.desde >= 1000) { vip.desde = t; vip.n = 0; } if (++vip.n >= 8) vip.visto = t; return true; }
    if (!usando(t)) return true;
    double v = vip.resto * .125, tope = v * 120 > 12000 ? v * 120 : 12000, *c = &vip.cubo[sentido]; *c = vip.t[sentido] ? *c + (double)(t - vip.t[sentido]) * v : tope; if (*c > tope) *c = tope; vip.t[sentido] = t;
    if (n > 80 && *c < 0) return false;         /* los acuses y las preguntas de nombres pasan siempre */
    *c -= (double)n; if (*c < -3000) *c = -3000; return true;
}
void ap_prioridad(const uint8_t *mac, int resto_kbps) { pthread_mutex_lock(&mx); bool otra = !mac || !vip.hay || memcmp(mac, vip.mac, 6); if (otra) memset(&vip, 0, sizeof vip); if (mac) { memcpy(vip.mac, mac, 6); vip.hay = true; vip.resto = resto_kbps > 64 ? resto_kbps : 64; } pthread_mutex_unlock(&mx); }
bool ap_cediendo(void) { pthread_mutex_lock(&mx); bool r2 = on && usando(e.ahora()); pthread_mutex_unlock(&mx); return r2; }
/* con mx. sentido 0: baja, 1: sube. Lo que no cabe se tira: la conexion se acomoda sola a esa velocidad */
static bool pasa(const u8 m[6], int sentido, size_t n) {
    if (!cede(m, sentido, n)) return false;
    struct tope *q = tope_de(m); if (!q) { if (!general || n_tp == 64) return true; q = &tp[n_tp++]; memset(q, 0, sizeof *q); memcpy(q->mac, m, 6); q->kbps = general; }
    if (acabado(q)) return false;
    if (q->kbps) { double v = q->kbps * .125, tope = v * 250 > 24000 ? v * 250 : 24000; int64_t t = e.ahora(); q->cubo[sentido] = q->t[sentido] ? q->cubo[sentido] + (double)(t - q->t[sentido]) * v : tope; if (q->cubo[sentido] > tope) q->cubo[sentido] = tope; q->t[sentido] = t;
        if (n > 80) { if (q->cubo[sentido] < 0) return false; } q->cubo[sentido] -= (double)n; if (q->cubo[sentido] < -3000) q->cubo[sentido] = -3000; }
    q->usado += n; return true;
}
void ap_topes(const char *s) {
    static struct tope v[64]; int k = 0, g = 0; pthread_mutex_lock(&mx); unsigned m[6]; int kbps, mb; long long u;
    while (s && *s && k < 60) {
        if (sscanf(s, "%x:%x:%x:%x:%x:%x %d %d %lld", &m[0], &m[1], &m[2], &m[3], &m[4], &m[5], &kbps, &mb, &u) == 9) {
            u8 a[6]; for (int i = 0; i < 6; i++) a[i] = (u8)m[i];
            if (!memcmp(a, TODOS, 6)) g = kbps; else { struct tope *q = tope_de(a), z = {.kbps = kbps, .cuota = (uint64_t)mb * 1000000, .usado = u > 0 ? (uint64_t)u : 0}; memcpy(z.mac, a, 6); if (q && u >= 0 && q->usado > z.usado) z.usado = q->usado; v[k++] = z; }
        }
        s = strchr(s, '\n'); if (s) s++;
    }
    memcpy(tp, v, sizeof(struct tope) * (size_t)k); n_tp = k; general = g; pthread_mutex_unlock(&mx);
}

/* ---------- red ---------- */
static bool de_casa(const u8 a[4]) { return a[0] == 10 || a[0] == 127 || (a[0] == 172 && (a[1] & 0xf0) == 16) || (a[0] == 192 && a[1] == 168) || (a[0] == 100 && (a[1] & 0xc0) == 64) || (a[0] == 169 && a[1] == 254) || a[0] >= 224; }
static uint32_t da_ip(const u8 m[6]) {          /* con mx */
    int libre = -1; for (int i = 0; i < 200; i++) { if (!memcmp(apartada[i].mac, m, 6)) { libre = i; break; } if (libre < 0 && !apartada[i].mac[0] && !apartada[i].mac[5]) libre = i; }
    if (libre < 0) libre = m[5] % 200;
    memcpy(apartada[libre].mac, m, 6); return (r.ip & htonl(0xffffff00)) | htonl((uint32_t)libre + 20);
}
static uint32_t junta(const u8 *p, size_t n) { uint32_t s = 0; for (size_t i = 0; i + 1 < n; i += 2) s += b16(p + i); if (n & 1) s += (uint32_t)p[n - 1] << 8; return s; }
static unsigned cierra(uint32_t s) { while (s >> 16) s = (s & 0xffff) + (s >> 16); return ~s & 0xffff; }
static void dhcp(struct cli *c, const u8 *d, size_t n) {        /* con mx. d: desde "op" */
    if (n < 244 || d[0] != 1) return;
    int tipo = 0; uint32_t quiere = 0; for (size_t i = 240; i + 2 <= n && d[i] != 255;) { if (!d[i]) { i++; continue; } size_t l = d[i + 1]; const u8 *v = d + i + 2; if (i + 2 + l > n) break; if (d[i] == 53 && l) tipo = v[0]; if (d[i] == 50 && l == 4) memcpy(&quiere, v, 4); if (d[i] == 12) { if (l > 32) l = 32; memcpy(c->nombre, v, l); c->nombre[l] = 0; } i += 2 + d[i + 1]; }
    if (tipo != 1 && tipo != 3) return;
    uint32_t suya = da_ip(c->mac), ya; memcpy(&ya, d + 12, 4); bool no = tipo == 3 && ((quiere && quiere != suya) || (!quiere && ya && ya != suya));
    u8 b[340] = {0x45, 0, 1, 0x54, 0, 0, 0, 0, 64, 17}, *q = b + 28; memcpy(b + 12, &r.ip, 4); memset(b + 16, 0xff, 4); w16(b + 10, cierra(junta(b, 20))); b[21] = 67; b[23] = 68; w16(b + 24, 320);
    q[0] = 2; q[1] = 1; q[2] = 6; memcpy(q + 4, d + 4, 4); memcpy(q + 10, d + 10, 2); if (!no) memcpy(q + 16, &suya, 4); memcpy(q + 20, &r.ip, 4); memcpy(q + 28, d + 28, 16); static const u8 g[4] = {99, 130, 83, 99}; memcpy(q + 236, g, 4);
    u8 *o = q + 240; *o++ = 53; *o++ = 1; *o++ = no ? 6 : tipo == 1 ? 2 : 5; *o++ = 54; *o++ = 4; memcpy(o, &r.ip, 4); o += 4;
    if (!no) { static const u8 z[12] = {1, 4, 255, 255, 255, 0, 51, 4, 0, 1, 0x51, 0x80}; memcpy(o, z, 12); o += 12; *o++ = 3; *o++ = 4; memcpy(o, &r.ip, 4); o += 4; *o++ = 6; *o++ = 4; memcpy(o, &r.ip, 4); o += 4; }
    *o = 255; if (!no) c->ip = suya;
    e.data(c->idx, c->mac, r.mac, T_IP, b, sizeof b, c->qos, false);
}
static void eco(struct cli *c, const u8 *p, size_t n) {
    u8 b[1500]; size_t h = (size_t)(p[0] & 15) * 4; if (n > sizeof b || n < h + 8 || p[h] != 8) return;
    memcpy(b, p, n); memcpy(b + 12, p + 16, 4); memcpy(b + 16, p + 12, 4); b[h] = 0; b[h + 2] = b[h + 3] = 0; w16(b + h + 2, cierra(junta(b + h, n - h))); manda(c, r.mac, T_IP, b, n);
}
bool ap_llega(const u8 sa[6], const u8 da[6], uint16_t tipo, const u8 *p, size_t n) {
    if (!on) return false;
    if (tipo == T_PAE) return true;
    pthread_mutex_lock(&mx); struct cli *c = de_mac(sa); bool afuera = false; if (!c || c->est != DENTRO) goto fin;
    c->visto = e.ahora(); if (da[0] & 1) {
        if (tipo == T_ARP && n >= 28 && b16(p + 6) == 1 && !memcmp(p + 24, &r.ip, 4)) { u8 a[28]; uint32_t suya; memcpy(&suya, p + 14, 4); arp_build(a, 2, r.mac, r.ip, sa, suya); manda(c, r.mac, T_ARP, a, 28); goto fin; }
        if (tipo == T_IP && n >= 28 && p[9] == 17) { size_t h = (size_t)(p[0] & 15) * 4, t = b16(p + 2); if (t <= n && t > h + 8 && b16(p + h + 2) == 67) { dhcp(c, p + h + 8, t - h - 8); goto fin; } }
        int m = 0; for (int i = 0; i < AP_MAX; i++) m += k[i].est == DENTRO;
        if (m > 1 && !r.aparte) manda_a(&k[AP_MAX], da, sa, tipo, p, n);       /* para que se vean entre ellos: compartir archivos, Chromecast... */
        goto fin;
    }
    if (memcmp(da, r.mac, 6)) { struct cli *o = r.aparte ? NULL : de_mac(da); if (o && o->est == DENTRO) manda(o, sa, tipo, p, n); goto fin; }
    if (tipo == T_ARP && n >= 28 && b16(p + 6) == 1 && !memcmp(p + 24, &r.ip, 4)) { u8 a[28]; uint32_t suya; memcpy(&suya, p + 14, 4); arp_build(a, 2, r.mac, r.ip, sa, suya); manda(c, r.mac, T_ARP, a, 28); goto fin; }
    if (tipo != T_IP || n < 20 || p[0] >> 4 != 4) goto fin;
    size_t t = b16(p + 2), h = (size_t)(p[0] & 15) * 4; if (t > n || t < h + 8 || h < 20) goto fin;
    n = t; if (p[9] == 17 && b16(p + h + 2) == 67) { dhcp(c, p + h + 8, n - h - 8); goto fin; }
    if (!c->ip || memcmp(p + 12, &c->ip, 4)) goto fin;       /* nadie sale con direccion ajena */
    if (p[9] == 1 && !memcmp(p + 16, &r.ip, 4)) { c->sube += n; eco(c, p, n); goto fin; }
    if (r.aparte && de_casa(p + 16) && memcmp(p + 16, &r.ip, 4)) goto fin;       /* un invitado no llega a los aparatos ni al modem de la casa */
    if (!pasa(c->mac, 1, n)) goto fin;
    c->sube += n; afuera = true;
fin:
    pthread_mutex_unlock(&mx); if (afuera) e.sale(p, n); return false;
}
bool ap_es_suya(uint32_t ip) { return on && (ip & htonl(0xffffff00)) == (r.ip & htonl(0xffffff00)) && ip != r.ip; }
void ap_entrega(const u8 *p, size_t n) {
    uint32_t d; if (n < 20) return; memcpy(&d, p + 16, 4); pthread_mutex_lock(&mx); if (on) for (int i = 0; i < AP_MAX; i++) if (k[i].est == DENTRO && k[i].ip == d) { if (!pasa(k[i].mac, 0, n)) break; k[i].baja += n; manda(&k[i], r.mac, T_IP, p, n); break; } pthread_mutex_unlock(&mx);
}

/* ---------- encender y apagar ---------- */
void ap_inicia(const struct ap_env *a, const struct ap_red *q) {
    e = *a; r = *q; memset(k, 0, sizeof k); for (int i = 0; i <= AP_MAX; i++) k[i].idx = -1; e.azar(gtk, 16); wpa_psk(r.pass, r.ssid, (size_t)r.ssid_n, pmk);
}
int ap_listo(int bcmc) { struct cli *c = &k[AP_MAX]; c->idx = bcmc; c->est = DENTRO; memcpy(c->mac, TODOS, 6); if (e.key(AP_NADIE, gtk, 1)) return -1; pthread_mutex_lock(&mx); on = true; pthread_mutex_unlock(&mx); return 0; }
void ap_acaba(void) {
    if (!on) return;
    u8 m[2] = {3, 0}; mgmt(0xc0, TODOS, m, 2); pthread_mutex_lock(&mx); on = false; for (int i = 0; i <= AP_MAX; i++) { vacia(&k[i]); memset(&k[i], 0, sizeof k[i]); k[i].idx = -1; } memset(pmk, 0, 32); memset(gtk, 0, 16); memset(r.pass, 0, sizeof r.pass); pthread_mutex_unlock(&mx);
}
void ap_bloqueados(const char *s) {
    pthread_mutex_lock(&mx); n_fuera = 0; unsigned v[6]; while (s && *s && n_fuera < 64) { if (sscanf(s, "%x:%x:%x:%x:%x:%x", &v[0], &v[1], &v[2], &v[3], &v[4], &v[5]) == 6) { for (int i = 0; i < 6; i++) fuera[n_fuera][i] = (u8)v[i]; n_fuera++; } s = strchr(s, '\n'); if (s) s++; } pthread_mutex_unlock(&mx);
}
size_t ap_lista(char *b, size_t cap) {
    size_t n = 0; b[0] = 0; pthread_mutex_lock(&mx); int64_t t = on ? e.ahora() : 0;
    for (int i = 0; i < AP_MAX && n + 200 < cap; i++) { struct cli *c = &k[i]; if (!c->est) continue; const u8 *m = c->mac, *d = (const u8 *)&c->ip;
        n += (size_t)snprintf(b + n, cap - n, "%02x:%02x:%02x:%02x:%02x:%02x|%d.%d.%d.%d|%d|%d|%llu|%llu|%lld|%lld|", m[0], m[1], m[2], m[3], m[4], m[5], d[0], d[1], d[2], d[3], c->senal / 16, c->est == DENTRO, (unsigned long long)c->baja, (unsigned long long)c->sube, (long long)(t - c->desde) / 1000, (long long)(t - c->visto));
        for (const char *z = c->nombre; *z; z++) n += (size_t)snprintf(b + n, cap - n, "%02x", (u8)*z);
        const struct tope *q = tope_de(c->mac); n += (size_t)snprintf(b + n, cap - n, "|%llu|%d", q ? (unsigned long long)q->usado : 0ULL, acabado(q));
        b[n++] = '\n'; b[n] = 0; }
    pthread_mutex_unlock(&mx); return n;
}
