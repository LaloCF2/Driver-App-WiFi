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
    void (*directa)(const uint8_t *p, size_t n);        /* para la app, sin volver a contarlo: ya se conto afuera */
    void (*prestado)(int puerto, int uid);              /* este puerto nuestro trabaja para esa app */
};
int suma_iniciar(const struct suma_ops *o);
void suma_parar(void);
/* peso de cada lado: a que velocidad va. telefono 0: apagado */
void suma_pesos(int adaptador, int telefono);
/* Sin red propia, Android deja a cada conexion una ventana de 110 KB y las descargas se quedan cortas. Con esto la
 * conexion de la app se atiende aqui mismo y hacia el router sale otra con la ventana que hace falta */
void suma_acelera(bool si);
/* Con cuanto empieza cada conexion en este momento, en bytes. Android lo cambia segun la red propia: 87380 cuando no hay ninguna */
int suma_ventana(void);
/* Sin adaptador: todo lo que entra se atiende con el internet del telefono */
void suma_todo(bool si);
/* Paquete de una app. escogida: la persona dejo que esta app use los dos. uid: de quien es, SUMA_NADIE si no se acelera. true: ya se atendio aqui.
 * tomada: es una conexion nueva que se acelero */
enum { SUMA_NADIE = -2 };
bool suma_sale(const uint8_t *p, size_t n, bool escogida, int uid, bool *tomada);
bool suma_udp(const uint8_t *p, size_t n);              /* solo con suma_todo */
void suma_cuentas(int64_t v[5]);                        /* bajada, subida, conexiones abiertas, atendidas, regresadas al adaptador */
