/*
 * Transferencias USB asincronas sobre el descriptor que entrega Android
 * (UsbDeviceConnection.getFileDescriptor). No hace falta root: el permiso lo da
 * la persona en el aviso del sistema.
 *
 * SPDX-License-Identifier: GPL-2.0-only
 */
#include "usbfs.h"
#include "drv.h"
#include "log.h"
#include <errno.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <pthread.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <time.h>
#include <unistd.h>

/* Las lecturas son grandes para que quepa entero un paquete agrupado. TX_CTL se aparta para ordenes:
 * asi siguen saliendo aunque los datos se atoren. */
enum { RX_DATA = 40, RX_MSG = 8, TX_N = 104, TX_CTL = 8, BUF = 2048, RX_BUF = 8192 };
struct slot { struct usbdevfs_urb urb; int tx; bool busy; uint8_t *buf; };
static struct slot rx[RX_DATA + RX_MSG], txs[TX_N];
static uint8_t rx_mem[RX_DATA + RX_MSG][RX_BUF], tx_mem[TX_N][BUF];
static int fd = -1; static struct usb_eps ep; static pthread_t th; static volatile bool quit, dead; static bool up;
static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static pthread_cond_t cv; static bool cv_ready;

/* msg 2, y lo que se manda desde el mismo hilo que recibe (el repetidor pasa paquetes de un lado al otro) no puede esperar lugar:
 * ese hilo es el que avisa que ya salieron los anteriores y se trabaria solo. Se forma aqui y sale conforme se desocupa. */
enum { FILA = 256 };
static struct { uint8_t b[BUF]; size_t n; } fila[FILA]; static int f_ini, f_n, esperan; static bool turno;
static volatile int depth = TX_N - TX_CTL;
void usbfs_depth(int n) { depth = n < 4 ? 4 : n > TX_N - TX_CTL ? TX_N - TX_CTL : n; }
static int submit(struct slot *s, int endpoint, size_t len) {
    memset(&s->urb, 0, sizeof s->urb);
    s->urb.type = USBDEVFS_URB_TYPE_BULK; s->urb.endpoint = (unsigned char)endpoint; s->urb.buffer = s->buf;
    s->urb.buffer_length = (int)len; s->urb.usercontext = s;
    if (s->tx) s->urb.flags = USBDEVFS_URB_ZERO_PACKET;         /* igual que el driver: cierra los multiplos de 512 */
    if (ioctl(fd, USBDEVFS_SUBMITURB, &s->urb)) return -errno;
    return 0;
}
static void gone(int why) {
    if (dead) return;
    dead = true; if (!quit) aic_log(LOGERROR, "se perdio el USB (%d)", why);
    pthread_mutex_lock(&mx); pthread_cond_broadcast(&cv); pthread_mutex_unlock(&mx);
    if (!quit) drv_usb_gone();
}
static void listen_on(struct slot *s) {
    int r = submit(s, s < rx + RX_DATA ? ep.in_data : ep.in_msg, RX_BUF);
    if (!r) s->busy = true; else if (r == -ENODEV || r == -ESHUTDOWN) gone(r);      /* con otros errores (falta memoria) se reintenta en el ciclo */
}
/* En el hilo del USB. Un lugar para la fila y otro para quien este esperando, por turnos */
static void sale_fila(void) {
    for (;;) {
        struct slot *s = NULL; pthread_mutex_lock(&mx);
        if (f_n && !dead && !quit) for (int i = TX_CTL; i < TX_CTL + depth && !s; i++) if (!txs[i].busy) s = &txs[i];
        if (s && esperan && (turno = !turno)) s = NULL;
        size_t n = 0; if (s) { s->busy = true; n = fila[f_ini].n; memcpy(s->buf, fila[f_ini].b, n); f_ini = (f_ini + 1) % FILA; f_n--; }
        pthread_mutex_unlock(&mx); if (!s) return;
        int r = submit(s, ep.out_data, n); if (r) { pthread_mutex_lock(&mx); s->busy = false; pthread_mutex_unlock(&mx); if (r == -ENODEV) gone(r); return; }
    }
}
static void finish(struct usbdevfs_urb *u) {
    struct slot *s = u->usercontext; static int errs;
    if (s->tx) { pthread_mutex_lock(&mx); s->busy = false; pthread_cond_broadcast(&cv); pthread_mutex_unlock(&mx); if (f_n) sale_fila(); if (u->status && !quit && u->status != -ENOENT) aic_log(LOGERROR, "envio USB con estado %d", u->status); return; }
    s->busy = false; int pipe = s >= rx + RX_DATA;
    if (quit) return;
    if (u->status == 0) { errs = 0; if (u->actual_length > 0) drv_usb_rx(pipe, s->buf, (size_t)u->actual_length); }
    else if (u->status == -ENODEV || u->status == -ESHUTDOWN) { gone(u->status); return; }
    else {
        if (errs < 5) aic_log(LOGERROR, "lectura USB con estado %d", u->status);
        drv_usb_rx(pipe, NULL, 0);
        if (u->status == -EPIPE) { unsigned e = u->endpoint; ioctl(fd, USBDEVFS_CLEAR_HALT, &e); }
        if (++errs > 40) { gone(u->status); return; }
        usleep(5000);
    }
    listen_on(s);
}
static void *loop(void *x) {
    (void)x; int64_t last = 0; setpriority(PRIO_PROCESS, 0, -12);
    while (!quit && !dead) {
        struct pollfd p = {fd, POLLOUT, 0}; int r = poll(&p, 1, 20);
        for (;;) {
            struct usbdevfs_urb *u = NULL;
            if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &u)) { if (errno == ENODEV) gone(-ENODEV); break; }
            if (u) finish(u);
        }
        if (f_n) sale_fila();
        if (r > 0 && (p.revents & (POLLHUP | POLLERR | POLLNVAL))) gone(-ENODEV);
        struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); int64_t n = t.tv_sec * 1000LL + t.tv_nsec / 1000000;
        if (n - last >= 15) { last = n; drv_usb_tick(); for (int i = 0; i < RX_DATA + RX_MSG && !quit && !dead; i++) if (!rx[i].busy && (i < RX_DATA || ep.in_msg)) listen_on(&rx[i]); }
    }
    return NULL;
}
int usbfs_start(int f, const struct usb_eps *e) {
    if (up) return -1;
    if (!cv_ready) { pthread_condattr_t a; pthread_condattr_init(&a); pthread_condattr_setclock(&a, CLOCK_MONOTONIC); pthread_cond_init(&cv, &a); cv_ready = true; }
    fd = f; ep = *e; quit = dead = false; f_n = f_ini = esperan = 0;
    for (int i = 0; i < TX_N; i++) { txs[i].tx = 1; txs[i].busy = false; txs[i].buf = tx_mem[i]; }
    for (int i = 0; i < RX_DATA + RX_MSG; i++) {
        rx[i].tx = 0; rx[i].busy = false; rx[i].buf = rx_mem[i]; int endpoint = i < RX_DATA ? ep.in_data : ep.in_msg; if (!endpoint) continue;
        int r = submit(&rx[i], endpoint, RX_BUF); if (r == -ENOMEM && i) continue; if (r) { aic_log(LOGERROR, "no se pudo leer del USB (%d)", r); return r; }
        rx[i].busy = true;
    }
    if (pthread_create(&th, NULL, loop, NULL)) return -1;
    up = true; return 0;
}
int usbfs_tx(void *ctx, int msg, const uint8_t *b, size_t n) {
    (void)ctx; struct slot *s = NULL; if (n > BUF || !up) return -1;
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); t.tv_sec += 2;
    pthread_mutex_lock(&mx);
    if (msg == 2 || (!msg && pthread_equal(pthread_self(), th))) {
        int lleva = f_n; if (!dead && !quit && lleva < FILA) { int i = (f_ini + f_n) % FILA; memcpy(fila[i].b, b, n); fila[i].n = n; f_n++; } pthread_mutex_unlock(&mx);
        if (lleva < FILA) sale_fila();
        return lleva < FILA ? 0 : -1;       /* llena: se tira, como en cualquier router */
    }
    esperan++;
    while (!dead && !quit) {
        for (int i = msg ? 0 : TX_CTL; i < (msg ? TX_N : TX_CTL + depth) && !s; i++) if (!txs[i].busy) s = &txs[i];
        if (s) { s->busy = true; break; }
        if (pthread_cond_timedwait(&cv, &mx, &t)) break;
    }
    esperan--; pthread_mutex_unlock(&mx);
    if (!s) return -1;
    memcpy(s->buf, b, n);
    int r = submit(s, msg && ep.out_msg ? ep.out_msg : ep.out_data, n);
    if (r) { pthread_mutex_lock(&mx); s->busy = false; pthread_mutex_unlock(&mx); if (r == -ENODEV) gone(r); else aic_log(LOGERROR, "no se pudo enviar por USB (%d)", r); return -1; }
    return 0;
}
void usbfs_stop(void) {
    if (fd < 0) return;
    /* Deja salir lo que falte (la orden de reinicio) antes de cancelar */
    for (int i = 0; i < 20 && up && !dead; i++) { bool any = false; pthread_mutex_lock(&mx); for (int k = 0; k < TX_N; k++) any |= txs[k].busy; pthread_mutex_unlock(&mx); if (!any) break; usleep(10000); }
    quit = true; if (up) { pthread_mutex_lock(&mx); pthread_cond_broadcast(&cv); pthread_mutex_unlock(&mx); pthread_join(th, NULL); }
    for (int i = 0; i < RX_DATA + RX_MSG; i++) if (rx[i].busy) ioctl(fd, USBDEVFS_DISCARDURB, &rx[i].urb);
    for (int i = 0; i < TX_N; i++) if (txs[i].busy) ioctl(fd, USBDEVFS_DISCARDURB, &txs[i].urb);
    for (int i = 0; i < 50; i++) { struct usbdevfs_urb *u = NULL; if (!ioctl(fd, USBDEVFS_REAPURBNDELAY, &u)) { i = 0; continue; } if (errno == ENODEV) break; usleep(1000); }
    up = false; fd = -1;
}
int usbfs_reset(int f) { return ioctl(f, USBDEVFS_RESET, 0) ? -errno : 0; }
int usbfs_clear_halt(int f, unsigned e) { return ioctl(f, USBDEVFS_CLEAR_HALT, &e) ? -errno : 0; }
