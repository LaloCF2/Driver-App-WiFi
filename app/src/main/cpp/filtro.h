/* Lo que se deja pasar entre las apps y el adaptador: anuncios, apps frenadas o sin internet y descargas cortadas.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

enum filtro_modo { MODO_NORMAL = 0, MODO_FRENO, MODO_BLOQUEO };
struct filtro_opts {
    bool anuncios;          /* contesta "no existe" a los nombres de la lista */
    bool dns_visible;       /* cierra el DNS cifrado, que se saltaria la lista. No usar si la persona puso un DNS privado fijo */
    bool sin_quic;          /* las descargas van por TCP: menos acuses de subida */
    int freno_kbps;         /* tope de cada app frenada */
    int uid_propio;         /* esta app nunca se bloquea */
};
/* Pregunta de que app es una conexion nueva. -1 si no se sabe. Se llama sin candados puestos */
typedef int (*filtro_dueno)(int proto, uint32_t sip, int sport, uint32_t dip, int dport);

void filtro_iniciar(filtro_dueno f);
void filtro_opciones(const struct filtro_opts *o);
/* Un nombre por renglon; acepta formato hosts y ||nombre^. Devuelve cuantos quedaron */
int filtro_lista(const char *texto, size_t n);
/* Lo que la persona permitio o bloqueo a mano: gana sobre la lista */
void filtro_excepciones(const char *permitidos, const char *bloqueados);
void filtro_reglas(const int *uid, const int *modo, int n);
/* Paquete de una app. false: no se manda. Si *rn queda mayor que 0, resp es la respuesta para la app */
enum { FILTRO_RESP = 640 };
bool filtro_sale(const uint8_t *p, size_t n, uint8_t resp[FILTRO_RESP], size_t *rn);
/* Paquete que llega de la red. false: se tira */
bool filtro_entra(const uint8_t *p, size_t n);
/* Corta las conexiones de una app, o con uid < 0 las que estan descargando fuerte. Devuelve cuantas */
int filtro_cortar(int uid);
enum { FILTRO_CAMPOS = 6 };     /* uid, subida, bajada, conexiones activas, bytes por segundo, paquetes tirados */
int filtro_apps(int64_t *v, int max);
void filtro_cuentas(int64_t v[4]);              /* preguntas, bloqueadas, nombres en la lista, conexiones cortadas */
void filtro_bloqueados(char *out, size_t cap);  /* lineas nombre|veces|hace cuantos segundos, lo mas nuevo primero */
