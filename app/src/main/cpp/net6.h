/* Lo minimo de IPv6 para que las apps lo usen por el adaptador: vecinos, router y direccion propia (SLAAC).
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
struct ra6 { uint8_t src[16], mac[6], prefix[16], dns[2][16]; int plen, n_dns, mtu; uint32_t router_s, valid_s; bool has_mac, has_prefix; };
enum { ND_RS = 133, ND_RA = 134, ND_NS = 135, ND_NA = 136 };
extern const uint8_t ALL_NODES6[16], ALL_ROUTERS6[16];
/* Mensaje ICMPv6 con su cabecera IP y suma. body empieza despues de tipo, codigo y suma */
size_t icmp6(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t dst[16], int type, const uint8_t *body, size_t n);
size_t nd_rs(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t mac[6]);
size_t nd_ns(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t mac[6], const uint8_t target[16]);
size_t nd_na(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t mac[6], const uint8_t dst[16], bool solicited);
/* Avisa a los puntos de acceso que filtran que queremos los mensajes para esta direccion */
size_t mld_join(uint8_t *b, size_t cap, const uint8_t src[16], const uint8_t addr[16]);
/* Un aviso de router bien formado. Lo que no trae queda en cero */
bool ra_parse(const uint8_t *p, size_t n, struct ra6 *o);
/* Tipo de mensaje de vecinos si p es ICMPv6 valido de ese protocolo; 0 si no */
int nd_type(const uint8_t *p, size_t n);
/* MAC que trae un NS (opcion 1) o NA (opcion 2) */
bool nd_mac(const uint8_t *p, size_t n, int option, uint8_t mac[6]);
void mac6(const uint8_t ip[16], uint8_t mac[6]);        /* 33:33:... de una direccion de grupo */
void group6(const uint8_t addr[16], uint8_t out[16]);   /* grupo por el que preguntan por una direccion */
/* Direccion estable para esta red y este adaptador, sin delatar la MAC */
void addr6(uint8_t out[16], const uint8_t prefix[16], const uint8_t mac[6]);
