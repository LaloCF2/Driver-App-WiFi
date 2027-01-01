/* Un TCP chiquito: hacia la app se porta como el servidor y hacia afuera usa un socket normal. Entre la app
 * y esto no hay red de por medio, asi que casi no hay perdidas ni desorden.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "suma.h"
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/tcp.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

enum { CONEXIONES = 1024, UDPS = 256, BAJA = 1 << 18, SUBE = 1 << 16, ESCALA = 4 };
enum { LIBRE = 0, NUEVA, CONECTA, SALUDA, ABIERTA, REGRESADA, REPOSO };
enum { OTRA = 0, RAPIDA, TODO };           /* via: por la otra red, por el adaptador con ventana grande, o sin adaptador */
enum { FIN = 1, SYN = 2, RST = 4, PSH = 8, ACK = 16 };
struct con {
    int est, fd, via, uid; uint32_t yo, el; uint16_t aqui, alla, mio;            /* mio: nuestro puerto. yo y aqui: la app. Direcciones en orden de red */
    bool ajeno; int16_t sgte; uint32_t una, sig, espera, inicio; uint32_t vent; int escala, mss;  /* una: primero sin confirmar; espera: lo que sigue de la app */
    uint8_t *b, *s; uint32_t bi, bn, si, sn;                            /* anillos de bajada (empieza en una) y subida */
    bool app_fin, red_fin, fin_ido, corto, lee, escribe; int dobles, retro, tramo; int64_t t, visto; uint8_t syn[120]; int syn_n;
};
struct udp { bool ajeno; int fd; uint32_t yo, el; uint16_t aqui, alla; int64_t visto; };
static struct udp u[UDPS]; static volatile bool acelera, todo, respaldo;
static void (*entrega)(const uint8_t *, size_t); static volatile uint32_t dns_de, dns_a;      /* aparatos del repetidor */
static struct con k[CONEXIONES]; static int16_t cab[4096]; static volatile uint8_t hay[65536];        /* cajones por direccion y puerto de la app */ static struct suma_ops op; static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static pthread_t hilo;
static int ep = -1, despierta = -1; static volatile bool anda; static int peso_a = 1, peso_t; static volatile int va_a, va_t; static volatile bool llena_a, llena_t; static int64_t nace_a, nace_t; static bool primera, solo_tel; static int fallas, castigo; static int64_t pausa, llego_t, cuenta[6];       /* llego_t: ultima vez que el telefono trajo algo */
/* Las conexiones de las apps escogidas que se quedaron en el adaptador. Solo las toca el hilo que lee la VPN */
enum { ADS = 200, VIVA = 1500 };
static struct { uint32_t el; uint16_t aqui; int64_t visto; } ad[ADS]; static uint8_t adh[65536];

static int64_t ahora(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000; }
static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static uint32_t r32(const uint8_t *p) { return (uint32_t)r16(p) << 16 | r16(p + 2); }
static void w16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }
static void w32(uint8_t *p, uint32_t v) { w16(p, v >> 16); w16(p + 2, v & 0xffff); }
static uint32_t suma16(uint32_t s, const uint8_t *p, size_t n) { for (size_t i = 0; i + 1 < n; i += 2) s += r16(p + i); if (n & 1) s += (uint32_t)p[n - 1] << 8; return s; }
static unsigned cierra(uint32_t s) { while (s >> 16) s = (s & 0xffff) + (s >> 16); return ~s & 0xffff; }

static unsigned cajon(uint32_t yo, unsigned p) { return (p ^ (yo * 2654435761u) >> 20) & 4095; }
static struct con *busca(uint32_t yo, unsigned p) { for (int i = cab[cajon(yo, p)]; i; i = k[i - 1].sgte) if (k[i - 1].yo == yo && k[i - 1].aqui == p) return &k[i - 1]; return NULL; }
static void mete(struct con *c) { unsigned j = cajon(c->yo, c->aqui); c->sgte = cab[j]; cab[j] = (int16_t)(c - k + 1); hay[c->aqui]++; }
static void saca(struct con *c) { for (int16_t *q = &cab[cajon(c->yo, c->aqui)]; *q; q = &k[*q - 1].sgte) if (*q == c - k + 1) { *q = c->sgte; hay[c->aqui]--; return; } }
static void manda(struct con *c, uint32_t seq, int marcas, uint32_t desde, uint32_t n) {        /* con mx. n bytes del anillo de bajada */
    uint8_t p[1600]; size_t h = marcas & SYN ? 48 : 40; if (n > sizeof p - h) return;
    memset(p, 0, h); p[0] = 0x45; w16(p + 2, (unsigned)(h + n)); p[6] = 0x40; p[8] = 64; p[9] = 6; memcpy(p + 12, &c->el, 4); memcpy(p + 16, &c->yo, 4); w16(p + 10, cierra(suma16(0, p, 20)));
    uint8_t *q = p + 20; w16(q, c->alla); w16(q + 2, c->aqui); w32(q + 4, seq); if (marcas & ACK) w32(q + 8, c->espera); q[12] = (uint8_t)((h - 20) / 4 << 4); q[13] = (uint8_t)marcas;
    uint32_t libre = SUBE - c->sn; w16(q + 14, marcas & SYN ? (libre > 65535 ? 65535 : libre) : libre >> ESCALA > 65535 ? 65535 : libre >> ESCALA);
    if (marcas & SYN) { q[20] = 2; q[21] = 4; w16(q + 22, (unsigned)c->mss); if (c->escala >= 0) { q[24] = 1; q[25] = 3; q[26] = 3; q[27] = ESCALA; } }
    for (uint32_t i = 0; i < n;) { uint32_t o = (c->bi + desde + i) % BAJA, m = BAJA - o; if (m > n - i) m = n - i; memcpy(q + (h - 20) + i, c->b + o, m); i += m; }
    w16(q + 16, cierra(suma16(suma16((uint32_t)(6 + h - 20 + n), p + 12, 8), q, h - 20 + n))); (c->ajeno ? entrega : c->via == RAPIDA ? op.directa : op.app)(p, h + n);
}
static void ad_quita(unsigned p) { int i = adh[p]; if (i) { adh[p] = 0; ad[i - 1].aqui = 0; ad[i - 1].visto = 0; } }
static void ad_pon(unsigned p, uint32_t el, int64_t t) { ad_quita(p); int v = 0; for (int i = 0; i < ADS; i++) { if (!ad[i].aqui) { v = i; break; } if (ad[i].visto < ad[v].visto) v = i; } if (ad[v].aqui) adh[ad[v].aqui] = 0; ad[v].el = el; ad[v].aqui = (uint16_t)p; ad[v].visto = t; adh[p] = (uint8_t)(v + 1); }
/* Va por el lado que quede menos cargado: cuantas conexiones estan pasando datos ahi en este momento, entre lo que ese lado da. Las que nada mas estan abiertas no cuentan */
static bool toca_tel(int64_t t) {
    if (solo_tel) return true;
    if (primera) return true;
    int64_t a = 1, b = 1; for (int i = 0; i < ADS; i++) a += ad[i].aqui && t - ad[i].visto < VIVA; for (int i = 0; i < CONEXIONES; i++) b += k[i].est >= NUEVA && k[i].est <= ABIERTA && !k[i].via && !k[i].ajeno && t - k[i].visto < VIVA;
    /* Si un lado va lleno y el otro casi libre, manda el que tiene lugar: muchas conexiones que apenas platican no lo llenan.
     * Una que acaba de nacer ahi todavia no se nota en la velocidad, asi que tras cada una se regresa un momento a contar */
    int ua = (int)((int64_t)va_a * 100 / peso_a), ut = (int)((int64_t)va_t * 100 / peso_t);
    if (llena_a != llena_t && (llena_a ? t - nace_t : t - nace_a) > 400) { if (llena_a && b <= a + 6) return true; if (llena_t && a <= b + 6) return false; }
    if (ua > 50 && ut < ua - 35 && b <= a + 4 && t - nace_t > 700) return true;
    if (ut > 50 && ua < ut - 35 && a <= b + 4 && t - nace_a > 700) return false;
    return b * peso_a <= a * peso_t;
}
static void acusa(struct con *c) { manda(c, c->sig, ACK, 0, 0); }
static void suelta(struct con *c) {
    if (c->fd >= 0) close(c->fd);
    if (c->mio) op.prestado(c->mio, -2);
    free(c->b); free(c->s); saca(c); if (!c->via && c->est >= CONECTA && c->est <= ABIERTA) cuenta[2]--; memset(c, 0, sizeof *c); c->fd = -1; }
/* Ya termino, pero a la app le pueden quedar acuses en camino: se recogen un rato para que no salgan perdidos por el adaptador */
static void reposa(struct con *c, int64_t t) { struct con v = *c; suelta(c); c->est = REPOSO; c->via = v.via; c->fd = -1; c->yo = v.yo; c->el = v.el; c->aqui = v.aqui; c->alla = v.alla; c->espera = v.espera; c->sig = v.sig; c->visto = t; c->ajeno = v.ajeno; mete(c); }
static void corta(struct con *c) { manda(c, c->sig, RST | ACK, 0, 0); reposa(c, ahora()); }
static void vigila(struct con *c) {
    bool lee = c->est == ABIERTA && !c->red_fin && c->bn < BAJA, esc = c->est == CONECTA || c->sn; if (lee == c->lee && esc == c->escribe) return;
    struct epoll_event e = {.events = (lee ? EPOLLIN : 0) | (esc ? EPOLLOUT : 0), .data.u32 = (uint32_t)(c - k)}; epoll_ctl(ep, EPOLL_CTL_MOD, c->fd, &e); c->lee = lee; c->escribe = esc;
}
/* Empuja a la app lo que quepa en su ventana */
static void empuja(struct con *c, int64_t t) {
    uint32_t vuelo = c->sig - c->una - (c->fin_ido ? 1 : 0), tope = c->vent < c->bn ? c->vent : c->bn, junto = (uint32_t)(c->tramo * c->mss);
    if (tope > junto) tope = junto;             /* poco a poco: si se le avienta todo junto, el telefono tira paquetes */
    while (vuelo < tope) { uint32_t n = tope - vuelo; if (n > (uint32_t)c->mss) n = (uint32_t)c->mss; if (!vuelo) c->t = t; manda(c, c->sig, ACK | (vuelo + n == c->bn ? PSH : 0), vuelo, n); c->sig += n; vuelo += n; }
    if (c->red_fin && !c->fin_ido && vuelo == c->bn) { manda(c, c->sig, FIN | ACK, 0, 0); c->sig++; c->fin_ido = true; c->t = t; }
}
static void escribe(struct con *c) {
    while (c->sn) { uint32_t m = SUBE - c->si; if (m > c->sn) m = c->sn; ssize_t n = send(c->fd, c->s + c->si, m, MSG_NOSIGNAL); if (n <= 0) { if (n < 0 && errno != EAGAIN && errno != EINTR) c->sn = 0; break; } c->si = (c->si + (uint32_t)n) % SUBE; c->sn -= (uint32_t)n; if (!c->via) cuenta[1] += n; }
    if (c->app_fin && !c->sn && !c->corto) { shutdown(c->fd, SHUT_WR); c->corto = true; }
}
/* Por aqui no hubo camino: la misma conexion sigue por el adaptador, y la app ni se entera */
static void regresa(struct con *c, int64_t t) {
    if (c->via == TODO || (!c->via && solo_tel)) { corta(c); return; }        /* solo por el telefono: que la app lo intente otra vez por ahi */
    close(c->fd); c->fd = -1; if (!c->via) cuenta[2]--;
    c->est = REGRESADA; c->visto = t; op.adaptador(c->syn, (size_t)c->syn_n); if (c->via) return;
    cuenta[4]++;
    /* Con el internet lleno, abrir tarda. Mientras por ahi siga llegando algo no se castiga; y si de plano no contesta, descansa poquito y cada vez mas */
    if (t - llego_t > 4000 && ++fallas >= 3) { pausa = t + (3000 << castigo); if (castigo < 3) castigo++; fallas = 0; }
}
static void abre(struct con *c, int64_t t) {
    c->fd = socket(AF_INET, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0); if (!c->via) cuenta[2]++;
    c->est = CONECTA; c->t = t;
    pthread_mutex_unlock(&mx); int fd = c->fd, via = c->via, mal = fd < 0 || (via != RAPIDA && op.prepara(fd));
    if (!mal && via == RAPIDA) {        /* la ventana se escoge antes de conectar; el sistema la recorta a lo que permita */
        int v = 4 << 20; setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &v, sizeof v); setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &v, sizeof v);
        struct sockaddr_in m = {.sin_family = AF_INET}; socklen_t l = sizeof m; mal = bind(fd, (void *)&m, sizeof m) || getsockname(fd, (void *)&m, &l); if (!mal) op.prestado(c->mio = ntohs(m.sin_port), c->uid);
    }
    pthread_mutex_lock(&mx); if (c->est != CONECTA || c->fd != fd) return;
    int uno = 1; setsockopt(c->fd, IPPROTO_TCP, TCP_NODELAY, &uno, sizeof uno);
    struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(c->alla), .sin_addr.s_addr = c->el}; struct epoll_event e = {.events = EPOLLOUT, .data.u32 = (uint32_t)(c - k)}; c->escribe = true;
    if (mal || (connect(c->fd, (void *)&a, sizeof a) && errno != EINPROGRESS) || epoll_ctl(ep, EPOLL_CTL_ADD, c->fd, &e)) regresa(c, t);
}
static void evento(struct con *c, uint32_t ev, int64_t t) {
    if (c->est == CONECTA) {
        int e = 0; socklen_t l = sizeof e; getsockopt(c->fd, SOL_SOCKET, SO_ERROR, &e, &l); if (e || ev & (EPOLLERR | EPOLLHUP)) { regresa(c, t); return; }
        if (!c->via) { fallas = castigo = 0; llego_t = t; }
        c->b = malloc(BAJA); c->s = malloc(SUBE); if (!c->b || !c->s) { regresa(c, t); return; }
        if (!c->via) cuenta[3]++;
        c->est = SALUDA; c->t = t; manda(c, c->inicio, SYN | ACK, 0, 0); vigila(c); return;
    }
    if (c->est != ABIERTA) return;
    if (ev & EPOLLOUT) { bool lleno = SUBE - c->sn < 8192; escribe(c); if (lleno && SUBE - c->sn >= 8192) acusa(c); }
    if (ev & (EPOLLIN | EPOLLHUP | EPOLLERR)) while (c->bn < BAJA && !c->red_fin) {
        uint32_t o = (c->bi + c->bn) % BAJA, m = BAJA - o; if (m > BAJA - c->bn) m = BAJA - c->bn;
        ssize_t n = recv(c->fd, c->b + o, m, 0); if (n > 0) { c->bn += (uint32_t)n; if (!c->via) { cuenta[0] += n; llego_t = t; } c->visto = t; if ((uint32_t)n < m) break; continue; }
        if (!n) c->red_fin = true; else if (errno != EAGAIN && errno != EINTR) { corta(c); return; }
        break;
    }
    empuja(c, t); vigila(c);
}
static void suelta_u(struct udp *x) { if (x->fd > 0) close(x->fd); memset(x, 0, sizeof *x); }
static void llega_u(struct udp *x, int64_t t) {
    uint8_t p[1500]; ssize_t n; while ((n = recv(x->fd, p + 28, sizeof p - 28, 0)) >= 0) {
        x->visto = t; memset(p, 0, 28); p[0] = 0x45; w16(p + 2, (unsigned)n + 28); p[6] = 0x40; p[8] = 64; p[9] = 17; memcpy(p + 12, &x->el, 4); memcpy(p + 16, &x->yo, 4); w16(p + 10, cierra(suma16(0, p, 20)));
        w16(p + 20, x->alla); w16(p + 22, x->aqui); w16(p + 24, (unsigned)n + 8); unsigned s = cierra(suma16(suma16((uint32_t)(17 + 8 + n), p + 12, 8), p + 20, (size_t)n + 8)); w16(p + 26, s ? s : 0xffff); (x->ajeno ? entrega : op.app)(p, (size_t)n + 28);
    }
}
static void reloj(int64_t t) {
    for (int i = 0; i < UDPS; i++) if (u[i].fd > 0 && t - u[i].visto > 60000) suelta_u(&u[i]);
    for (int i = 0; i < CONEXIONES; i++) {
        struct con *c = &k[i]; if (c->est == LIBRE || c->est == NUEVA) continue;
        if (c->est == REPOSO) { if (t - c->visto > 3000) suelta(c); continue; }
        if (c->est == REGRESADA) { if (t - c->visto > 30000) suelta(c); continue; }
        if (c->est == CONECTA) { if (t - c->t > 3500) regresa(c, t); continue; }
        if (c->est == SALUDA) { if (t - c->t > 1000) { if (++c->retro > 5) suelta(c); else { c->t = t; manda(c, c->inicio, SYN | ACK, 0, 0); } } continue; }
        if (c->sig != c->una && t - c->t > (200 << (c->retro > 5 ? 5 : c->retro))) { if (++c->retro > 9) { corta(c); continue; } c->sig = c->una; c->fin_ido = false; c->t = t; c->tramo = 8; if (!c->vent) c->vent = 1; empuja(c, t); }       /* se repite desde lo ultimo confirmado */
        if (t - c->visto > (c->app_fin || c->red_fin ? 60000 : 3600000)) corta(c);
    }
}
static void *vuelta(void *x) {
    (void)x; struct epoll_event e[64]; int64_t ult = 0;
    while (anda) {
        int n = epoll_wait(ep, e, 64, 100); int64_t t = ahora(); pthread_mutex_lock(&mx);
        for (int i = 0; i < n; i++) { if (e[i].data.u32 == CONEXIONES) { uint64_t v; ssize_t r = read(despierta, &v, 8); (void)r; } else if (e[i].data.u32 > CONEXIONES) { struct udp *x = &u[e[i].data.u32 - CONEXIONES - 1]; if (x->fd > 0) llega_u(x, t); } else if (k[e[i].data.u32].fd >= 0) evento(&k[e[i].data.u32], e[i].events, t); }
        for (int i = 0; i < CONEXIONES; i++) if (k[i].est == NUEVA) abre(&k[i], t);
        if (t - ult > 100) { ult = t; reloj(t); }
        pthread_mutex_unlock(&mx);
    }
    return NULL;
}

static bool local(const uint8_t *a) { return a[0] == 10 || a[0] == 127 || a[0] >= 224 || (a[0] == 192 && a[1] == 168) || (a[0] == 172 && (a[1] & 0xf0) == 16) || (a[0] == 169 && a[1] == 254); }
static bool sale_udp(const uint8_t *p, size_t n, bool ajeno) {
    if (!anda || n < 28 || p[0] >> 4 != 4 || p[9] != 17 || (p[6] & 0x3f) || p[7]) return false;
    size_t h = (size_t)(p[0] & 15) * 4; if (n < h + 8 || p[16] >= 224) return false;
    uint16_t aqui = (uint16_t)r16(p + h), alla = (uint16_t)r16(p + h + 2); uint32_t el, yo; memcpy(&yo, p + 12, 4); memcpy(&el, p + 16, 4); bool nombres = alla == 53 && dns_a && (ajeno ? el == dns_de : respaldo); int64_t t = ahora(); if (!nombres && respaldo && !ajeno && (local(p + 16) || el == inet_addr(SUMA_EXENTA))) return false;
    pthread_mutex_lock(&mx); struct udp *x = NULL, *v = &u[0];
    for (int i = 0; i < UDPS && !x; i++) { if (u[i].fd > 0 && u[i].aqui == aqui && u[i].alla == alla && u[i].el == el && u[i].yo == yo) x = &u[i]; else if (u[i].visto < v->visto) v = &u[i]; }
    if (!x) {
        pthread_mutex_unlock(&mx); int fd = socket(AF_INET, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(alla), .sin_addr.s_addr = nombres ? dns_a : el};
        if (fd < 0 || op.prepara(fd) || connect(fd, (void *)&a, sizeof a)) { if (fd >= 0) close(fd); return true; }
        pthread_mutex_lock(&mx); suelta_u(v); x = v; *x = (struct udp){ajeno, fd, yo, el, aqui, alla, t}; struct epoll_event e = {.events = EPOLLIN, .data.u32 = (uint32_t)(CONEXIONES + 1 + (x - u))}; epoll_ctl(ep, EPOLL_CTL_ADD, fd, &e);
    }
    x->visto = t; ssize_t r = send(x->fd, p + h + 8, n - h - 8, MSG_NOSIGNAL); (void)r; pthread_mutex_unlock(&mx); return true;
}
bool suma_udp(const uint8_t *p, size_t n) { return (todo || respaldo) && sale_udp(p, n, false); }
static bool sale_tcp(const uint8_t *p, size_t n, bool escogida, int uid, bool *tomada, bool ajeno) {
    if (!anda || n < 40 || p[0] >> 4 != 4 || p[9] != 6 || (p[6] & 0x3f) || p[7]) return false;
    size_t h = (size_t)(p[0] & 15) * 4; if (n < h + 20) return false;
    const uint8_t *q = p + h; size_t th = (size_t)(q[12] >> 4) * 4; unsigned aqui = r16(q), alla = r16(q + 2); int m = q[13]; uint32_t el, yo; memcpy(&el, p + 16, 4); memcpy(&yo, p + 12, 4); if (th < 20 || h + th > n) return false;
    bool puede = !local(p + 16) && n <= sizeof k[0].syn, ampara = ajeno || todo || (respaldo && !local(p + 16) && el != inet_addr(SUMA_EXENTA)), rapida = acelera && uid != SUMA_NADIE && puede; if (tomada) *tomada = false;
    if (!hay[aqui] && !((m & (SYN | ACK)) == SYN && ((escogida && peso_t) || rapida || ampara))) { if (adh[aqui] && !ajeno) { if (m & (FIN | RST)) ad_quita(aqui); else ad[adh[aqui] - 1].visto = ahora(); } return false; }
    pthread_mutex_lock(&mx); int64_t t = ahora(); struct con *c = busca(yo, aqui), *mia = c; if (c && (c->el != el || c->alla != alla)) c = NULL;
    bool aqui_es = false;
    if ((m & (SYN | ACK)) == SYN) {
        if (c && c->est == REGRESADA) goto fin;
        if (c && c->inicio && r32(q + 4) + 1 == c->espera && c->est < ABIERTA) { aqui_es = true; goto fin; }     /* repite el saludo: ya se esta en eso */
        if (c) { suelta(c); c = mia = NULL; }
        if (mia || n > sizeof k[0].syn) goto fin;
        int via = -1; if (ampara) via = TODO; else {
            /* un saludo repetido se queda donde ya iba */
            if (escogida && peso_t && puede) { if ((solo_tel || t >= pausa) && !(adh[aqui] && ad[adh[aqui] - 1].el == el && t - ad[adh[aqui] - 1].visto < 8000) && toca_tel(t)) { via = OTRA; primera = false; nace_t = t; ad_quita(aqui); } else { ad_pon(aqui, el, t); nace_a = t; } }
            if (via < 0 && rapida) via = RAPIDA;
        }
        if (via < 0) goto fin;
        for (int i = 0; i < CONEXIONES && !c; i++) if (k[i].est == LIBRE) c = &k[i];
        if (!c) { for (int i = 0; i < CONEXIONES; i++) if (k[i].est == REPOSO && (!c || k[i].visto < c->visto)) c = &k[i]; if (!c) goto fin; suelta(c); }
        memset(c, 0, sizeof *c); c->fd = -1; c->est = NUEVA; c->via = via; c->ajeno = ajeno; c->uid = uid; if (tomada) *tomada = via == RAPIDA;
        c->yo = yo; c->el = el; c->aqui = (uint16_t)aqui; c->alla = (uint16_t)alla; c->espera = r32(q + 4) + 1; c->vent = r16(q + 14); c->escala = -1; c->mss = 536; c->tramo = 24; c->visto = c->t = t;
        c->inicio = (uint32_t)rand() * 2654435761u ^ (uint32_t)t << 12; if (!c->inicio) c->inicio = 1; c->una = c->sig = c->inicio + 1; memcpy(c->syn, p, n); c->syn_n = (int)n;
        for (size_t i = 20; i < th;) { if (!q[i]) break; if (q[i] == 1) { i++; continue; } if (i + 1 >= th || q[i + 1] < 2) break; if (q[i] == 2 && i + 4 <= th) c->mss = (int)r16(q + i + 2); if (q[i] == 3 && i + 3 <= th) c->escala = q[i + 2] > 14 ? 14 : q[i + 2]; i += q[i + 1]; }
        if (c->mss > 1460) c->mss = 1460;
        if (c->mss < 400) c->mss = 400;
        mete(c); uint64_t uno = 1; ssize_t r = write(despierta, &uno, 8); (void)r; aqui_es = true; goto fin;
    }
    if (!c || c->est == REGRESADA) goto fin;
    aqui_es = true; if (c->est == REPOSO) { if ((m & (FIN | RST)) == FIN) { c->espera = r32(q + 4) + (uint32_t)(n - h - th) + 1; acusa(c); } goto fin; }
    c->visto = t; if (m & RST) { suelta(c); goto fin; }
    if (!(m & ACK) || c->est < SALUDA) goto fin;
    uint32_t a = r32(q + 8), seq = r32(q + 4), v = (uint32_t)r16(q + 14) << (c->escala > 0 ? c->escala : 0); size_t datos = n - h - th; const uint8_t *d = q + th;
    if (c->est == SALUDA) { if (a != c->inicio + 1) goto fin; c->est = ABIERTA; c->retro = 0; }
    /* lo que confirma */
    uint32_t avanza = a - c->una, vuelo = c->sig - c->una, tope = c->bn + (c->red_fin ? 1 : 0);
    if (avanza && avanza <= tope && (avanza <= vuelo || c->retro)) {
        if (avanza > vuelo) c->sig = a;
        uint32_t b = avanza > c->bn ? c->bn : avanza; c->bi = (c->bi + b) % BAJA; c->bn -= b; if (avanza > b) c->fin_ido = true; c->una = a; c->t = t; c->retro = c->dobles = 0; if (c->tramo < 170) c->tramo += c->tramo < 48 ? 2 : 1;
        if (c->fin_ido && a == c->sig && !c->bn && avanza > b) { c->fin_ido = true; if (c->app_fin && !c->sn) { reposa(c, t); goto fin; } c->red_fin = true; c->vent = v; goto subida; }
    } else if (!avanza && !datos && vuelo && v == c->vent && ++c->dobles == 3) { c->tramo = c->tramo / 2 < 8 ? 8 : c->tramo / 2; c->sig = c->una; c->fin_ido = false; c->t = t; }
    c->vent = v;
subida:
    if (datos || m & FIN) {
        uint32_t ya = c->espera - seq; bool bien = ya <= datos + (m & FIN ? 1 : 0) && !c->app_fin;
        if (bien && ya < datos) {
            d += ya; size_t nuevos = datos - ya; if (!c->sn && nuevos) { ssize_t w = send(c->fd, d, nuevos, MSG_NOSIGNAL); if (w > 0) { d += w; nuevos -= (size_t)w; c->espera += (uint32_t)w; if (!c->via) cuenta[1] += w; } }
            if (nuevos > SUBE - c->sn) { nuevos = SUBE - c->sn; bien = false; }
            c->espera += (uint32_t)nuevos; while (nuevos) { uint32_t o = (c->si + c->sn) % SUBE, w = SUBE - o; if (w > nuevos) w = (uint32_t)nuevos; memcpy(c->s + o, d, w); d += w; nuevos -= w; c->sn += w; }
        }
        if (bien && m & FIN && c->espera == seq + (uint32_t)datos) { c->espera++; c->app_fin = true; escribe(c); }
        acusa(c); if (c->app_fin && c->red_fin && !c->bn && c->fin_ido && c->una == c->sig && !c->sn) { reposa(c, t); goto fin; }
    }
    empuja(c, t); vigila(c);
fin:
    pthread_mutex_unlock(&mx); return aqui_es;
}
bool suma_sale(const uint8_t *p, size_t n, bool escogida, int uid, bool *tomada) { return sale_tcp(p, n, escogida, uid, tomada, false); }
bool suma_ajeno(const uint8_t *p, size_t n) { return entrega && (sale_tcp(p, n, false, SUMA_NADIE, NULL, true) || sale_udp(p, n, true)); }
void suma_reparte(void (*f)(const uint8_t *, size_t), uint32_t de) { pthread_mutex_lock(&mx); if (f) entrega = f; dns_de = de; pthread_mutex_unlock(&mx); }
void suma_dns(uint32_t a) { dns_a = a; }
void suma_respaldo(bool si) { respaldo = si; }
/* Al aparecer el segundo internet le toca la primera conexion: con pocas, si no, nunca le llegaria una */
void suma_solo(bool si) { if (si != solo_tel) { pausa = 0; fallas = castigo = 0; } solo_tel = si; }
void suma_carga(int a, int t) { va_a = a < 0 ? 0 : a; va_t = t < 0 ? 0 : t; }
void suma_apretado(bool a, bool t) { llena_a = a; llena_t = t; }
bool suma_tiene(int puerto) { return puerto > 0 && puerto < 65536 && hay[puerto]; }
int suma_suelta(void) { int n = 0; pthread_mutex_lock(&mx); for (int i = 0; i < CONEXIONES; i++) if (k[i].est >= SALUDA && k[i].est <= ABIERTA && !k[i].via && !k[i].ajeno) { corta(&k[i]); n++; } pthread_mutex_unlock(&mx); return n; }
void suma_pesos(int a, int t) { pthread_mutex_lock(&mx); if (!peso_t && t > 0) primera = true; peso_a = a < 1 ? 1 : a; peso_t = t < 0 ? 0 : t; pthread_mutex_unlock(&mx); }
int suma_ventana(void) { int f = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0), v = 0; socklen_t l = sizeof v; if (f < 0) return 0; getsockopt(f, SOL_SOCKET, SO_RCVBUF, &v, &l); close(f); return v; }
void suma_acelera(bool si) { acelera = si; }
void suma_todo(bool si) { todo = si; }
void suma_cuentas(int64_t v[6]) { int64_t t = ahora(), n = 0; for (int i = 0; i < ADS; i++) n += ad[i].aqui && t - ad[i].visto < VIVA; pthread_mutex_lock(&mx); cuenta[5] = n; memcpy(v, cuenta, sizeof cuenta); pthread_mutex_unlock(&mx); }
int suma_iniciar(const struct suma_ops *o) {
    if (anda) return 0;
    op = *o; for (int i = 0; i < CONEXIONES; i++) { memset(&k[i], 0, sizeof k[i]); k[i].fd = -1; } memset(cab, 0, sizeof cab); memset((void *)hay, 0, sizeof hay); memset(cuenta, 0, sizeof cuenta); memset(ad, 0, sizeof ad); memset(adh, 0, sizeof adh); primera = true; fallas = castigo = 0; pausa = llego_t = 0; va_a = va_t = 0; nace_a = nace_t = 0;
    ep = epoll_create1(EPOLL_CLOEXEC); despierta = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK); struct epoll_event e = {.events = EPOLLIN, .data.u32 = CONEXIONES};
    if (ep < 0 || despierta < 0 || epoll_ctl(ep, EPOLL_CTL_ADD, despierta, &e)) return -1;
    anda = true; if (pthread_create(&hilo, NULL, vuelta, NULL)) { anda = false; return -1; }
    return 0;
}
void suma_parar(void) {
    if (!anda) return;
    anda = false; uint64_t uno = 1; ssize_t r = write(despierta, &uno, 8); (void)r; pthread_join(hilo, NULL);
    pthread_mutex_lock(&mx); for (int i = 0; i < CONEXIONES; i++) if (k[i].est) { if (k[i].est >= SALUDA && k[i].est <= ABIERTA) manda(&k[i], k[i].sig, RST | ACK, 0, 0); suelta(&k[i]); }
    for (int i = 0; i < UDPS; i++) suelta_u(&u[i]);
    pthread_mutex_unlock(&mx);
    close(ep); close(despierta); ep = despierta = -1;
}
