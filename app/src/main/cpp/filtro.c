/* SPDX-License-Identifier: GPL-2.0-only */
#include "filtro.h"
#include "casa.h"
#include "mal.h"
#include "net.h"
#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static void w16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }
static uint32_t r32(const uint8_t *p) { return (uint32_t)r16(p) << 16 | r16(p + 2); }
static void w32(uint8_t *p, uint32_t v) { w16(p, v >> 16); w16(p + 2, v & 0xffff); }
static int64_t ahora(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000; }
static uint32_t suma(uint32_t s, const uint8_t *p, size_t n) { for (size_t i = 0; i + 1 < n; i += 2) s += r16(p + i); if (n & 1) s += (uint32_t)p[n - 1] << 8; return s; }
static unsigned cierra(uint32_t s) { while (s >> 16) s = (s & 0xffff) + (s >> 16); return ~s & 0xffff; }

static struct filtro_opts op; static filtro_dueno dueno;

/* ---------- nombres bloqueados ---------- */
static pthread_mutex_t lx = PTHREAD_MUTEX_INITIALIZER;
struct nombres { uint64_t *v; int n; };
static struct nombres listas[LISTAS], si, no;        /* por tema, permitidos y bloqueados a mano */
static int64_t preguntas, negadas;
static struct { char s[96]; uint32_t veces; int64_t t; int cual; } ult[80]; static int n_ult;

static int cmp(const void *a, const void *b) { uint64_t x = *(const uint64_t *)a, y = *(const uint64_t *)b; return x < y ? -1 : x > y; }
static uint64_t clave(const char *s, size_t n) { uint64_t h = 14695981039346656037ull; for (size_t i = 0; i < n; i++) { char c = s[i]; if (c >= 'A' && c <= 'Z') c |= 32; h = (h ^ (uint8_t)c) * 1099511628211ull; } return h; }
/* Un renglon: "0.0.0.0 nombre", "||nombre^" o solo "nombre" */
static bool renglon(const char *s, size_t n, uint64_t *h) {
    size_t i = 0; while (i < n && (s[i] == ' ' || s[i] == '\t')) i++;
    if (i == n || s[i] == '#' || s[i] == '!') return false;
    if (n - i > 8 && (!memcmp(s + i, "0.0.0.0", 7) || !memcmp(s + i, "127.0.0.1", 9))) { while (i < n && s[i] != ' ' && s[i] != '\t') i++; while (i < n && (s[i] == ' ' || s[i] == '\t')) i++; }
    if (i + 2 < n && s[i] == '|' && s[i + 1] == '|') i += 2;
    size_t j = i; bool punto = false, letra = false;
    for (; j < n; j++) {
        char c = s[j]; if (c == '.') { if (j == i || (j + 1 < n && s[j + 1] == '.')) return false; punto = true; }
        else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) letra = true;
        else if (!((c >= '0' && c <= '9') || c == '-' || c == '_')) break;
    }
    if (j > i && s[j - 1] == '.') j--;
    if (!punto || !letra || j - i > 253 || j == i) return false;
    if (j < n && s[j] != ' ' && s[j] != '\t' && s[j] != '\r' && s[j] != '^' && s[j] != '#') return false;      /* reglas de otro tipo */
    *h = clave(s + i, j - i); return true;
}
static struct nombres leer(const char *t, size_t n) {
    struct nombres r = {NULL, 0}; size_t lineas = 1; for (size_t i = 0; i < n; i++) lineas += t[i] == '\n';
    if (!(r.v = malloc(lineas * sizeof *r.v))) return r;
    for (size_t i = 0; i < n;) { const char *f = memchr(t + i, '\n', n - i); size_t l = f ? (size_t)(f - t) - i : n - i; if (renglon(t + i, l, &r.v[r.n])) r.n++; i += l + 1; }
    qsort(r.v, (size_t)r.n, sizeof *r.v, cmp);
    int k = 0; for (int i = 0; i < r.n; i++) if (!i || r.v[i] != r.v[i - 1]) r.v[k++] = r.v[i];
    r.n = k; if (k) { uint64_t *m = realloc(r.v, (size_t)k * sizeof *m); if (m) r.v = m; }
    return r;
}
static void cambiar(struct nombres *d, struct nombres s) { pthread_mutex_lock(&lx); uint64_t *v = d->v; *d = s; pthread_mutex_unlock(&lx); free(v); }
int filtro_lista(int cual, const char *t, size_t n) { if (cual < 0 || cual >= LISTAS) return 0; struct nombres r = {NULL, 0}; if (n) r = leer(t, n); int k = r.n; cambiar(&listas[cual], r); return k; }
void filtro_excepciones(const char *p, const char *b) { cambiar(&si, leer(p, strlen(p))); cambiar(&no, leer(b, strlen(b))); }
/* El nombre o cualquiera de los que lo contienen: anuncios.ejemplo.com cae si ejemplo.com esta en la lista */
static bool esta(const struct nombres *l, const char *s) {
    if (!l->n) return false;
    for (;;) { uint64_t h = clave(s, strlen(s)); if (bsearch(&h, l->v, (size_t)l->n, sizeof h, cmp)) return true; if (!(s = strchr(s, '.'))) return false; s++; }
}
static int en_lista(const char *s) { for (int i = 0; i < LISTAS; i++) if ((i || op.anuncios) && esta(&listas[i], s)) return i; return -1; }       /* con lx */
static bool termina(const char *s, const char *f) { size_t a = strlen(s), b = strlen(f); return a >= b && !strcmp(s + a - b, f) && (a == b || s[a - b - 1] == '.'); }
/* Servidores de DNS cifrado: Chrome, Firefox y Android los prueban solos y regresan al normal si no contestan */
static bool cifrado(const char *s) {
    static const char *const v[] = {"use-application-dns.net", "dns.google", "dns.google.com", "cloudflare-dns.com", "one.one.one.one", "dns.quad9.net", "dns.adguard.com", "dns.adguard-dns.com", "doh.opendns.com", "dns.nextdns.io", "doh.cleanbrowsing.org", "dns.mullvad.net"};
    for (size_t i = 0; i < sizeof v / sizeof *v; i++) if (termina(s, v[i])) return true;
    return false;
}
static bool ip_dns(const uint8_t ip[16]) {
    static const uint8_t v[][4] = {{1, 1, 1, 1}, {1, 0, 0, 1}, {8, 8, 8, 8}, {8, 8, 4, 4}, {9, 9, 9, 9}, {149, 112, 112, 112}, {94, 140, 14, 14}, {94, 140, 15, 15}, {208, 67, 222, 222}, {208, 67, 220, 220}};
    for (size_t i = 0; i < sizeof v / sizeof *v; i++) if (!memcmp(ip + 12, v[i], 4) && ip[10] == 0xff && !ip[0]) return true;
    static const uint8_t w[][16] = {{0x26, 6, 0x47, 0, 0x47, 0, [14] = 0x11, 0x11}, {0x26, 6, 0x47, 0, 0x47, 0, [14] = 0x10, 1}, {0x20, 1, 0x48, 0x60, 0x48, 0x60, [14] = 0x88, 0x88}, {0x20, 1, 0x48, 0x60, 0x48, 0x60, [14] = 0x88, 0x44}, {0x26, 0x20, 0, 0xfe, [15] = 0xfe}, {0x26, 0x20, 0, 0xfe, [15] = 9}};
    for (size_t i = 0; i < sizeof w / sizeof *w; i++) if (!memcmp(ip, w[i], 16)) return true;
    return false;
}

/* ---------- cabeceras: IPv4 e IPv6 se tratan igual ---------- */
struct abierto { bool v6; int proto; size_t h; const uint8_t *src, *dst; uint8_t de[16], a[16]; unsigned sp, dp; };
static void larga(uint8_t o[16], const uint8_t *ip, bool v6) { if (v6) memcpy(o, ip, 16); else { memset(o, 0, 10); o[10] = o[11] = 0xff; memcpy(o + 12, ip, 4); } }
/* TCP o UDP sin fragmentar; lo demas no se toca */
static bool abre(const uint8_t *p, size_t n, struct abierto *o) {
    if (n < 28) return false;
    if (p[0] >> 4 == 4) { if ((p[9] != 6 && p[9] != 17) || (p[6] & 0x1f) || p[7]) return false; o->v6 = false; o->proto = p[9]; o->h = (size_t)(p[0] & 15) * 4; o->src = p + 12; o->dst = p + 16; if (o->h < 20) return false; }
    else if (p[0] >> 4 == 6 && n >= 48 && (p[6] == 6 || p[6] == 17)) { o->v6 = true; o->proto = p[6]; o->h = 40; o->src = p + 8; o->dst = p + 24; }
    else return false;
    if (n < o->h + (o->proto == 6 ? 20 : 8)) return false;
    larga(o->de, o->src, o->v6); larga(o->a, o->dst, o->v6); o->sp = r16(p + o->h); o->dp = r16(p + o->h + 2); return true;
}
/* Cabecera IP de una respuesta: va del destino a la app. Devuelve su tamano */
static size_t vuelta(uint8_t *r, const struct abierto *o, int proto, size_t carga) {
    if (o->v6) { memset(r, 0, 8); r[0] = 0x60; w16(r + 4, (unsigned)carga); r[6] = (uint8_t)proto; r[7] = 64; memcpy(r + 8, o->dst, 16); memcpy(r + 24, o->src, 16); return 40; }
    memset(r, 0, 20); r[0] = 0x45; w16(r + 2, (unsigned)(20 + carga)); r[8] = 64; r[9] = (uint8_t)proto; memcpy(r + 12, o->dst, 4); memcpy(r + 16, o->src, 4); w16(r + 10, cierra(suma(0, r, 20))); return 20;
}
static unsigned suma_l4(const uint8_t *r, bool v6, int proto, const uint8_t *d, size_t n) { return cierra(suma(suma((uint32_t)proto + (uint32_t)n, v6 ? r + 8 : r + 12, v6 ? 32 : 8), d, n)); }

/* Respuesta DNS a la pregunta que termina en fin */
static size_t contesta(const uint8_t *p, const struct abierto *o, size_t fin, int tipo, bool no_existe, uint8_t *r) {
    size_t q = o->h + 8, qn = fin - q, cab = o->v6 ? 40 : 20, dir = no_existe ? 0 : tipo == 1 ? 4 : tipo == 28 ? 16 : 0, n = 8 + qn + (dir ? 12 + dir : 0); if (cab + n > FILTRO_RESP) return 0;
    vuelta(r, o, 17, n); uint8_t *u = r + cab, *d = u + 8; w16(u, o->dp); w16(u + 2, o->sp); w16(u + 4, (unsigned)n); w16(u + 6, 0);
    memcpy(d, p + q, qn); d[2] = 0x80 | (d[2] & 1); d[3] = no_existe ? 0x83 : 0x80; memset(d + 6, 0, 6);
    if (dir) { uint8_t *a = d + qn; d[7] = 1; memset(a, 0, 12 + dir); a[0] = 0xc0; a[1] = 12; w16(a + 2, (unsigned)tipo); a[5] = 1; w32(a + 6, 30); w16(a + 10, (unsigned)dir); }
    unsigned c = suma_l4(r, o->v6, 17, u, n); w16(u + 6, c ? c : 0xffff); return cab + n;
}
/* Lee un nombre DNS desde i. Devuelve donde sigue, o 0 */
static size_t nombre(const uint8_t *d, size_t n, size_t i, char *s, size_t cap) {
    size_t k = 0, sigue = 0; int saltos = 0;
    while (i < n && d[i]) {
        size_t l = d[i]; if ((l & 0xc0) == 0xc0) { if (i + 1 >= n || ++saltos > 12) return 0; if (!sigue) sigue = i + 2; i = (l & 63) << 8 | d[i + 1]; continue; }
        if (l > 63 || i + 1 + l >= n || k + l + 2 > cap) return 0;
        if (k) s[k++] = '.';
        for (size_t j = 1; j <= l; j++) { uint8_t c = d[i + j]; s[k++] = c >= 'A' && c <= 'Z' ? (char)(c | 32) : c > 32 && c < 127 && c != '|' ? (char)c : '?'; }
        i += l + 1;
    }
    s[k] = 0; return i < n ? (sigue ? sigue : i + 1) : 0;
}
/* Que nombre tenia cada direccion, segun lo que contestan los DNS */
static struct { uint8_t ip[16]; char s[64]; } visto[2048];      /* con lx */
static unsigned casilla(const uint8_t ip[16]) { uint32_t h = 2166136261u; for (int i = 0; i < 16; i++) h = (h ^ ip[i]) * 16777619u; return (h ^ h >> 15) & 2047; }
static void aprende(const uint8_t *d, size_t n) {
    if (n < 12 || !(d[2] & 0x80) || r16(d + 4) != 1) return;
    char q[256], x[256]; size_t i = nombre(d, n, 12, q, sizeof q); if (!i || !q[0]) return;
    i += 4; pthread_mutex_lock(&lx);
    for (unsigned k = r16(d + 6); k && (i = nombre(d, n, i, x, sizeof x)) && i + 10 <= n; k--) {
        unsigned t = r16(d + i), l = r16(d + i + 8); i += 10; if (i + l > n) break;
        if ((t == 1 && l == 4) || (t == 28 && l == 16)) { uint8_t ip[16]; larga(ip, d + i, t == 28); unsigned c = casilla(ip); memcpy(visto[c].ip, ip, 16); snprintf(visto[c].s, sizeof visto[c].s, "%.63s", q); }
        i += l;
    }
    pthread_mutex_unlock(&lx);
}
/* true: la pregunta se contesto aqui */
static bool dns(const uint8_t *p, size_t n, const struct abierto *o, uint8_t *r, size_t *rn) {
    const uint8_t *d = p + o->h + 8; size_t dn = n - o->h - 8; if (dn < 17 || d[2] & 0xf8 || r16(d + 4) != 1) return false;
    char s[256]; size_t i = nombre(d, dn, 12, s, sizeof s); if (!i || i + 4 > dn || !s[0]) return false;
    int tipo = (int)r16(d + i), cual = -1; bool cif = false;
    pthread_mutex_lock(&lx); preguntas++;
    if (!esta(&si, s)) { if (esta(&no, s)) cual = LISTA_PROPIA; else if (op.dns_visible && cifrado(s)) cif = true; else cual = en_lista(s); }
    if (cual >= 0) {
        negadas++; int x = 0, viejo = 0; while (x < n_ult && strncmp(ult[x].s, s, sizeof ult[x].s - 1)) { if (ult[x].t < ult[viejo].t) viejo = x; x++; }
        if (x == n_ult) { if (n_ult < (int)(sizeof ult / sizeof *ult)) n_ult++; else x = viejo; snprintf(ult[x].s, sizeof ult[x].s, "%.95s", s); ult[x].veces = 0; }
        ult[x].veces++; ult[x].t = ahora(); ult[x].cual = cual;
    }
    pthread_mutex_unlock(&lx);
    if (cual < 0 && !cif) return false;
    *rn = contesta(p, o, o->h + 8 + i + 4, tipo, cif, r); return true;
}
/* ---------- nombres que ya se saben ---------- */
enum { RECUERDA = 512, VIEJO = 86400000 };
static struct { uint64_t k; uint8_t d[FILTRO_RESP - 48]; uint16_t n; int64_t t; uint32_t vida, veces; } rec[RECUERDA]; static volatile bool recuerda; static int64_t r_listas, r_viejas, r_total; static struct { uint16_t p, id; } calla[256];
/* Recorre las respuestas de d. Devuelve la vida mas corta, y con resta >= 0 les pone lo que les queda (fija > 0: eso mismo) */
static uint32_t vidas(uint8_t *d, size_t n, int64_t resta, uint32_t fija) {
    char x[256]; size_t i = nombre(d, n, 12, x, sizeof x); uint32_t m = 0xffffffff; if (!i) return 0;
    i += 4; for (unsigned k = r16(d + 6) + r16(d + 8) + r16(d + 10); k && (i = nombre(d, n, i, x, sizeof x)) && i + 10 <= n; k--) {
        uint32_t v = r32(d + i + 4); if (r16(d + i) != 41) { if (v < m) m = v; if (fija) w32(d + i + 4, fija); else if (resta >= 0) w32(d + i + 4, v > resta ? v - (uint32_t)resta : 1); } i += 10 + r16(d + i + 8);
    }
    return m;
}
static uint64_t llave(const char *s, int tipo, int tunel) { uint64_t h = clave(s, strlen(s)) ^ (uint64_t)(tipo * 131 + tunel + 1) * 0x9E3779B97F4A7C15ull; return h ? h : 1; }
/* con lx. Una respuesta buena se guarda */
static void guarda(const uint8_t *d, size_t n, int tunel, int64_t t) {
    if (n < 12 || n > sizeof rec[0].d || (d[2] & 0x82) != 0x80 || d[3] & 15 || r16(d + 4) != 1 || !r16(d + 6)) return;
    char q[256]; size_t i = nombre(d, n, 12, q, sizeof q); if (!i || i + 4 > n) return;
    uint64_t k = llave(q, (int)r16(d + i), tunel); unsigned c = (unsigned)(k % (RECUERDA / 4)) * 4, v = c; for (unsigned j = c; j < c + 4; j++) { if (rec[j].k == k) { v = j; break; } if (rec[j].t < rec[v].t) v = j; }
    uint32_t veces = rec[v].k == k ? rec[v].veces : 0; memcpy(rec[v].d, d, n); uint32_t m = vidas(rec[v].d, n, -1, 0); if (!m || m == 0xffffffff) { if (rec[v].k == k) rec[v].k = 0; return; }
    rec[v].k = k; rec[v].n = (uint16_t)n; rec[v].t = t; rec[v].vida = m > 3600 ? 3600 : m; rec[v].veces = veces;
}
/* true: r ya trae la respuesta. *tambien: es vieja, y hay que preguntar otra vez para la proxima */
static bool de_memoria(const uint8_t *p, size_t n, const struct abierto *o, int tunel, uint8_t *r, size_t *rn, bool *tambien) {
    const uint8_t *d = p + o->h + 8; size_t dn = n - o->h - 8; if (dn < 17 || d[2] & 0xf8 || r16(d + 4) != 1) return false;
    char s[256]; size_t i = nombre(d, dn, 12, s, sizeof s), cab = o->v6 ? 40 : 20; if (!i || i + 4 > dn || !s[0]) return false;
    int64_t t = ahora(); uint64_t k = llave(s, (int)r16(d + i), tunel); unsigned c = (unsigned)(k % (RECUERDA / 4)) * 4; bool bien = false; pthread_mutex_lock(&lx); r_total++;
    for (unsigned j = c; j < c + 4; j++) if (rec[j].k == k) {
        int64_t e = (t - rec[j].t) / 1000; bool vieja = e >= rec[j].vida; rec[j].veces++; if (rec[j].n < i + 4 || cab + 8 + rec[j].n > FILTRO_RESP || t - rec[j].t > VIEJO || (vieja && rec[j].veces < 2)) break;
        uint8_t *u = r + cab, *x = u + 8; size_t m = 8 + rec[j].n; vuelta(r, o, 17, m); w16(u, o->dp); w16(u + 2, o->sp); w16(u + 4, (unsigned)m); w16(u + 6, 0); memcpy(x, rec[j].d, rec[j].n); memcpy(x, d, 2); memcpy(x + 12, d + 12, i - 12); vidas(x, rec[j].n, e, vieja ? 5 : 0);
        unsigned z = suma_l4(r, o->v6, 17, u, m); w16(u + 6, z ? z : 0xffff); *rn = cab + m; *tambien = vieja || e > rec[j].vida * 4 / 5; if (*tambien) { calla[o->sp & 255].p = (uint16_t)o->sp; calla[o->sp & 255].id = (uint16_t)r16(d); } if (vieja) r_viejas++; r_listas++; bien = true; break;
    }
    pthread_mutex_unlock(&lx); return bien;
}
/* Los nombres de la casa se contestan aqui, haya listas o no */
static bool de_casa(const uint8_t *p, size_t n, const struct abierto *o, uint8_t *r, size_t *rn) {
    const uint8_t *d = p + o->h + 8; size_t dn = n - o->h - 8; if (dn < 17 || d[2] & 0xf8 || r16(d + 4) != 1) return false;
    char s[256]; size_t i = nombre(d, dn, 12, s, sizeof s); if (!i || i + 4 > dn) return false;
    uint32_t ip = casa_busca(s); if (!ip) return false;
    int tipo = (int)r16(d + i); *rn = contesta(p, o, o->h + 8 + i + 4, tipo == 1 ? 1 : 0, false, r); if (*rn && tipo == 1) { size_t cab = o->v6 ? 40 : 20; memcpy(r + *rn - 4, &ip, 4); w16(r + cab + 6, 0); unsigned c = suma_l4(r, o->v6, 17, r + cab, *rn - cab); w16(r + cab + 6, c ? c : 0xffff); } return true;
}
void filtro_recuerda(bool si) { pthread_mutex_lock(&lx); recuerda = si; if (!si) memset(rec, 0, sizeof rec); pthread_mutex_unlock(&lx); }
void filtro_olvida(void) { pthread_mutex_lock(&lx); memset(rec, 0, sizeof rec); pthread_mutex_unlock(&lx); }
void filtro_memoria(int64_t v[3]) { pthread_mutex_lock(&lx); v[0] = r_total; v[1] = r_listas; v[2] = r_viejas; pthread_mutex_unlock(&lx); }
static bool filtra(void) { bool f = op.anuncios; for (int i = 1; i < LISTAS; i++) f |= listas[i].n > 0; return f; }

/* ---------- conexiones y apps ---------- */
struct cubo { double s, b; int64_t t; };        /* fichas de subida y bajada */
struct app { int uid, modo, kbps, tunel; bool juega, mal; int64_t sube, baja, tirados, urg_t; int urg_n, urg_ps; struct cubo q; };
struct flujo { uint8_t ip[16]; uint16_t aqui, alla; uint8_t proto; bool corte, interna; int16_t app, dest; int64_t visto, corte_t, vent; uint32_t en_vent, bps; };
struct destino { int uid; char s[64]; uint8_t ip[16]; int64_t sube, baja, t, claro; };       /* claro: lo que paso sin cifrar */
enum { CUBETAS = 512, VIAS = 4, APPS = 256, DESTINOS = 1024, PESADO = 60000 };       /* bytes por segundo */
static struct flujo fl[CUBETAS][VIAS]; static struct app ap[APPS]; static int n_ap; static struct destino de[DESTINOS]; static int n_de;
static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static int64_t cortadas;
static struct { int uid, modo; } regla[128]; static int n_regla;
static int juegos[64], n_juegos, juego_kbps, fila_b, fila_s; static struct cubo resto, total, total_s;

static int32_t prestado[65536];      /* puerto nuestro -> uid + 2 de la app para la que trabaja */
static int modo_de(int uid) { for (int i = 0; i < n_regla; i++) if (regla[i].uid == uid) return regla[i].modo; return MODO_NORMAL; }
static int dobles[64], n_dobles; static bool dobles_menos;       /* menos: usan los dos todas, salvo las de la lista */
static bool es_doble(int uid) { bool e = false; for (int i = 0; i < n_dobles; i++) e |= dobles[i] == uid; return dobles_menos ? !e && uid >= 10000 : e; }
static int libres[64], n_libres;
static bool es_libre(int uid) { for (int i = 0; i < n_libres; i++) if (libres[i] == uid) return true; return false; }
static bool juega(int uid) { for (int i = 0; i < n_juegos; i++) if (juegos[i] == uid) return true; return false; }
/* Por cual VPN sale cada app, y a cuales se les pone mal internet */
static struct { int uid, tunel; } desvio[64]; static int n_desvio, malos[64], n_malos; static int32_t pregunta_de[65536];        /* puerto de una pregunta de nombres -> uid + 2 */
static int tunel_de(int uid) { for (int i = 0; i < n_desvio; i++) if (desvio[i].uid == uid) return desvio[i].tunel; return 0; }
static bool es_malo(int uid) { for (int i = 0; i < n_malos; i++) if (malos[i] == uid) return true; return false; }
static int app_de(int uid) {        /* con mx. La 0 junta lo que no se sabe de quien es */
    if (!n_ap) { ap[0] = (struct app){.uid = -1}; n_ap = 1; }
    for (int i = 0; i < n_ap; i++) if (ap[i].uid == uid) return i;
    if (n_ap == APPS) return 0;
    ap[n_ap] = (struct app){.uid = uid, .modo = uid == op.uid_propio ? MODO_NORMAL : modo_de(uid) & 15, .kbps = modo_de(uid) >> 4, .juega = juega(uid), .tunel = tunel_de(uid), .mal = es_malo(uid)}; return n_ap++;
}
static int destino_de(int uid, const uint8_t ip[16], int64_t t) {      /* con mx */
    char s[64]; pthread_mutex_lock(&lx); unsigned c = casilla(ip); bool hay = !memcmp(visto[c].ip, ip, 16) && visto[c].s[0]; if (hay) memcpy(s, visto[c].s, 64); pthread_mutex_unlock(&lx);
    if (!hay) { memset(s, 0, sizeof s); if (ip[10] == 0xff && !ip[0]) inet_ntop(AF_INET, ip + 12, s, sizeof s); else inet_ntop(AF_INET6, ip, s, sizeof s); }
    int o = 0; for (int i = 0; i < n_de; i++) { if (de[i].uid == uid && !strcmp(de[i].s, s)) return i; if (de[i].t < de[o].t) o = i; }
    if (n_de < DESTINOS) o = n_de++; else for (int i = 0; i < CUBETAS; i++) for (int j = 0; j < VIAS; j++) if (fl[i][j].dest == o) fl[i][j].dest = -1;
    de[o] = (struct destino){.uid = uid, .t = t}; memcpy(de[o].s, s, 64); memcpy(de[o].ip, ip, 16); return o;
}
static struct flujo *buscar(int proto, const uint8_t ip[16], unsigned aqui, unsigned alla, bool nuevo, int64_t t, bool *es_nuevo) {
    uint32_t a, b4; memcpy(&a, ip + 12, 4); memcpy(&b4, ip + 4, 4); uint32_t h = (a ^ b4 * 31 ^ (aqui << 16 | alla) ^ (uint32_t)proto) * 2654435761u; struct flujo *b = fl[h >> 23], *o = b;
    for (int i = 0; i < VIAS; i++) { if (b[i].proto == proto && b[i].aqui == aqui && b[i].alla == alla && !memcmp(b[i].ip, ip, 16)) return &b[i]; if (b[i].visto < o->visto) o = &b[i]; }
    if (!nuevo) return NULL;
    *o = (struct flujo){.aqui = (uint16_t)aqui, .alla = (uint16_t)alla, .proto = (uint8_t)proto, .visto = t, .vent = t, .dest = -1}; memcpy(o->ip, ip, 16); *es_nuevo = true; return o;
}
static void contar(struct flujo *f, size_t n, int64_t t, bool sale) {
    f->visto = t; f->en_vent += (uint32_t)n; if (t - f->vent >= 1000) { f->bps = (uint32_t)((int64_t)f->en_vent * 1000 / (t - f->vent)); f->en_vent = 0; f->vent = t; }
    struct app *a = &ap[f->app]; if (sale) a->sube += (int64_t)n; else a->baja += (int64_t)n;
    if (f->dest >= 0) { struct destino *d = &de[f->dest]; d->t = t; if (n > 80 && f->proto == 6 && (f->alla == 80 || f->alla == 8080 || f->alla == 21 || f->alla == 23 || f->alla == 25 || f->alla == 110 || f->alla == 143 || f->alla == 1883)) d->claro += (int64_t)n; if (sale) d->sube += (int64_t)n; else d->baja += (int64_t)n; }
    if (f->proto == 17 && f->alla != 443 && f->aqui != 443) { a->urg_n++; if (t - a->urg_t >= 1000) { a->urg_ps = t - a->urg_t < 3000 ? (int)(a->urg_n * 1000 / (t - a->urg_t)) : 0; a->urg_n = 0; a->urg_t = t; } }
}
/* Deja pasar hasta kbps. Los acuses y saludos (chicos) siempre pasan */
static bool cabe(struct cubo *q, bool sale, size_t n, int64_t t, int kbps, int rafaga_ms) {
    double v = kbps * .125, tope = v * rafaga_ms > 24000 ? v * rafaga_ms : 24000;       /* v: bytes por milisegundo */
    if (!q->t) q->s = q->b = tope;
    double d = (double)(t - q->t) * v; q->t = t; q->s = q->s + d < tope ? q->s + d : tope; q->b = q->b + d < tope ? q->b + d : tope;
    double *f = sale ? &q->s : &q->b; if (*f < (double)n) return false;
    *f -= (double)n; return true;
}
/* Los tres frenos: el de la app, el de "se esta jugando" y el de la fila */
static bool pasa_topes(struct app *a, const struct flujo *f, const uint8_t *p, size_t n, int64_t t, bool sale) {
    if (n <= 100) return true;
    bool ok = a->modo != MODO_FRENO || cabe(&a->q, sale, n, t, a->kbps ? a->kbps : op.freno_kbps, 250);
    if (a->uid == op.uid_propio && f->alla != 443) return ok;
    if (ok && juego_kbps && !a->juega && a->uid != op.uid_propio) ok = cabe(&resto, sale, n, t, juego_kbps, 80);
    if (ok && fila_b && !a->juega && !is_urgent(p, n)) {
        ok = sale ? cabe(&total_s, true, n, t, fila_s, 40) : cabe(&total, false, n, t, fila_b, 40);
    }
    if (!ok) a->tirados++;
    return ok;
}

/* Le dice a la app que esa conexion se cerro, para que no se quede esperando */
static size_t rechaza(const uint8_t *p, size_t n, const struct abierto *o, uint8_t *r) {
    size_t cab = o->v6 ? 40 : 20;
    if (o->proto == 6) {
        const uint8_t *q = p + o->h; size_t th = (size_t)(q[12] >> 4) * 4, datos = n > o->h + th ? n - o->h - th : 0; if (q[13] & 4) return 0;
        vuelta(r, o, 6, 20); uint8_t *x = r + cab; memset(x, 0, 20); w16(x, o->dp); w16(x + 2, o->sp); if (q[13] & 16) memcpy(x + 4, q + 8, 4);
        w32(x + 8, r32(q + 4) + (uint32_t)datos + (q[13] & 2 ? 1 : 0) + (q[13] & 1)); x[12] = 0x50; x[13] = 0x14; w16(x + 16, suma_l4(r, o->v6, 6, x, 20)); return cab + 20;
    }
    size_t c = o->h + 8; vuelta(r, o, o->v6 ? 58 : 1, 8 + c); uint8_t *x = r + cab; memset(x, 0, 8); x[0] = o->v6 ? 1 : 3; x[1] = o->v6 ? 4 : 3; memcpy(x + 8, p, c);
    w16(x + 2, o->v6 ? suma_l4(r, true, 58, x, 8 + c) : cierra(suma(0, x, 8 + c))); return cab + 8 + c;
}

bool filtro_sale(const uint8_t *p, size_t n, uint8_t r[FILTRO_RESP], size_t *rn) {
    struct abierto o; *rn = 0; if (!abre(p, n, &o)) return true;
    if (op.sin_basura && o.proto == 17 && (o.dp == 137 || o.dp == 138 || o.dp == 5355) && (o.v6 || p[16] >= 224 || p[19] == 255)) return false;
    if (o.proto == 17 && o.dp == 53) {
        bool l = false, tambien = false; int tun = 0; if (((n_libres && filtra()) || n_desvio || n_malos || cap_de() != CAP_NADIE) && dueno) { int u = dueno(17, o.v6 ? 16 : 4, o.src, (int)o.sp, o.dst, 53); pthread_mutex_lock(&mx); l = u >= 0 && es_libre(u); tun = tunel_de(u); pregunta_de[o.sp] = u + 2; pthread_mutex_unlock(&mx); } else pregunta_de[o.sp] = 0;
        if (de_casa(p, n, &o, r, rn)) return false;
        if (!l && filtra() && dns(p, n, &o, r, rn)) return false;
        return !recuerda || !de_memoria(p, n, &o, tun, r, rn, &tambien) || tambien;
    }
    int64_t t = ahora(); bool nuevo = false, tapa = op.dns_visible && filtra(), saludo = o.proto == 6 && (p[o.h + 13] & 0x12) == 2;
    pthread_mutex_lock(&mx);
    struct flujo *f = buscar(o.proto, o.a, o.sp, o.dp, true, t, &nuevo);
    if (nuevo || (saludo && t - f->visto > 1000)) {           /* un puerto reusado puede ser de otra app */
        pthread_mutex_unlock(&mx); int uid = dueno ? dueno(o.proto, o.v6 ? 16 : 4, o.src, (int)o.sp, o.dst, (int)o.dp) : -1; pthread_mutex_lock(&mx);
        if (uid == op.uid_propio && o.proto == 6 && prestado[o.sp]) uid = prestado[o.sp] - 2;
        nuevo = false; f = buscar(o.proto, o.a, o.sp, o.dp, true, t, &nuevo); f->corte = f->interna = false; f->app = (int16_t)app_de(uid < 0 ? -1 : uid); f->dest = (int16_t)destino_de(ap[f->app].uid, o.a, t);
    }
    struct app *a = &ap[f->app]; bool propio = a->uid == op.uid_propio, pasa = true, avisa = false;
    if (f->corte) { if (t > f->corte_t) f->corte = false; else pasa = false, avisa = true; }
    /* Lo que no se puede repartir (QUIC e IPv6) se rechaza al nacer: la app abre enseguida una conexion normal, y esa si */
    if (pasa && (n_dobles || dobles_menos) && ((o.proto == 17 && o.dp == 443) || (o.v6 && saludo && (o.a[0] & 0xe0) == 0x20))) if (es_doble(a->uid)) { pasa = false; avisa = true; }
    if (pasa && !propio) {
        if (a->modo == MODO_BLOQUEO) { pasa = false; avisa = true; }
        else if (tapa && !es_libre(a->uid) && (o.dp == 853 || (o.dp == 443 && ip_dns(o.a)))) { pasa = false; avisa = true; }
        else if (op.sin_quic && o.proto == 17 && o.dp == 443) { pasa = false; avisa = true; }
    }
    if (pasa && !f->interna) pasa = pasa_topes(a, f, p, n, t, true);
    if (o.proto == 6 && p[o.h + 13] & 4) pasa = true;             /* la despedida siempre sale: asi el servidor deja de mandar */
    if (pasa && !f->interna) contar(f, n, t, true); else f->visto = t;
    pthread_mutex_unlock(&mx);
    if (!pasa && avisa) *rn = rechaza(p, n, &o, r);
    return pasa;
}

bool filtro_entra(const uint8_t *p, size_t n) {
    struct abierto o; if (!abre(p, n, &o)) return true;
    if (o.proto == 17 && o.sp == 53) {
        const uint8_t *d = p + o.h + 8; size_t dn = n - o.h - 8; aprende(d, dn); if (!recuerda || dn < 12) return true;
        int tun = 0; if (n_desvio && pregunta_de[o.dp]) { pthread_mutex_lock(&mx); tun = tunel_de(pregunta_de[o.dp] - 2); pthread_mutex_unlock(&mx); }
        pthread_mutex_lock(&lx); guarda(d, dn, tun, ahora()); bool ya = calla[o.dp & 255].p == o.dp && calla[o.dp & 255].id == r16(d); if (ya) calla[o.dp & 255].p = 0; pthread_mutex_unlock(&lx); return !ya;      /* la app ya tenia su respuesta */
    }
    int64_t t = ahora(); bool pasa = true; pthread_mutex_lock(&mx);
    struct flujo *f = buscar(o.proto, o.de, o.dp, o.sp, false, t, NULL);
    if (f) {
        struct app *a = &ap[f->app];
        if (f->corte && t < f->corte_t) pasa = false;       /* sin datos nuevos el aviso de cierre cae justo donde la app lo espera */
        else if (a->modo == MODO_BLOQUEO && o.proto == 17) pasa = false;      /* en TCP el telefono contesta que ya cerro y el servidor para */
        else pasa = pasa_topes(a, f, p, n, t, false);
        if (pasa) contar(f, n, t, false); else f->visto = t;
    }
    pthread_mutex_unlock(&mx); return pasa;
}

int filtro_cortar(int uid) {
    int k = 0; int64_t t = ahora(); pthread_mutex_lock(&mx);
    for (int i = 0; i < CUBETAS; i++) for (int j = 0; j < VIAS; j++) {
        struct flujo *f = &fl[i][j]; if (!f->proto || t - f->visto > 5000 || ap[f->app].uid == op.uid_propio) continue;
        if (uid >= 0 ? ap[f->app].uid != uid : f->bps < PESADO || (f->proto == 17 && f->alla != 443)) continue;      /* los juegos y llamadas no se tocan */
        f->corte = true; f->corte_t = t + (f->proto == 6 ? 1500 : 6000); f->bps = 0; k++;
    }
    cortadas += k; pthread_mutex_unlock(&mx); return k;
}

void filtro_iniciar(filtro_dueno f) { pthread_mutex_lock(&mx); dueno = f; memset(fl, 0, sizeof fl); n_ap = n_de = 0; pthread_mutex_unlock(&mx); }
void filtro_opciones(const struct filtro_opts *o) { pthread_mutex_lock(&mx); op = *o; pthread_mutex_unlock(&mx); }
void filtro_reglas(const int *uid, const int *modo, int n) {
    pthread_mutex_lock(&mx); n_regla = 0; for (int i = 0; i < n && i < 128; i++) { regla[n_regla].uid = uid[i]; regla[n_regla++].modo = modo[i]; }
    for (int i = 0; i < n_ap; i++) { int m = ap[i].uid == op.uid_propio || ap[i].uid < 0 ? MODO_NORMAL : modo_de(ap[i].uid); ap[i].modo = m & 15; ap[i].kbps = m >> 4; ap[i].q.t = 0; }
    pthread_mutex_unlock(&mx);
}
int filtro_apps(int64_t *v, int max) {
    static int act[APPS]; static int64_t bps[APPS]; int k = 0; int64_t t = ahora(); pthread_mutex_lock(&mx); memset(act, 0, sizeof act); memset(bps, 0, sizeof bps);
    for (int i = 0; i < CUBETAS; i++) for (int j = 0; j < VIAS; j++) { struct flujo *f = &fl[i][j]; if (f->proto && !f->interna && t - f->visto < 10000) { act[f->app]++; if (t - f->visto < 1500) bps[f->app] += f->bps; } }
    for (int i = 0; i < n_ap && k < max; i++) { if (!(ap[i].sube + ap[i].baja + ap[i].tirados) && !act[i]) continue; int64_t *q = v + FILTRO_CAMPOS * k++; q[0] = ap[i].uid; q[1] = ap[i].sube; q[2] = ap[i].baja; q[3] = act[i]; q[4] = bps[i]; q[5] = ap[i].tirados; q[6] = t - ap[i].urg_t < 2500 ? ap[i].urg_ps : 0; }
    pthread_mutex_unlock(&mx); return k;
}
void filtro_cuentas(int64_t v[4]) { pthread_mutex_lock(&lx); v[0] = preguntas; v[1] = negadas; v[2] = listas[0].n; pthread_mutex_unlock(&lx); pthread_mutex_lock(&mx); v[3] = cortadas; pthread_mutex_unlock(&mx); }
void filtro_bloqueados(char *o, size_t cap) {
    pthread_mutex_lock(&lx); int64_t t = ahora(); size_t k = 0; bool ya[80] = {0}; if (cap) *o = 0;
    for (int i = 0; i < n_ult; i++) {
        int m = -1; for (int j = 0; j < n_ult; j++) if (!ya[j] && (m < 0 || ult[j].t >= ult[m].t)) m = j;
        ya[m] = true; int w = snprintf(o + k, cap - k, "%s|%u|%lld|%d\n", ult[m].s, ult[m].veces, (long long)((t - ult[m].t) / 1000), ult[m].cual); if (w < 0 || (size_t)w >= cap - k) { o[k] = 0; break; } k += (size_t)w;
    }
    pthread_mutex_unlock(&lx);
}
void filtro_juego(const int *uid, int n, int kbps) {
    pthread_mutex_lock(&mx); n_juegos = n > 64 ? 64 : n; if (n_juegos) memcpy(juegos, uid, (size_t)n_juegos * sizeof *uid);
    for (int i = 0; i < n_ap; i++) ap[i].juega = juega(ap[i].uid);
    if (!juego_kbps) resto.t = 0;
    juego_kbps = kbps; pthread_mutex_unlock(&mx);
}
void filtro_libres(const int *uid, int n) { pthread_mutex_lock(&mx); n_libres = n > 64 ? 64 : n; if (n_libres) memcpy(libres, uid, (size_t)n_libres * sizeof *uid); pthread_mutex_unlock(&mx); }
void filtro_fila(int b, int s) { pthread_mutex_lock(&mx); if (!fila_b) total.t = 0; fila_b = b; fila_s = s > 0 ? s : b; pthread_mutex_unlock(&mx); }
static int mas(const void *x, const void *y) { const struct destino *a = x, *b = y; int64_t p = a->sube + a->baja, q = b->sube + b->baja; return p < q ? 1 : p > q ? -1 : 0; }
void filtro_destinos(int uid, char *o, size_t cap) {
    if (cap) *o = 0;
    struct destino *v = malloc(sizeof de); if (!v) return;
    int k = 0; size_t w = 0; int64_t t = ahora(); pthread_mutex_lock(&mx); for (int i = 0; i < n_de; i++) if (de[i].uid == uid && de[i].sube + de[i].baja) v[k++] = de[i]; pthread_mutex_unlock(&mx);
    qsort(v, (size_t)k, sizeof *v, mas);
    for (int i = 0; i < k && i < 100; i++) {
        pthread_mutex_lock(&lx); bool malo = false; for (int j = 0; j < LISTAS; j++) malo |= esta(&listas[j], v[i].s); pthread_mutex_unlock(&lx);
        int x = snprintf(o + w, cap - w, "%s|%lld|%lld|%lld|%d|%lld|%u.%u.%u.%u\n", v[i].s, (long long)v[i].sube, (long long)v[i].baja, (long long)((t - v[i].t) / 1000), malo, (long long)v[i].claro, v[i].ip[12], v[i].ip[13], v[i].ip[14], v[i].ip[15]); if (x < 0 || (size_t)x >= cap - w) { o[w] = 0; break; } w += (size_t)x;
    }
    free(v);
}
/* Con quien se habla ahora, de cualquier app: "ip|uid|sube|baja|segundos|nombre". Solo IPv4 y lo de los ultimos minutos */
void filtro_mundo(char *o, size_t cap) {
    if (cap) *o = 0;
    struct destino *v = malloc(sizeof de); if (!v) return;
    int k = 0; size_t w = 0; int64_t t = ahora(); pthread_mutex_lock(&mx); for (int i = 0; i < n_de; i++) if (de[i].ip[10] == 0xff && !de[i].ip[0] && t - de[i].t < 300000 && de[i].sube + de[i].baja) v[k++] = de[i]; pthread_mutex_unlock(&mx);
    qsort(v, (size_t)k, sizeof *v, mas);
    for (int i = 0; i < k && i < 120; i++) {
        int x = snprintf(o + w, cap - w, "%u.%u.%u.%u|%d|%lld|%lld|%lld|%s\n", v[i].ip[12], v[i].ip[13], v[i].ip[14], v[i].ip[15], v[i].uid, (long long)v[i].sube, (long long)v[i].baja, (long long)((t - v[i].t) / 1000), v[i].s); if (x < 0 || (size_t)x >= cap - w) { o[w] = 0; break; } w += (size_t)x;
    }
    free(v);
}
void filtro_suma(const int *uid, int n, bool menos) { pthread_mutex_lock(&mx); dobles_menos = menos; n_dobles = n > 64 ? 64 : n; if (n_dobles) memcpy(dobles, uid, (size_t)n_dobles * sizeof *uid); pthread_mutex_unlock(&mx); }
bool filtro_escogida(const uint8_t *p, size_t n) {
    struct abierto o; if ((!n_dobles && !dobles_menos) || !abre(p, n, &o) || o.v6 || o.proto != 6 || (p[o.h + 13] & 0x12) != 2) return false;
    bool si_ = false; pthread_mutex_lock(&mx); struct flujo *f = buscar(6, o.a, o.sp, o.dp, false, 0, NULL); if (f) si_ = es_doble(ap[f->app].uid); pthread_mutex_unlock(&mx); return si_;
}
int filtro_mudar(bool (*otro)(int), bool todas) {
    int k = 0; int64_t t = ahora(); struct flujo *mejor = NULL; static int van[APPS]; pthread_mutex_lock(&mx); memset(van, 0, sizeof van);
#define SIRVE(f) ((f)->proto == 6 && t - (f)->visto < 1500 && (f)->bps >= PESADO / 2 && !(f)->corte && ap[(f)->app].uid != op.uid_propio && es_doble(ap[(f)->app].uid) && !otro((f)->aqui))
    for (int i = 0; i < CUBETAS; i++) for (int j = 0; j < VIAS; j++) { struct flujo *f = &fl[i][j]; if (SIRVE(f)) van[f->app]++; }
    for (int i = 0; i < CUBETAS; i++) for (int j = 0; j < VIAS; j++) {
        struct flujo *f = &fl[i][j]; if (!SIRVE(f)) continue;
        if (todas) { f->corte = true; f->corte_t = t + 1500; f->bps = 0; k++; } else if (van[f->app] >= 2 && (!mejor || f->bps < mejor->bps)) mejor = f;
    }
#undef SIRVE
    if (mejor) { mejor->corte = true; mejor->corte_t = t + 1500; mejor->bps = 0; k = 1; }
    pthread_mutex_unlock(&mx); return k;
}
void filtro_desvia(const int *uid, const int *tunel, int n) { pthread_mutex_lock(&mx); n_desvio = n > 64 ? 64 : n; for (int i = 0; i < n_desvio; i++) { desvio[i].uid = uid[i]; desvio[i].tunel = tunel[i]; } for (int i = 0; i < n_ap; i++) ap[i].tunel = tunel_de(ap[i].uid); pthread_mutex_unlock(&mx); }
void filtro_malos(const int *uid, int n) { pthread_mutex_lock(&mx); n_malos = n > 64 ? 64 : n; if (n_malos) memcpy(malos, uid, (size_t)n_malos * sizeof *uid); for (int i = 0; i < n_ap; i++) ap[i].mal = es_malo(ap[i].uid); pthread_mutex_unlock(&mx); }
bool filtro_ruta(const uint8_t *p, size_t n, bool entra, struct filtro_ruta *r) {
    *r = (struct filtro_ruta){-1, 0, false}; struct abierto o; if (!abre(p, n, &o)) return false;
    bool hay = false; pthread_mutex_lock(&mx);
    if (o.proto == 17 && (entra ? o.sp : o.dp) == 53) { int u = pregunta_de[entra ? o.dp : o.sp]; if (u) { hay = true; r->uid = u - 2; r->tunel = tunel_de(u - 2); r->mal = es_malo(u - 2); } }
    else { struct flujo *f = buscar(o.proto, entra ? o.de : o.a, entra ? o.dp : o.sp, entra ? o.sp : o.dp, false, 0, NULL); if (f) { struct app *a = &ap[f->app]; hay = true; *r = (struct filtro_ruta){a->uid, a->tunel, a->mal}; } }
    pthread_mutex_unlock(&mx); return hay;
}
int filtro_de_quien(const uint8_t *p, size_t n) {
    struct abierto o; int r = -2; if (!abre(p, n, &o) || o.v6 || o.proto != 6 || (p[o.h + 13] & 0x12) != 2) return r;
    pthread_mutex_lock(&mx); struct flujo *f = buscar(6, o.a, o.sp, o.dp, false, 0, NULL); if (f && !prestado[o.sp]) r = ap[f->app].uid; pthread_mutex_unlock(&mx); return r;
}
void filtro_interna(const uint8_t *p, size_t n) { struct abierto o; if (!abre(p, n, &o)) return; pthread_mutex_lock(&mx); struct flujo *f = buscar(o.proto, o.a, o.sp, o.dp, false, 0, NULL); if (f) f->interna = true; pthread_mutex_unlock(&mx); }
void filtro_prestado(int puerto, int uid) { if (puerto > 0 && puerto < 65536) { pthread_mutex_lock(&mx); prestado[puerto] = uid + 2; pthread_mutex_unlock(&mx); } }
void filtro_anota(const uint8_t *p, size_t n) { struct abierto o; if (!abre(p, n, &o)) return; int64_t t = ahora(); pthread_mutex_lock(&mx); struct flujo *f = buscar(o.proto, o.de, o.dp, o.sp, false, t, NULL); if (f) contar(f, n, t, false); pthread_mutex_unlock(&mx); }
size_t dns_vuelta(const uint8_t *q, size_t qn, uint8_t *o, size_t dn) {
    struct abierto a; if (!abre(q, qn, &a) || a.proto != 17) return 0;
    size_t cab = a.v6 ? 40 : 20; memmove(o + cab + 8, o + 48, dn); vuelta(o, &a, 17, 8 + dn); uint8_t *u = o + cab; w16(u, a.dp); w16(u + 2, a.sp); w16(u + 4, (unsigned)(8 + dn)); w16(u + 6, 0); unsigned c = suma_l4(o, a.v6, 17, u, 8 + dn); w16(u + 6, c ? c : 0xffff); return cab + 8 + dn;
}
