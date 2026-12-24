/* SPDX-License-Identifier: GPL-2.0-only */
#include "filtro.h"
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
static struct nombres lista, si, no;        /* de fabrica, permitidos y bloqueados a mano */
static int64_t preguntas, negadas;
static struct { char s[96]; uint32_t veces; int64_t t; } ult[80]; static int n_ult;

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
int filtro_lista(const char *t, size_t n) { struct nombres r = leer(t, n); int k = r.n; cambiar(&lista, r); return k; }
void filtro_excepciones(const char *p, const char *b) { cambiar(&si, leer(p, strlen(p))); cambiar(&no, leer(b, strlen(b))); }
/* El nombre o cualquiera de los que lo contienen: anuncios.ejemplo.com cae si ejemplo.com esta en la lista */
static bool esta(const struct nombres *l, const char *s) {
    if (!l->n) return false;
    for (;;) { uint64_t h = clave(s, strlen(s)); if (bsearch(&h, l->v, (size_t)l->n, sizeof h, cmp)) return true; if (!(s = strchr(s, '.'))) return false; s++; }
}
static bool termina(const char *s, const char *f) { size_t a = strlen(s), b = strlen(f); return a >= b && !strcmp(s + a - b, f) && (a == b || s[a - b - 1] == '.'); }
/* Servidores de DNS cifrado: Chrome, Firefox y Android los prueban solos y regresan al normal si no contestan */
static bool cifrado(const char *s) {
    static const char *const v[] = {"use-application-dns.net", "dns.google", "dns.google.com", "cloudflare-dns.com", "one.one.one.one", "dns.quad9.net", "dns.adguard.com", "dns.adguard-dns.com", "doh.opendns.com", "dns.nextdns.io", "doh.cleanbrowsing.org", "dns.mullvad.net"};
    for (size_t i = 0; i < sizeof v / sizeof *v; i++) if (termina(s, v[i])) return true;
    return false;
}
static bool ip_dns(uint32_t ip) {
    static const uint8_t v[][4] = {{1, 1, 1, 1}, {1, 0, 0, 1}, {8, 8, 8, 8}, {8, 8, 4, 4}, {9, 9, 9, 9}, {149, 112, 112, 112}, {94, 140, 14, 14}, {94, 140, 15, 15}, {208, 67, 222, 222}, {208, 67, 220, 220}};
    for (size_t i = 0; i < sizeof v / sizeof *v; i++) if (!memcmp(&ip, v[i], 4)) return true;
    return false;
}

/* Respuesta DNS a la pregunta que empieza en q. El paquete va del servidor a la app */
static size_t contesta(const uint8_t *p, size_t h, size_t fin, int tipo, bool no_existe, uint8_t *r) {
    size_t qn = fin - (h + 8), t = 28 + qn; if (t + 28 > FILTRO_RESP) return 0;
    memset(r, 0, 28); r[0] = 0x45; r[8] = 64; r[9] = 17; memcpy(r + 12, p + 16, 4); memcpy(r + 16, p + 12, 4);
    memcpy(r + 20, p + h + 2, 2); memcpy(r + 22, p + h, 2);
    uint8_t *d = r + 28; memcpy(d, p + h + 8, qn); d[2] = 0x80 | (d[2] & 1); d[3] = no_existe ? 0x83 : 0x80; memset(d + 6, 0, 6);
    size_t dir = no_existe ? 0 : tipo == 1 ? 4 : tipo == 28 ? 16 : 0;
    if (dir) { uint8_t *a = r + t; d[7] = 1; memset(a, 0, 12 + dir); a[0] = 0xc0; a[1] = 12; w16(a + 2, (unsigned)tipo); a[5] = 1; w32(a + 6, 30); w16(a + 10, (unsigned)dir); t += 12 + dir; }
    w16(r + 2, (unsigned)t); w16(r + 24, (unsigned)(t - 20)); w16(r + 10, cierra(suma(0, r, 20))); return t;
}
/* true: la pregunta se contesto aqui */
static bool dns(const uint8_t *p, size_t n, size_t h, uint8_t *r, size_t *rn) {
    const uint8_t *d = p + h + 8; if (n < h + 8 + 17 || d[2] & 0xf8 || r16(d + 4) != 1) return false;
    char s[256]; size_t k = 0, i = h + 8 + 12;
    while (i < n && p[i]) {
        size_t l = p[i]; if (l > 63 || i + 1 + l >= n || k + l + 1 >= sizeof s) return false;
        if (k) s[k++] = '.';
        for (size_t j = 1; j <= l; j++) { uint8_t c = p[i + j]; s[k++] = c >= 'A' && c <= 'Z' ? (char)(c | 32) : c > 32 && c < 127 && c != '|' ? (char)c : '?'; }
        i += l + 1;
    }
    s[k] = 0; if (i + 5 > n || !k) return false;
    int tipo = (int)r16(p + i + 1); size_t fin = i + 5; bool mal, cif = false;
    pthread_mutex_lock(&lx); preguntas++;
    mal = !esta(&si, s) && (esta(&no, s) || (cif = op.dns_visible && cifrado(s)) || esta(&lista, s));
    if (mal && !cif) {
        negadas++; int x = 0, viejo = 0; while (x < n_ult && strncmp(ult[x].s, s, sizeof ult[x].s - 1)) { if (ult[x].t < ult[viejo].t) viejo = x; x++; }
        if (x == n_ult) { if (n_ult < (int)(sizeof ult / sizeof *ult)) n_ult++; else x = viejo; snprintf(ult[x].s, sizeof ult[x].s, "%.95s", s); ult[x].veces = 0; }
        ult[x].veces++; ult[x].t = ahora();
    }
    pthread_mutex_unlock(&lx);
    if (!mal) return false;
    *rn = contesta(p, h, fin, tipo, cif, r); return true;
}

/* ---------- conexiones y apps ---------- */
struct app { int uid, modo; int64_t sube, baja, tirados; double ficha_s, ficha_b; int64_t t; };
struct flujo { uint32_t ip; uint16_t aqui, alla; uint8_t proto; bool corte; int16_t app; int64_t visto, corte_t, vent; uint32_t en_vent, bps; };
enum { CUBETAS = 512, VIAS = 4, APPS = 256, PESADO = 60000 };       /* bytes por segundo */
static struct flujo fl[CUBETAS][VIAS]; static struct app ap[APPS]; static int n_ap;
static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static int64_t cortadas;
static struct { int uid, modo; } regla[128]; static int n_regla;

static int modo_de(int uid) { for (int i = 0; i < n_regla; i++) if (regla[i].uid == uid) return regla[i].modo; return MODO_NORMAL; }
static int app_de(int uid) {        /* con mx. La 0 junta lo que no se sabe de quien es */
    if (!n_ap) { ap[0] = (struct app){.uid = -1}; n_ap = 1; }
    for (int i = 0; i < n_ap; i++) if (ap[i].uid == uid) return i;
    if (n_ap == APPS) return 0;
    ap[n_ap] = (struct app){.uid = uid, .modo = uid == op.uid_propio ? MODO_NORMAL : modo_de(uid)}; return n_ap++;
}
static struct flujo *buscar(int proto, uint32_t ip, unsigned aqui, unsigned alla, bool nuevo, int64_t t, bool *es_nuevo) {
    uint32_t h = (ip ^ (aqui << 16 | alla) ^ (uint32_t)proto) * 2654435761u; struct flujo *b = fl[h >> 23], *o = b;
    for (int i = 0; i < VIAS; i++) { if (b[i].proto == proto && b[i].ip == ip && b[i].aqui == aqui && b[i].alla == alla) return &b[i]; if (b[i].visto < o->visto) o = &b[i]; }
    if (!nuevo) return NULL;
    *o = (struct flujo){.ip = ip, .aqui = (uint16_t)aqui, .alla = (uint16_t)alla, .proto = (uint8_t)proto, .visto = t, .vent = t}; *es_nuevo = true; return o;
}
static void contar(struct flujo *f, size_t n, int64_t t) {
    f->visto = t; f->en_vent += (uint32_t)n; if (t - f->vent >= 1000) { f->bps = (uint32_t)((int64_t)f->en_vent * 1000 / (t - f->vent)); f->en_vent = 0; f->vent = t; }
}
/* Deja pasar hasta el tope de la app. Los acuses y saludos (chicos) siempre pasan */
static bool cabe(struct app *a, double *ficha, size_t n, int64_t t) {
    if (n <= 90) return true;
    double v = op.freno_kbps * .125, tope = v * 250 > 24000 ? v * 250 : 24000;       /* bytes por milisegundo; aguanta rafagas de un cuarto de segundo */
    if (!a->t) a->ficha_s = a->ficha_b = tope;
    double d = (double)(t - a->t) * v; a->t = t; a->ficha_s = a->ficha_s + d < tope ? a->ficha_s + d : tope; a->ficha_b = a->ficha_b + d < tope ? a->ficha_b + d : tope;
    if (*ficha < (double)n) { a->tirados++; return false; }
    *ficha -= (double)n; return true;
}

/* Le dice a la app que esa conexion se cerro, para que no se quede esperando */
static size_t rechaza(const uint8_t *p, size_t n, size_t h, uint8_t *r) {
    memset(r, 0, 48); r[0] = 0x45; r[8] = 64; memcpy(r + 12, p + 16, 4); memcpy(r + 16, p + 12, 4); size_t t;
    if (p[9] == 6) {
        const uint8_t *q = p + h; size_t th = (size_t)(q[12] >> 4) * 4, datos = n > h + th ? n - h - th : 0; uint8_t *o = r + 20;
        if (q[13] & 4) return 0;
        memcpy(o, q + 2, 2); memcpy(o + 2, q, 2); if (q[13] & 16) memcpy(o + 4, q + 8, 4);
        w32(o + 8, r32(q + 4) + (uint32_t)datos + (q[13] & 2 ? 1 : 0) + (q[13] & 1)); o[12] = 0x50; o[13] = 0x14; r[9] = 6; t = 40;
        w16(o + 16, cierra(suma(suma(6 + 20, r + 12, 8), o, 20)));
    } else {
        size_t c = h + 8; r[9] = 1; r[20] = 3; r[21] = 3; memcpy(r + 28, p, c); t = 28 + c; w16(r + 22, cierra(suma(0, r + 20, 8 + c)));
    }
    w16(r + 2, (unsigned)t); w16(r + 10, cierra(suma(0, r, 20))); return t;
}

bool filtro_sale(const uint8_t *p, size_t n, uint8_t r[FILTRO_RESP], size_t *rn) {
    *rn = 0; if (n < 28 || p[0] >> 4 != 4 || (p[9] != 6 && p[9] != 17) || (p[6] & 0x1f) || p[7]) return true;
    size_t h = (size_t)(p[0] & 15) * 4; int proto = p[9]; if (h < 20 || n < h + (proto == 6 ? 20 : 8)) return true;
    unsigned aqui = r16(p + h), alla = r16(p + h + 2); uint32_t ip, yo; memcpy(&ip, p + 16, 4); memcpy(&yo, p + 12, 4);
    if (proto == 17 && alla == 53) return !(op.anuncios && dns(p, n, h, r, rn));
    int64_t t = ahora(); bool nuevo = false, saludo = proto == 6 && (p[h + 13] & 0x12) == 2;
    pthread_mutex_lock(&mx);
    struct flujo *f = buscar(proto, ip, aqui, alla, true, t, &nuevo);
    if (nuevo || (saludo && t - f->visto > 1000)) {           /* un puerto reusado puede ser de otra app */
        pthread_mutex_unlock(&mx); int uid = dueno ? dueno(proto, yo, (int)aqui, ip, (int)alla) : -1; pthread_mutex_lock(&mx);
        nuevo = false; f = buscar(proto, ip, aqui, alla, true, t, &nuevo); f->corte = false; f->app = (int16_t)app_de(uid < 0 ? -1 : uid);
    }
    struct app *a = &ap[f->app]; bool propio = a->uid == op.uid_propio, pasa = true, avisa = false;
    if (f->corte) { if (t > f->corte_t) f->corte = false; else pasa = false, avisa = true; }
    if (pasa && !propio) {
        if (a->modo == MODO_BLOQUEO) { pasa = false; avisa = true; }
        else if (op.anuncios && op.dns_visible && (alla == 853 || (alla == 443 && ip_dns(ip)))) { pasa = false; avisa = true; }
        else if (op.sin_quic && proto == 17 && alla == 443) { pasa = false; avisa = true; }
        else if (a->modo == MODO_FRENO) pasa = cabe(a, &a->ficha_s, n, t);
    }
    if (proto == 6 && p[h + 13] & 4) pasa = true;             /* la despedida siempre sale: asi el servidor deja de mandar */
    if (pasa) { a->sube += (int64_t)n; contar(f, n, t); } else f->visto = t;
    pthread_mutex_unlock(&mx);
    if (!pasa && avisa) *rn = rechaza(p, n, h, r);
    return pasa;
}

bool filtro_entra(const uint8_t *p, size_t n) {
    if (n < 28 || p[0] >> 4 != 4 || (p[9] != 6 && p[9] != 17) || (p[6] & 0x1f) || p[7]) return true;
    size_t h = (size_t)(p[0] & 15) * 4; if (h < 20 || n < h + 8) return true;
    uint32_t ip; memcpy(&ip, p + 12, 4); int64_t t = ahora(); bool pasa = true;
    pthread_mutex_lock(&mx);
    struct flujo *f = buscar(p[9], ip, r16(p + h + 2), r16(p + h), false, t, NULL);
    if (f) {
        struct app *a = &ap[f->app];
        if (f->corte && t < f->corte_t) pasa = false;       /* sin datos nuevos el aviso de cierre cae justo donde la app lo espera */
        else if (a->modo == MODO_BLOQUEO && p[9] == 17) pasa = false;      /* en TCP el telefono contesta que ya cerro y el servidor para */
        else if (a->modo == MODO_FRENO) pasa = cabe(a, &a->ficha_b, n, t);
        if (pasa) { contar(f, n, t); a->baja += (int64_t)n; } else f->visto = t;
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

void filtro_iniciar(filtro_dueno f) { pthread_mutex_lock(&mx); dueno = f; memset(fl, 0, sizeof fl); n_ap = 0; pthread_mutex_unlock(&mx); }
void filtro_opciones(const struct filtro_opts *o) { pthread_mutex_lock(&mx); op = *o; pthread_mutex_unlock(&mx); }
void filtro_reglas(const int *uid, const int *modo, int n) {
    pthread_mutex_lock(&mx); n_regla = 0; for (int i = 0; i < n && i < 128; i++) { regla[n_regla].uid = uid[i]; regla[n_regla++].modo = modo[i]; }
    for (int i = 0; i < n_ap; i++) { ap[i].modo = ap[i].uid == op.uid_propio || ap[i].uid < 0 ? MODO_NORMAL : modo_de(ap[i].uid); ap[i].t = 0; }
    pthread_mutex_unlock(&mx);
}
int filtro_apps(int64_t *v, int max) {
    static int act[APPS]; static int64_t bps[APPS]; int k = 0; int64_t t = ahora(); pthread_mutex_lock(&mx); memset(act, 0, sizeof act); memset(bps, 0, sizeof bps);
    for (int i = 0; i < CUBETAS; i++) for (int j = 0; j < VIAS; j++) { struct flujo *f = &fl[i][j]; if (f->proto && t - f->visto < 10000) { act[f->app]++; if (t - f->visto < 1500) bps[f->app] += f->bps; } }
    for (int i = 0; i < n_ap && k < max; i++) { if (!(ap[i].sube + ap[i].baja + ap[i].tirados) && !act[i]) continue; int64_t *q = v + FILTRO_CAMPOS * k++; q[0] = ap[i].uid; q[1] = ap[i].sube; q[2] = ap[i].baja; q[3] = act[i]; q[4] = bps[i]; q[5] = ap[i].tirados; }
    pthread_mutex_unlock(&mx); return k;
}
void filtro_cuentas(int64_t v[4]) { pthread_mutex_lock(&lx); v[0] = preguntas; v[1] = negadas; v[2] = lista.n; pthread_mutex_unlock(&lx); pthread_mutex_lock(&mx); v[3] = cortadas; pthread_mutex_unlock(&mx); }
void filtro_bloqueados(char *o, size_t cap) {
    pthread_mutex_lock(&lx); int64_t t = ahora(); size_t k = 0; bool ya[80] = {0}; if (cap) *o = 0;
    for (int i = 0; i < n_ult; i++) {
        int m = -1; for (int j = 0; j < n_ult; j++) if (!ya[j] && (m < 0 || ult[j].t >= ult[m].t)) m = j;
        ya[m] = true; int w = snprintf(o + k, cap - k, "%s|%u|%lld\n", ult[m].s, ult[m].veces, (long long)((t - ult[m].t) / 1000)); if (w < 0 || (size_t)w >= cap - k) { o[k] = 0; break; } k += (size_t)w;
    }
    pthread_mutex_unlock(&lx);
}
