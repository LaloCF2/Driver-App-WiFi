/* El envio por USB: el hilo que recibe tambien reenvia y nunca se debe quedar esperandose a si mismo.
 * El "USB" de aqui solo desocupa cuando ese hilo lo recoge.
 * SPDX-License-Identifier: GPL-2.0-only */
#include <stdio.h>
#include <stdarg.h>
#include <sys/ioctl.h>
#include <linux/usbdevice_fs.h>
#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <string.h>
static pthread_mutex_t m = PTHREAD_MUTEX_INITIALIZER; static struct usbdevfs_urb *q[4096]; static int qi, qn; static struct usbdevfs_urb *rxu[100]; static int nrx; static int enviados; static uint32_t ult; static int desorden;
static int fioctl(int f, unsigned long r, ...) { va_list a; va_start(a, r); void *p = va_arg(a, void *); va_end(a); pthread_mutex_lock(&m); int e = 0;
  if (r == USBDEVFS_SUBMITURB) { struct usbdevfs_urb *u = p; if (u->endpoint & 0x80) rxu[nrx++] = u; else { uint32_t s; memcpy(&s, u->buffer, 4); if (((uint8_t *)u->buffer)[8] == 7) { if (s != ult + 1) desorden++; ult = s; } enviados++; q[(qi + qn++) % 4096] = u; } }
  else if (r == USBDEVFS_REAPURBNDELAY) { static int alt; if (nrx && (alt = !alt)) { struct usbdevfs_urb *u = rxu[--nrx]; u->status = 0; u->actual_length = 100; *(void **)p = u; } else if (qn) { *(void **)p = q[qi]; q[qi]->status = 0; qi = (qi + 1) % 4096; qn--; } else { errno = EAGAIN; e = -1; } }
  pthread_mutex_unlock(&m); return e; }
#define ioctl fioctl
#include "../app/src/main/cpp/usbfs.c"
#undef ioctl
static volatile int recibidos; static uint32_t sn;
void aic_log(int l, const char *f, ...) { (void)l; }
void drv_usb_rx(int p, const uint8_t *b, size_t n) { recibidos++; for (int i = 0; i < 2; i++) { uint8_t x[1500] = {0}; uint32_t s = ++sn; memcpy(x, &s, 4); x[8] = 7; if (usbfs_tx(NULL, 0, x, sizeof x)) sn--; } }
void drv_usb_gone(void) {} void drv_usb_tick(void) {}
static void *otro(void *x) { int *c = x; for (int i = 0; i < 20000; i++) { uint8_t b[1500] = {0}; if (!usbfs_tx(NULL, 0, b, sizeof b)) (*c)++; } return NULL; }
int main(void) { int p[2]; pipe(p); struct usb_eps e = {0x81, 0, 2, 0}; usbfs_depth(24); struct timespec a, b; clock_gettime(CLOCK_MONOTONIC, &a); if (usbfs_start(p[1], &e)) return 1; int c = 0; pthread_t t; pthread_create(&t, NULL, otro, &c); pthread_join(t, NULL); clock_gettime(CLOCK_MONOTONIC, &b); double s = b.tv_sec - a.tv_sec + (b.tv_nsec - a.tv_nsec) / 1e9;
  printf("%s sigue mandando aunque reciba y reenvie a la vez\n", c == 20000 && !desorden && ult > 1000 && s < 20 ? "BIEN " : "FALLA"); printf("  del telefono %d de 20000, recibidos %d, reenviados %u, desorden %d, %.2f s\n", c, recibidos, ult, desorden, s); return !(c == 20000 && !desorden && ult > 1000 && s < 20); }
