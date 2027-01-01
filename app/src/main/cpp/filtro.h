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
    bool sin_basura;        /* no gasta radio en avisos viejos de Windows y busquedas a toda la red */
    int freno_kbps;         /* tope de cada app frenada */
    int uid_propio;         /* esta app nunca se bloquea */
};
/* Pregunta de que app es una conexion nueva. -1 si no se sabe. Direcciones de 4 o 16 bytes. Se llama sin candados puestos */
typedef int (*filtro_dueno)(int proto, int largo, const uint8_t *sip, int sport, const uint8_t *dip, int dport);

void filtro_iniciar(filtro_dueno f);
void filtro_opciones(const struct filtro_opts *o);
/* Un nombre por renglon; acepta formato hosts y ||nombre^. Devuelve cuantos quedaron */
enum { LISTA_ANUNCIOS = 0, LISTA_PELIGRO, LISTA_APUESTAS, LISTA_ADULTO, LISTA_RASTREO, LISTAS, LISTA_PROPIA = LISTAS };
int filtro_lista(int cual, const char *texto, size_t n);       /* n = 0: la quita */
/* Lo que la persona permitio o bloqueo a mano: gana sobre la lista */
void filtro_excepciones(const char *permitidos, const char *bloqueados);
/* modo: enum filtro_modo; en MODO_FRENO, los bits de arriba (modo >> 4) son su propio tope en kbps, 0 el de todas */
void filtro_reglas(const int *uid, const int *modo, int n);
/* Paquete de una app. false: no se manda. Si *rn queda mayor que 0, resp es la respuesta para la app */
enum { FILTRO_RESP = 640 };
/* Si devuelve true y ademas *rn es mayor que 0, hacen falta las dos cosas: entregar la respuesta y mandar el paquete */
bool filtro_sale(const uint8_t *p, size_t n, uint8_t resp[FILTRO_RESP], size_t *rn);
/* Paquete que llega de la red. false: se tira */
bool filtro_entra(const uint8_t *p, size_t n);
/* Corta las conexiones de una app, o con uid < 0 las que estan descargando fuerte. Devuelve cuantas */
int filtro_cortar(int uid);
enum { FILTRO_CAMPOS = 7 };     /* uid, subida, bajada, conexiones activas, bytes por segundo, paquetes tirados, paquetes de juego o llamada por segundo */
int filtro_apps(int64_t *v, int max);
/* Mientras se juega, todo lo que no sea de estas apps comparte un tope. kbps 0: sin tope */
void filtro_juego(const int *uid, int n, int kbps);
/* Apps a las que no se les bloquea nada, ni anuncios ni DNS cifrado */
void filtro_libres(const int *uid, int n);
/* Apps que pueden usar tambien el internet del telefono (suma.h) */
void filtro_suma(const int *uid, int n, bool menos);      /* menos: todas las apps, salvo las de la lista */
/* Cierra descargas de esas apps que van por el adaptador, para que se abran por el otro lado. todas: cada una; si no, solo una, y de
 * una app que tenga al menos dos: con una sola no se gana nada. otro: true si ese puerto ya va por el telefono. Devuelve cuantas */
int filtro_mudar(bool (*otro)(int puerto), bool todas);
bool filtro_escogida(const uint8_t *p, size_t n);
/* De que app es esta conexion, para acelerarla. SUMA_NADIE (-2): ya es la de afuera, o no se puede */
int filtro_de_quien(const uint8_t *p, size_t n);
/* La conexion de la app se atiende aqui mismo: lo que cuenta y se frena es la de afuera */
void filtro_interna(const uint8_t *p, size_t n);
void filtro_prestado(int puerto, int uid);
/* Cuenta un paquete que llego por el otro lado */
void filtro_anota(const uint8_t *p, size_t n);
/* Tope de todo lo pesado, para que nunca se forme fila en el router. 0: sin tope */
void filtro_fila(int baja_kbps, int sube_kbps);
/* Con quien habla una app: lineas nombre|subida|bajada|hace cuantos segundos|1 si esta en alguna lista|bytes sin cifrar|ip, de mas a menos */
void filtro_destinos(int uid, char *out, size_t cap);
void filtro_mundo(char *o, size_t cap);
void filtro_cuentas(int64_t v[4]);              /* preguntas, bloqueadas, nombres en la lista, conexiones cortadas */
void filtro_bloqueados(char *out, size_t cap);  /* lineas nombre|veces|hace cuantos segundos|lista, lo mas nuevo primero */
/* Cada app puede salir por su propia VPN (wg.h). tunel: 0 la de todos, 1 a 3 otra, -1 ninguna */
struct filtro_ruta { int uid, tunel; bool mal; };
void filtro_desvia(const int *uid, const int *tunel, int n);
void filtro_malos(const int *uid, int n);               /* apps con mal internet a proposito (mal.h) */
bool filtro_ruta(const uint8_t *p, size_t n, bool entra, struct filtro_ruta *r);        /* false: no se sabe de quien es */
/* Recuerda las direcciones de los nombres. Las que se usan seguido se contestan aunque ya vencieran, y se preguntan otra vez al mismo tiempo */
void filtro_recuerda(bool si);
void filtro_olvida(void);                               /* cambio la red o el DNS */
void filtro_memoria(int64_t v[3]);                      /* preguntas, contestadas de memoria, de esas las que ya habian vencido */
/* Arma en o la respuesta a la pregunta q. Los dn bytes del DNS ya estan en o + 48. Devuelve el tamano del paquete */
size_t dns_vuelta(const uint8_t *q, size_t qn, uint8_t *o, size_t dn);
