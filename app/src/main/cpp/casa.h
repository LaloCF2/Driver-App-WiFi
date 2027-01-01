/* Nombres para los equipos de la casa: nube.casa, mc.casa... Cada uno tiene una direccion inventada de la 198.18.53.0/24, y aqui se cambia por
 * la de verdad; asi tambien se puede llegar a su puerto sin escribirlo.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
/* Renglones "nombre|direccion|puerto". puerto 0: el que pida la app; con puerto, lo que vaya al 80 llega a ese. 127.0.0.1: este telefono */
void casa_nombres(const char *texto);
/* false: se contesta la direccion de verdad, porque lo que salga no va a pasar por aqui */
void casa_virtual(bool si);
/* Direccion para contestar, en orden de red. 0: ese nombre no es de la casa */
uint32_t casa_busca(const char *nombre);
bool casa_sale(uint8_t *p, size_t n);                   /* true: era para un equipo de la casa y ya lleva su direccion */
void casa_entra(uint8_t *p, size_t n);                  /* la respuesta regresa con la inventada */
bool casa_es(const uint8_t *p);                         /* va a una direccion inventada */
