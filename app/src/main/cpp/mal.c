/* SPDX-License-Identifier: GPL-2.0-only */
#include "mal.h"
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
static int64_t us(clockid_t c) { struct timespec t; clock_gettime(c, &t); return t.tv_sec * 1000000LL + t.tv_nsec / 1000; }
/* ---- mal internet ---- */
enum { CUPO = 2048, FILA_MS = 600 };        /* FILA_MS: con poca velocidad, lo que quepa en esta espera; lo demas se pierde, como en un modem de verdad */
struct paq { int64_t toca; uint16_t n; uint8_t d[1502]; };
struct fila { struct paq *v; int i, n; int64_t ocupado, ultimo; };
static struct fila f[2]; static struct mal_conf c; static volatile bool hay; static bool hilo; static int64_t desde, pasan, pierden; static unsigned semilla = 1;
static void (*va[2])(const uint8_t *, size_t); static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static pthread_cond_t cv;
static void *reparte(void *x) {
    (void)x; static uint8_t b[1502]; pthread_mutex_lock(&mx); for (;;) {
        int64_t t = us(CLOCK_MONOTONIC), sig = t + 1000000; int k = -1; for (int i = 0; i < 2; i++) if (f[i].n) { int64_t q = hay ? f[i].v[f[i].i].toca : 0; if (q < sig) { sig = q; k = i; } }
        if (k >= 0 && sig <= t) { struct paq *p = &f[k].v[f[k].i]; size_t n = p->n; memcpy(b, p->d, n); f[k].i = (f[k].i + 1) % CUPO; f[k].n--; pthread_mutex_unlock(&mx); va[k](b, n); pthread_mutex_lock(&mx); continue; }
        struct timespec z = {sig / 1000000, sig % 1000000 * 1000}; pthread_cond_timedwait(&cv, &mx, &z);
    }
    return NULL;
}
void mal_poner(const struct mal_conf *q, void (*sale)(const uint8_t *, size_t), void (*entra)(const uint8_t *, size_t)) {
    pthread_mutex_lock(&mx); if (!q) { hay = false; if (hilo) pthread_cond_signal(&cv); pthread_mutex_unlock(&mx); return; }
    c = *q; va[0] = sale; va[1] = entra; if (!hay) { desde = us(CLOCK_MONOTONIC); pasan = pierden = 0; for (int i = 0; i < 2; i++) f[i].ocupado = f[i].ultimo = 0; }
    for (int i = 0; i < 2; i++) if (!f[i].v) f[i].v = malloc(CUPO * sizeof *f[i].v);
    if (!hilo) { pthread_condattr_t a; pthread_condattr_init(&a); pthread_condattr_setclock(&a, CLOCK_MONOTONIC); pthread_cond_init(&cv, &a); pthread_t h; if (!pthread_create(&h, NULL, reparte, NULL)) { pthread_detach(h); hilo = true; } }
    hay = hilo && f[0].v && f[1].v; pthread_mutex_unlock(&mx);
}
bool mal_hay(void) { return hay; }
void mal_toma(const uint8_t *p, size_t n, bool entra) {
    if (n > 1502) return;
    pthread_mutex_lock(&mx); int k = entra; struct fila *q = &f[k]; if (!hay || !q->v) { pthread_mutex_unlock(&mx); va[k](p, n); return; }
    int64_t t = us(CLOCK_MONOTONIC); int kb = entra ? c.baja : c.sube; bool corte = c.corta_cada > 0 && (t - desde) / 1000000 % (c.corta_cada + c.corta_dura) >= c.corta_cada;
    if (corte || q->n == CUPO || (int)(rand_r(&semilla) % 1000u) < c.pierde || (kb > 0 && q->ocupado - t > FILA_MS * 1000)) { pierden++; pthread_mutex_unlock(&mx); return; }
    int64_t sale = t; if (kb > 0) { if (q->ocupado < t) q->ocupado = t; q->ocupado += (int64_t)n * 8000 / kb; sale = q->ocupado; }
    sale += c.retraso * 500LL + (c.brinco > 0 ? (int64_t)(rand_r(&semilla) % (unsigned)(c.brinco + 1)) * 500 : 0); if (sale < q->ultimo) sale = q->ultimo; q->ultimo = sale;        /* mitad de ida y mitad de vuelta; el orden se respeta */
    struct paq *w = &q->v[(q->i + q->n) % CUPO]; w->toca = sale; w->n = (uint16_t)n; memcpy(w->d, p, n); q->n++; pasan++; if (q->n == 1) pthread_cond_signal(&cv); pthread_mutex_unlock(&mx);
}
void mal_cuentas(int64_t v[3]) { pthread_mutex_lock(&mx); v[0] = pasan; v[1] = pierden; v[2] = f[0].n + f[1].n; pthread_mutex_unlock(&mx); }
/* ---- captura ---- */
static int cf = -1; static volatile int cuid = CAP_NADIE; static int64_t cn, cb, ctope; static bool lleno; static uint8_t *cm; static size_t ck; static pthread_mutex_t cx = PTHREAD_MUTEX_INITIALIZER;
static void vacia(void) { size_t i = 0; while (i < ck) { ssize_t r = write(cf, cm + i, ck - i); if (r <= 0) { lleno = true; break; } i += (size_t)r; } ck = 0; }
void cap_poner(int fd, int uid, int64_t tope) {
    pthread_mutex_lock(&cx); cuid = CAP_NADIE; if (cf >= 0) { vacia(); close(cf); cf = -1; }
    if (fd >= 0) { if (!cm) cm = malloc(65536); if (!cm) close(fd); else { cf = fd; cn = 0; ctope = tope; lleno = false; static const uint32_t cab[6] = {0xa1b2c3d4, 2 | 4 << 16, 0, 0, 65535, 101}; memcpy(cm, cab, 24); ck = 24; cb = 24; cuid = uid < 0 ? -1 : uid; } }        /* 101: paquetes IP sin nada antes */
    pthread_mutex_unlock(&cx);
}
int cap_de(void) { return cuid; }
void cap_guarda(const uint8_t *p, size_t n) {
    int64_t t = us(CLOCK_REALTIME); pthread_mutex_lock(&cx); if (cf >= 0 && !lleno && n <= 2048) { if (cb + 16 + (int64_t)n > ctope) { lleno = true; vacia(); } else { if (ck + 16 + n > 65536) vacia(); uint32_t h[4] = {(uint32_t)(t / 1000000), (uint32_t)(t % 1000000), (uint32_t)n, (uint32_t)n}; memcpy(cm + ck, h, 16); memcpy(cm + ck + 16, p, n); ck += 16 + n; cb += 16 + (int64_t)n; cn++; } } pthread_mutex_unlock(&cx);
}
void cap_cuentas(int64_t v[3]) { pthread_mutex_lock(&cx); v[0] = cn; v[1] = cb; v[2] = lleno; pthread_mutex_unlock(&cx); }
