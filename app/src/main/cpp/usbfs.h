/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stddef.h>
#include <stdint.h>
struct usb_eps { int in_data, in_msg, out_data, out_msg; };     /* direcciones de los extremos; 0 si no existe */
int usbfs_start(int fd, const struct usb_eps *eps);
int usbfs_tx(void *ctx, int msg, const uint8_t *buf, size_t len);
void usbfs_stop(void);
void usbfs_depth(int n);        /* cuantos paquetes pueden esperar turno: menos es menos retraso, mas es mas velocidad */
int usbfs_clear_halt(int fd, unsigned endpoint);
int usbfs_reset(int fd);     /* reinicia el puerto, como quitar y poner el aparato */
