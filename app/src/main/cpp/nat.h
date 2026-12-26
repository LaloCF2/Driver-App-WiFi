/* Traductor de direcciones: los aparatos del repetidor salen por el adaptador con la direccion que le dio el router.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
enum { NAT_DESDE = 61010, NAT_CUANTOS = 4400 };      /* Android usa del 32768 al 60999 para lo suyo: no se estorban */
void nat_limpia(void);
/* Cambia p en su lugar. yo: la direccion del adaptador; casa: la nuestra en la red repartida; dns: a quien se le preguntan los nombres. Todo en orden de red */
bool nat_sale(uint8_t *p, size_t n, uint32_t yo, uint32_t casa, uint32_t dns, int mtu, int64_t ahora);
/* Si es para un aparato del repetidor lo deja listo para entregarselo */
bool nat_entra(uint8_t *p, size_t n, int64_t ahora);
