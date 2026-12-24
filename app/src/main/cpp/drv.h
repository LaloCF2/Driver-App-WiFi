/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/* Lo que ve la app. Mantener igual que en Motor.kt */
enum drv_state { ST_OFF = 0, ST_LOADING, ST_READY, ST_SCANNING, ST_CONNECTING, ST_AUTH, ST_DHCP, ST_ONLINE, ST_LOST };
enum drv_code {
    E_NONE = 0, E_NO_ANSWER, E_FIRMWARE, E_CHIP, E_UNPLUGGED, E_NOT_FOUND, E_UNSUPPORTED_SEC, E_REJECTED,
    E_BAD_PASSWORD, E_NO_DHCP, E_DISCONNECTED, E_CRASHED, E_BY_USER, E_STUCK
};
enum drv_sec { SEC_OPEN = 0, SEC_WPA2 = 1, SEC_WPA3_ONLY = 2, SEC_OTHER = 3, SEC_ENTERPRISE = 4 };

struct drv_ip { uint32_t ip, gw, dns1, dns2; int prefix, mtu; };   /* en orden de red */
struct drv_stats { uint64_t rx, tx; int rssi, freq, gen, width, mbps; };   /* gen: 4, 5 o 6 (WiFi 6) */

struct drv_ops {
    void *ctx;
    /* Manda un bloque por USB. msg=1: tuberia de ordenes. Devuelve 0 o -1. */
    int (*usb_tx)(void *ctx, int msg, const uint8_t *buf, size_t len);
    int (*asset)(void *ctx, const char *name, uint8_t **buf);       /* tamano o -1; se libera con free() */
    void (*log)(void *ctx, int level, const char *line);
    void (*state)(void *ctx, int state, int code, const char *detail);
    void (*progress)(void *ctx, int step, int total, const char *what);
    void (*scan)(void *ctx, const char *lines);                     /* bssid|frecuencia|senal|seguridad|ssid en hex|generacion */
    void (*ip)(void *ctx, const struct drv_ip *ip);
    void (*packet)(void *ctx, const uint8_t *ip_packet, size_t len);  /* IPv4 que va para el telefono */
};

int drv_start(const struct drv_ops *ops, int is_dw);
void drv_stop(bool reboot_chip);            /* bloquea hasta que todo para */
void drv_scan(void);
/* insist: ya se habia conectado antes, asi que no se rinde hasta que la persona lo cancele */
void drv_connect(const uint8_t *ssid, size_t ssid_len, const char *pass, bool insist);
void drv_disconnect(void);
void drv_usb_rx(int pipe, const uint8_t *buf, size_t len);  /* desde el hilo de lectura USB; len 0: se perdio un pedazo */
int drv_reboot_chip(const struct drv_ops *ops);     /* sin arrancar el motor: el chip quedo encendido de otra vez */
void drv_usb_tick(void);                            /* unas 50 veces por segundo, mismo hilo */
void drv_usb_gone(void);
void drv_send_ip(const uint8_t *pkt, size_t len);   /* desde el hilo que lee la VPN */
void drv_get_stats(struct drv_stats *s);
