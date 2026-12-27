/* Punto de acceso WPA2: el adaptador reparte internet con su propia red. El chip solo pone la radio y cifra;
 * aqui se contesta a quien se quiere conectar, se hace el saludo de cuatro pasos y se dan direcciones.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
enum { AP_MAX = 8, AP_NADIE = -1 };
struct ap_nuevo { uint8_t mac[6], rates[12], ht[26]; int n_rates; bool con_ht, qos; uint16_t aid; };
struct ap_env {
    int (*mgmt)(const uint8_t *f, size_t n);
    /* sta: numero del chip. mas: quedan otros guardados para este aparato, que esta medio dormido */
    int (*data)(int sta, const uint8_t dst[6], const uint8_t src[6], uint16_t tipo, const uint8_t *p, size_t n, bool qos, bool mas);
    int (*sta_add)(const struct ap_nuevo *s);           /* numero del chip o -1 */
    void (*sta_del)(int sta);
    int (*key)(int sta, const uint8_t llave[16], int idx);       /* sta AP_NADIE: llave de grupo */
    int (*abre)(int sta);
    void (*tim)(int sta, bool hay);                     /* avisa en el anuncio que tiene algo guardado */
    void (*sale)(const uint8_t *ip, size_t n);          /* paquete de un aparato hacia internet */
    void (*azar)(void *p, size_t n);
    int64_t (*ahora)(void);
    void (*despierta)(void);                            /* que ap_tick corra ya */
    void (*dice)(const char *s);
};
struct ap_red { uint8_t ssid[32]; int ssid_n; char pass[65]; int freq; uint8_t mac[6]; uint32_t ip; bool aparte, junto; };      /* ip: la nuestra, en orden de red; reparte en su /24 */
/* Los que dicen (control) solo se llaman desde el hilo de control, porque le hablan al chip y esperan respuesta */
void ap_inicia(const struct ap_env *e, const struct ap_red *r);                      /* (control) */
size_t ap_anuncio(uint8_t *b, size_t cap, size_t *tim);                             /* beacon completo; tim: donde va el mapa de dormidos */
int ap_listo(int bcmc);                                                            /* (control) el chip ya anuncia: se pone la llave de grupo */
void ap_acaba(void);                                                               /* (control) */
void ap_mgmt(const uint8_t *f, size_t n);                                          /* (control) */
void ap_eapol(const uint8_t mac[6], const uint8_t *p, size_t n);                   /* (control) */
void ap_tick(void);                                                                /* (control) */
void ap_saca(const uint8_t mac[6]);                                                /* (control) */
void ap_perdido(int sta);                                                          /* (control) el chip dice que ya no contesta */
/* Devuelve true si es EAPOL y hay que pasarlo al hilo de control */
bool ap_llega(const uint8_t sa[6], const uint8_t da[6], uint16_t tipo, const uint8_t *p, size_t n);
void ap_duerme(int sta, bool si);
void ap_pide(int sta, int cuantos);
void ap_senal(int sta, int dbm);
bool ap_es_suya(uint32_t ip);
void ap_entrega(const uint8_t *ip, size_t n);                                      /* de internet hacia un aparato */
void ap_bloqueados(const char *macs);                                              /* uno por renglon */
size_t ap_lista(char *b, size_t cap);                                              /* mac|ip|senal|estado|bajada|subida|segundos|quieto|nombre en hex|gastado del tope|1 si ya se lo acabo */
/* Un renglon por aparato: mac kbps megas gastado. kbps o megas 0: sin tope. gastado: bytes que ya llevaba; -1: empieza de cero. La mac ff:ff:ff:ff:ff:ff es "los demas" */
void ap_topes(const char *s);
/* Mientras este aparato use la red, los demas se reparten resto_kbps en cada sentido. mac NULL: nadie */
void ap_prioridad(const uint8_t *mac, int resto_kbps);
bool ap_cediendo(void);                                                            /* si ahora mismo los demas estan cediendo */
