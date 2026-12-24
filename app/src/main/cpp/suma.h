/* Sumar el adaptador y el internet del telefono: algunas conexiones nuevas de las apps escogidas salen por
 * el otro. Cada conexion va entera por un lado; por eso ayuda a las descargas que abren varias a la vez.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
struct suma_ops {
    void (*app)(const uint8_t *p, size_t n);            /* paquete para la app */
    void (*adaptador)(const uint8_t *p, size_t n);      /* paquete que si va por el adaptador */
    int (*prepara)(int fd);                             /* saca el socket de la VPN y lo amarra a la otra red. 0: listo */
};
int suma_iniciar(const struct suma_ops *o);
void suma_parar(void);
/* peso de cada lado: a que velocidad va. telefono 0: apagado */
void suma_pesos(int adaptador, int telefono);
/* Paquete de una app. escogida: la persona dejo que esta app use los dos. true: ya se atendio aqui */
bool suma_sale(const uint8_t *p, size_t n, bool escogida);
void suma_cuentas(int64_t v[5]);                        /* bajada, subida, conexiones abiertas, atendidas, regresadas al adaptador */
