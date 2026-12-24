/* Solo en compilaciones de prueba: en lugar de USB habla por TCP con
 * pruebas/chip_simulado.py, para probar la app entera sin adaptador.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "drv.h"
#include "simulador.h"
#include <arpa/inet.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <pthread.h>
#include <sys/socket.h>
#include <unistd.h>
static int fd = -1; static pthread_t th; static volatile bool quit; static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER;
static int rd(uint8_t *b, size_t n) { while (n) { ssize_t r = read(fd, b, n); if (r <= 0) return -1; b += r; n -= (size_t)r; } return 0; }
static int wr(const uint8_t *b, size_t n) { while (n) { ssize_t r = write(fd, b, n); if (r <= 0) return -1; b += r; n -= (size_t)r; } return 0; }
static void *loop(void *x) {
    (void)x; uint8_t h[4]; static uint8_t b[65536];
    while (!quit) {
        struct pollfd p = {fd, POLLIN, 0};
        if (poll(&p, 1, 15) > 0) { if (rd(h, 4)) break; size_t n = h[0] | (size_t)h[1] << 8; if (rd(b, n)) break; drv_usb_rx(0, b, n); }
        drv_usb_tick();
    }
    if (!quit) drv_usb_gone();
    return NULL;
}
int sim_start(int port) {
    struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons((uint16_t)port), .sin_addr.s_addr = inet_addr("127.0.0.1")};
    for (int i = 0;; i++) {     /* tras un reinicio el simulador tarda en volver, igual que el aparato */
        fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0); if (!connect(fd, (void *)&a, sizeof a)) break;
        close(fd); fd = -1; if (i > 60) return -1; usleep(100000);
    }
    int one = 1; setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
    quit = false; return pthread_create(&th, NULL, loop, NULL);
}
int sim_tx(void *x, int msg, const uint8_t *b, size_t n) {
    (void)x; uint8_t h[5] = {(uint8_t)msg, (uint8_t)n, (uint8_t)(n >> 8), 0, 0}; pthread_mutex_lock(&mx); int e = wr(h, 5) || wr(b, n); pthread_mutex_unlock(&mx); return e ? -1 : 0;
}
void sim_stop(void) { if (fd < 0) return; quit = true; pthread_join(th, NULL); shutdown(fd, SHUT_RDWR); close(fd); fd = -1; }
