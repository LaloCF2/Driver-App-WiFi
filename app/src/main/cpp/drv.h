/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/* Lo que ve la app. Mantener igual que en Motor.kt */
enum drv_state { ST_OFF = 0, ST_LOADING, ST_READY, ST_SCANNING, ST_CONNECTING, ST_AUTH, ST_DHCP, ST_ONLINE, ST_LOST, ST_AP };
enum drv_code {
    E_NONE = 0, E_NO_ANSWER, E_FIRMWARE, E_CHIP, E_UNPLUGGED, E_NOT_FOUND, E_UNSUPPORTED_SEC, E_REJECTED,
    E_BAD_PASSWORD, E_NO_DHCP, E_DISCONNECTED, E_CRASHED, E_BY_USER, E_STUCK
};
enum drv_sec { SEC_OPEN = 0, SEC_WPA2 = 1, SEC_WPA3_ONLY = 2, SEC_OTHER = 3, SEC_ENTERPRISE = 4 };

struct drv_ip { uint32_t ip, gw, dns1, dns2; int prefix, mtu; };   /* en orden de red */
struct drv_ip6 { uint8_t addr[16], dns[2][16]; int prefix, mtu, n_dns; };        /* prefix 0: se acabo */
struct drv_stats { uint64_t rx, tx; int rssi, freq, gen, width, mbps; };   /* gen: 4, 5 o 6 (WiFi 6) */

struct drv_ops {
    void *ctx;
    /* Manda un bloque por USB. msg=1: tuberia de ordenes; 2: datos que no pueden esperar lugar (si no hay, se forman o se tiran). Devuelve 0 o -1. */
    int (*usb_tx)(void *ctx, int msg, const uint8_t *buf, size_t len);
    int (*asset)(void *ctx, const char *name, uint8_t **buf);       /* tamano o -1; se libera con free() */
    void (*log)(void *ctx, int level, const char *line);
    void (*state)(void *ctx, int state, int code, const char *detail);
    void (*progress)(void *ctx, int step, int total, const char *what);
    void (*scan)(void *ctx, const char *lines);                     /* bssid|frecuencia|senal|seguridad|ssid en hex|generacion|ancho|lado|uso del canal|equipos|antenas|WMM|sabe 40 MHz|algun equipo no tolera 40|baja a 20 por los vecinos */
    void (*ip)(void *ctx, const struct drv_ip *ip);
    void (*ip6)(void *ctx, const struct drv_ip6 *ip);
    void (*packet)(void *ctx, const uint8_t *ip_packet, size_t len);  /* IPv4 que va para el telefono */
};

/* El adaptador como repetidor: crea su propia red y reparte el internet del telefono. pass de 8 a 63; freq: 2412 a 2472 */
struct drv_ap_opts {
    int freq; uint32_t ip; bool aparte;                 /* aparte: red de invitados, cada quien solo ve internet */
    bool junto;                                         /* sin soltar la red a la que esta conectado: recibe y reparte a la vez, en el mismo canal (freq no cuenta) */
};
void drv_ap(const uint8_t *ssid, size_t ssid_len, const char *pass, const struct drv_ap_opts *o, void (*sale)(const uint8_t *ip_packet, size_t len));
int drv_ap_como(void);                              /* 0 apagado, 1 solo reparte, 2 recibe y reparte, -1 el chip no quiso recibir y repartir a la vez */
void drv_ap_fin(void);                              /* apaga la red propia y no toca nada mas */
bool drv_mi_ip(struct drv_ip *ip);                  /* la direccion que dio el router; false si no hay internet por el adaptador */
/* Ping parejo: cada ms sin trafico se manda un paquete chiquito para que el modem de datos no se duerma. 0: no */
void drv_latido(int ms);
void drv_ap_saca(const uint8_t mac[6]);
/* Oir a los demas aparatos del mismo router (solo quien habla y que tan fuerte, nunca que dice). nivel 0: no; 1: abre el filtro; 2: ademas la interfaz de escucha */
void drv_oye(int nivel);
void drv_oidos(char *out, size_t cap);              /* lineas mac|senal|ms desde la ultima vez|cuantas */

/* Lo que la persona escoge en Ajustes. Los marcados con * se aplican al arrancar; los demas, al momento o al conectar */
struct drv_opts {
    int band;           /* 0 cualquiera, 2 o 5 */
    int only20;         /* * solo canales de 20 MHz */
    int max_gen;        /* * 0 todo, 5 sin WiFi 6, 4 solo WiFi 4 */
    int power_cut;      /* * dB menos que de fabrica */
    int random_mac;     /* * */
    int power_save;     /* la radio duerme entre paquetes */
    int priority;       /* juegos y llamadas pasan primero */
    int ipv6;
    uint8_t bssid[6];   /* conectarse solo a este punto; ceros: cualquiera */
};
void drv_set_opts(const struct drv_opts *o);
/* Como presentarse en la red a la que se va a entrar. Vale desde la siguiente vez que se conecte o vuelva a entrar */
struct drv_red {
    uint8_t mac[6];         /* ceros: la de fabrica */
    uint8_t id[6];          /* con que se pide la direccion; ceros: la MAC. Otro distinto hace que el router de otra direccion */
    char nombre[33];        /* vacio: sin nombre */
    struct drv_ip fija;     /* ip 0: la que de el router */
};
void drv_set_red(const struct drv_red *r);
int drv_start(const struct drv_ops *ops, int is_dw);
void drv_stop(bool reboot_chip);            /* bloquea hasta que todo para */
void drv_scan(void);
/* insist: ya se habia conectado antes, asi que no se rinde hasta que la persona lo cancele */
void drv_connect(const uint8_t *ssid, size_t ssid_len, const char *pass, bool insist);
void drv_disconnect(void);
void drv_peek(void);                                /* vuelve a leer lo que anuncia el router, solo en su canal: menos de 0.2 s */
void drv_rejoin(void);                              /* sale y entra a la misma red */
void drv_cool(int db);                              /* baja la potencia al momento, por calor. 0: normal */
void drv_usb_rx(int pipe, const uint8_t *buf, size_t len);  /* desde el hilo de lectura USB; len 0: se perdio un pedazo */
int drv_reboot_chip(const struct drv_ops *ops);     /* sin arrancar el motor: el chip quedo encendido de otra vez */
void drv_usb_tick(void);                            /* unas 50 veces por segundo, mismo hilo */
void drv_usb_gone(void);
void drv_send_ip(const uint8_t *pkt, size_t len);   /* desde el hilo que lee la VPN */
void drv_get_stats(struct drv_stats *s);
int drv_senales(int64_t desde, int *v, int max);   /* la senal de cada paquete de los ultimos ms: pares hace cuanto, dBm */
void drv_watch_link(bool on);                       /* pregunta al chip por el enlace cada 2 s, solo mientras alguien lo mira */
void drv_info(char *out, size_t cap);               /* lineas "clave=valor" */
/* Examen del chip: solo preguntas que leen. cuales: un bit por pregunta, en el orden de la lista. Lineas p|clave|estado|bytes|ms|hex */
void drv_examen(uint32_t cuales);
void drv_examen_dice(char *out, size_t cap);
/* A que velocidad van los paquetes mientras se mira. Lineas r|gen|ancho|mbps|paquetes y t|gen|ancho|mbps|enviados|llegaron|probabilidad */
void drv_mira_enlace(bool on);
void drv_enlace_dice(char *out, size_t cap);
void drv_find_hosts(char *out, size_t cap);         /* pregunta por ARP a toda la red; tarda unos 3 s. Lineas ip|mac */
