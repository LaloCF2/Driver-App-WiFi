/* Cliente de WireGuard: lo que mandan las apps va cifrado hasta el servidor de la VPN de la persona (Proton u otra). Puede haber varios
 * a la vez, para que cada app salga por el suyo, y cada uno puede ir por el adaptador o por el internet del telefono sin que nada se corte.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "drv.h"
enum { WG_TUNELES = 5, WG_PRUEBA = 4 };                 /* 0: el de todos; 1 a 3: los de apps escogidas; 4: para medir un servidor sin usarlo */
struct wg_conf { uint8_t priv[32], pub[32], psk[32]; uint32_t ip, dns, server; uint16_t port; int keepalive; };   /* direcciones en orden de red; ip: la que da la VPN */
struct wg_ops {
    void (*sale)(const uint8_t *p, size_t n);           /* paquete IPv4 ya cifrado, para el adaptador */
    void (*entra)(const uint8_t *p, size_t n);          /* paquete que ya se descifro, para las apps */
    bool (*mi_ip)(struct drv_ip *ip);                   /* la direccion del adaptador. false: no esta en linea */
    bool (*casa)(struct drv_ip *ip);                    /* la direccion que ven las apps. NULL: la misma del adaptador */
    int (*prepara)(int fd);                             /* saca el socket de la VPN de Android y lo amarra a la red del telefono. 0: listo */
};
int wg_iniciar(const struct wg_ops *o);
/* Cambia de servidor al momento. NULL: se apaga. solo: mientras no haya saludo no sale nada, en vez de salir sin cifrar */
void wg_poner(int cual, const struct wg_conf *k, bool solo);
/* Paquete de una app. true: ya se atendio aqui (o se tiro). Lo de la red de la casa no se toca */
bool wg_sale(int cual, const uint8_t *p, size_t n);
bool wg_entra(const uint8_t *p, size_t n);              /* true: era de un servidor */
/* Por donde va lo cifrado. La sesion sigue: para el servidor solo cambio de donde le hablan. -1: no se pudo */
enum { WG_ADAPTADOR = 0, WG_TELEFONO };
int wg_camino(int via);
int wg_va_por(void);
int wg_aire(void);                                      /* ya hay internet por el adaptador? ms desde que contesto, o -1 */
/* El puerto que abrio la VPN hacia afuera: lo que llegue ahi se le entrega al puerto local. 0: ninguno */
void wg_puerta(int publico, int udp, int tcp);         /* cada protocolo llega a su puerto local. 0: ese no entra */
void wg_fuera(const uint32_t *ip, int n);               /* los que no pueden entrar. A los que esten, los saca */
size_t wg_visitas(char *b, size_t n);                   /* primera linea: cuantas veces tocaron los de afuera. Luego ip|protocolo|puerto|seg desde que llego|seg desde lo ultimo|entro|salio */
/* Lo mismo por los dos lados. 0: no; 1: juegos y llamadas; 2: todo. Regresa -1 si no hay internet del telefono */
int wg_doble(int modo);
bool wg_eco(int cual, uint32_t a, int k);               /* un ping por ese tunel; -1: directo por el adaptador. k: 0 a 31 */
int wg_eco_ms10(int k);                                 /* lo que tardo en decimas de ms, o -1 */
void wg_cuentas(int64_t v[5]);                          /* bytes por el telefono, llegaron por el adaptador, por el telefono, cuantos se mandaron doble, modo */
int wg_visitantes(void);                                /* cuantos hablaron por ese puerto en el ultimo minuto */
enum { WG_NADA = 0, WG_SALUDA, WG_LISTO };
void wg_estado(int cual, int64_t v[6]);                 /* estado, segundos desde el ultimo saludo, bajada, subida, ms que tardo el saludo, ms que lleva sin contestar */
void wg_publica(const uint8_t priv[32], uint8_t pub[32]);
/* Cambia una direccion de un paquete IPv4 (donde: 12 origen, 16 destino) y arregla las sumas */
void ip_cambia(uint8_t *p, size_t n, int donde, uint32_t nueva);
void ip_puerto(uint8_t *p, size_t n, int donde, unsigned nuevo);       /* donde: 0 origen, 2 destino */
