/* Mal internet a proposito, para probar como se porta una app: retraso, brincos, perdida y poca velocidad. Y la captura de paquetes.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
struct mal_conf { int retraso, brinco, pierde, baja, sube, corta_cada, corta_dura; };     /* ms, ms, por mil, kbps, kbps (0: sin tope), segundos, segundos */
/* NULL: se acabo. Lo que estaba guardado se entrega */
void mal_poner(const struct mal_conf *c, void (*sale)(const uint8_t *p, size_t n), void (*entra)(const uint8_t *p, size_t n));
bool mal_hay(void);
/* El paquete queda aqui: se tira, o se entrega cuando le toque */
void mal_toma(const uint8_t *p, size_t n, bool entra);
void mal_cuentas(int64_t v[3]);                         /* pasaron, tirados, esperando */

/* Guarda paquetes en un archivo que abre Wireshark. El archivo queda a cargo de aqui. uid < 0: todas las apps. fd < 0: se cierra */
enum { CAP_NADIE = -100 };
void cap_poner(int fd, int uid, int64_t tope);
int cap_de(void);                                       /* uid que se captura, -1 todas, CAP_NADIE nada */
void cap_guarda(const uint8_t *p, size_t n);
void cap_cuentas(int64_t v[3]);                         /* paquetes, bytes en el archivo, 1 si se lleno */
