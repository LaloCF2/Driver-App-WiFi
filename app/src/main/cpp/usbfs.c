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
#include <time.h>
#include <unistd.h>

enum { RX_DATA = 24, RX_MSG = 8, TX_N = 48, BUF = 2048 };
struct slot { struct usbdevfs_urb urb; int tx; bool busy; uint8_t buf[BUF]; };
static struct slot rx[RX_DATA + RX_MSG], txs[TX_N];
static int fd = -1; static struct usb_eps ep; static pthread_t th; static volatile bool quit, dead; static bool up;
static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER; static pthread_cond_t cv; static bool cv_ready;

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
static void finish(struct usbdevfs_urb *u) {
    struct slot *s = u->usercontext; static int errs;
    if (s->tx) { pthread_mutex_lock(&mx); s->busy = false; pthread_cond_signal(&cv); pthread_mutex_unlock(&mx); if (u->status && !quit && u->status != -ENOENT) aic_log(LOGERROR, "envio USB con estado %d", u->status); return; }
    s->busy = false;
    if (quit) return;
    if (u->status == 0) { errs = 0; if (u->actual_length > 0) drv_usb_rx(s->buf, (size_t)u->actual_length); }
    else if (u->status == -ENODEV || u->status == -ESHUTDOWN) { gone(u->status); return; }
    else {
        aic_log(LOGERROR, "lectura USB con estado %d", u->status);
        if (u->status == -EPIPE) { unsigned e = u->endpoint; ioctl(fd, USBDEVFS_CLEAR_HALT, &e); }
        if (++errs > 40) { gone(u->status); return; }
        usleep(5000);
    }
    int endpoint = s < rx + RX_DATA ? ep.in_data : ep.in_msg, r = submit(s, endpoint, BUF);
    if (r) gone(r); else s->busy = true;
}
static void *loop(void *x) {
    (void)x; int64_t last = 0;
    while (!quit && !dead) {
        struct pollfd p = {fd, POLLOUT, 0}; int r = poll(&p, 1, 20);
        for (;;) {
            struct usbdevfs_urb *u = NULL;
            if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &u)) { if (errno == ENODEV) gone(-ENODEV); break; }
            if (u) finish(u);
        }
        if (r > 0 && (p.revents & (POLLHUP | POLLERR | POLLNVAL))) gone(-ENODEV);
        struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); int64_t n = t.tv_sec * 1000LL + t.tv_nsec / 1000000;
        if (n - last >= 15) { last = n; drv_usb_tick(); }
    }
    return NULL;
}
int usbfs_start(int f, const struct usb_eps *e) {
    if (up) return -1;
    if (!cv_ready) { pthread_condattr_t a; pthread_condattr_init(&a); pthread_condattr_setclock(&a, CLOCK_MONOTONIC); pthread_cond_init(&cv, &a); cv_ready = true; }
    fd = f; ep = *e; quit = dead = false;
    for (int i = 0; i < TX_N; i++) { txs[i].tx = 1; txs[i].busy = false; }
    for (int i = 0; i < RX_DATA + RX_MSG; i++) {
        rx[i].tx = 0; rx[i].busy = false; int endpoint = i < RX_DATA ? ep.in_data : ep.in_msg; if (!endpoint) continue;
        int r = submit(&rx[i], endpoint, BUF); if (r) { aic_log(LOGERROR, "no se pudo leer del USB (%d)", r); return r; }
        rx[i].busy = true;
    }
    if (pthread_create(&th, NULL, loop, NULL)) return -1;
    up = true; return 0;
}
int usbfs_tx(void *ctx, int msg, const uint8_t *b, size_t n) {
    (void)ctx; struct slot *s = NULL; if (n > BUF || !up) return -1;
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); t.tv_sec += 2;
    pthread_mutex_lock(&mx);
    while (!dead && !quit) {
        for (int i = 0; i < TX_N && !s; i++) if (!txs[i].busy) s = &txs[i];
        if (s) { s->busy = true; break; }
        if (pthread_cond_timedwait(&cv, &mx, &t)) break;
    }
    pthread_mutex_unlock(&mx);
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
