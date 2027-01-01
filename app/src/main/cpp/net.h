/* Tramas de red que arma la propia app: ARP y DHCP.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include "drv.h"
enum { DHCP_NONE = 0, DHCP_OFFER = 2, DHCP_ACK = 5, DHCP_NAK = 6 };
struct dhcp_lease { struct drv_ip ip; uint32_t server; uint32_t seconds; };
/* type: 1 = DISCOVER, 3 = REQUEST. Devuelve el tamano del paquete IP. */
/* id: con que se presenta, normalmente la MAC; nombre: como sale en la lista del router */
size_t dhcp_build(uint8_t *b, size_t cap, int type, uint32_t xid, const uint8_t mac[6], uint32_t want, uint32_t server, uint32_t ciaddr, const uint8_t id[6], const char *nombre);
int dhcp_parse(const uint8_t *ip_pkt, size_t len, uint32_t xid, const uint8_t mac[6], struct dhcp_lease *out);
bool is_dhcp_reply(const uint8_t *ip_pkt, size_t len);
/* Juegos, llamadas, DNS y ping: UDP que no sea una descarga por QUIC, e ICMP */
bool is_urgent(const uint8_t *ip_pkt, size_t len);
/* Marca en skip los acuses TCP que uno posterior del mismo lote ya cubre: menos turnos de radio en las bajadas */
struct pkt { uint8_t *p; size_t n; bool skip; };
void thin_acks(struct pkt *v, int count);
size_t arp_build(uint8_t b[28], int op, const uint8_t smac[6], uint32_t sip, const uint8_t dmac[6], uint32_t dip);
