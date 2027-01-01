/* Cliente de WireGuard: lo que mandan las apps va cifrado hasta el servidor de la VPN de la persona (Proton u otra), por el adaptador.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "drv.h"
struct wg_conf { uint8_t priv[32], pub[32], psk[32]; uint32_t ip, dns, server; uint16_t port; int keepalive; };   /* direcciones en orden de red; ip: la que da la VPN */
struct wg_ops {
    void (*sale)(const uint8_t *p, size_t n);           /* paquete IPv4 ya cifrado, para el adaptador */
    void (*entra)(const uint8_t *p, size_t n);          /* paquete que ya se descifro, para las apps */
    bool (*mi_ip)(struct drv_ip *ip);                   /* la direccion del adaptador */
};
int wg_iniciar(const struct wg_ops *o);
/* Cambia de servidor al momento. NULL: se apaga. solo: mientras no haya saludo no sale nada, en vez de salir sin cifrar */
void wg_poner(const struct wg_conf *k, bool solo);
/* Paquete de una app. true: ya se atendio aqui (o se tiro). Lo de la red de la casa no se toca */
bool wg_sale(const uint8_t *p, size_t n);
bool wg_entra(const uint8_t *p, size_t n);              /* true: era del servidor */
enum { WG_NADA = 0, WG_SALUDA, WG_LISTO };
void wg_estado(int64_t v[5]);                           /* estado, segundos desde el ultimo saludo, bajada, subida, ms que tardo el saludo */
void wg_publica(const uint8_t priv[32], uint8_t pub[32]);
