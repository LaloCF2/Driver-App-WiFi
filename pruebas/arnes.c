/* Corre el driver en la PC contra el adaptador simulado (chip_simulado.py).
 * SPDX-License-Identifier: GPL-2.0-only */
#include "../app/src/main/cpp/drv.h"
#include "../app/src/main/cpp/ap.h"
#include "../app/src/main/cpp/nat.h"
#include "../app/src/main/cpp/net.h"
#include <time.h>
#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <poll.h>
#include <unistd.h>
static int fd; static const char *fwdir; static volatile int state = -1, code, pongs, bulk, bad, scans; static volatile struct drv_ip ip; static int verbose;
static pthread_mutex_t wr = PTHREAD_MUTEX_INITIALIZER;
static int xread(void *b, size_t n) { size_t k = 0; while (k < n) { ssize_t r = read(fd, (char *)b + k, n - k); if (r <= 0) return -1; k += (size_t)r; } return 0; }
static int tx(void *x, int msg, const uint8_t *b, size_t n) { (void)x; uint8_t h[5] = {msg == 1, (uint8_t)n, (uint8_t)(n >> 8), 0, 0}; pthread_mutex_lock(&wr); int e = write(fd, h, 5) != 5 || write(fd, b, n) != (ssize_t)n; pthread_mutex_unlock(&wr); return e ? -1 : 0; }
static int asset(void *x, const char *name, uint8_t **o) { (void)x; char p[300]; snprintf(p, sizeof p, "%s/%s", fwdir, name); FILE *f = fopen(p, "rb"); if (!f) return -1; fseek(f, 0, SEEK_END); long n = ftell(f); rewind(f); *o = malloc((size_t)n + 1); if (fread(*o, 1, (size_t)n, f) != (size_t)n) n = -1; fclose(f); return (int)n; }
static void lg(void *x, int l, const char *s) { (void)x; if (verbose || l == 1) printf("    [%d] %s\n", l, s); }
static void st(void *x, int s, int c, const char *d) { (void)x; printf("  estado=%d codigo=%d %s\n", s, c, d); code = c; state = s; }
static void pr(void *x, int s, int t, const char *w) { (void)x; printf("  %d/%d %s\n", s, t, w); }
static void sc(void *x, const char *l) { (void)x; printf("%s", l); scans++; }
static void ipf(void *x, const struct drv_ip *i) { (void)x; ip = *i; char a[20], b[20]; inet_ntop(AF_INET, &i->ip, a, 20); inet_ntop(AF_INET, &i->gw, b, 20); printf("  ip=%s/%d gw=%s\n", a, i->prefix, b); }
static uint32_t next_seq; static volatile struct drv_ip6 ip6; static volatile int pongs6;
static void ip6f(void *x, const struct drv_ip6 *i) { (void)x; ip6 = *i; char a[50]; inet_ntop(AF_INET6, i->addr, a, 50); printf("  ip6=%s/%d dns=%d mtu=%d\n", a, i->prefix, i->n_dns, i->mtu); }
static volatile int nat_va, nat_viene; static int64_t ahora(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000LL + t.tv_nsec / 1000000; }
static void pk(void *x, const uint8_t *p, size_t n) { (void)x; if (nat_va && nat_entra((uint8_t *)(uintptr_t)p, n, ahora())) { nat_viene++; ap_entrega(p, n); return; } if (p[0] >> 4 == 6) { if (p[6] == 58 && p[40] == 129 && n == 104) pongs6++; return; } if (p[9] == 1) { if (p[20] == 0 && n == 20 + 8 + 56) pongs++; else bad++; } else if (p[9] == 253) { uint32_t s; memcpy(&s, p + 20, 4); if (s != next_seq || n != 20 + 4 + s % 1400) { bad++; } next_seq = s + 1; bulk++; } }
static void *rx(void *x) { (void)x; uint8_t h[4], b[8192]; for (;;) { struct pollfd q = {fd, POLLIN, 0}; if (poll(&q, 1, 10) > 0) { if (xread(h, 4)) break; size_t n = h[0] | (size_t)h[1] << 8; if (xread(b, n)) break; drv_usb_rx(0, b, n); } drv_usb_tick(); } drv_usb_gone(); return NULL; }
static size_t ack(uint8_t *p, uint32_t n, int port, int flags, int sack, int data) {
    size_t h = 20 + (sack ? 12 : 0), t = 20 + h + (size_t)data; memset(p, 0, t); p[0] = 0x45; p[2] = (uint8_t)(t >> 8); p[3] = (uint8_t)t; p[9] = 6; p[12] = 10; p[16] = 11;
    p[21] = (uint8_t)port; n = htonl(n); memcpy(p + 28, &n, 4); p[32] = (uint8_t)(h / 4 << 4); p[33] = (uint8_t)flags; if (sack) { p[40] = p[41] = 1; p[42] = 5; p[43] = 10; } return t;
}
static int acks_ok(void) {
    static uint8_t b[9][100]; struct pkt v[9] = {0}; int i = 0; uint32_t w = 0xffffff00u;
    size_t n[9] = {ack(b[0], w, 1, 16, 0, 0), ack(b[1], w + 100, 1, 16, 0, 0), ack(b[2], w + 0x200, 1, 16, 0, 0) /* da la vuelta */, ack(b[3], 5, 2, 16, 0, 0), ack(b[4], w + 0x200, 1, 16, 0, 0) /* repetido */,
        ack(b[5], 6, 2, 16, 1, 0) /* SACK */, ack(b[6], 7, 2, 16, 0, 10) /* con datos */, ack(b[7], 8, 2, 17, 0, 0) /* FIN */, ack(b[8], 9, 2, 16, 0, 0)};
    for (i = 0; i < 9; i++) v[i] = (struct pkt){b[i], n[i], false};
    thin_acks(v, 9); static const int want[9] = {1, 1, 0, 1, 0, 0, 0, 0, 0}; for (i = 0; i < 9; i++) if (v[i].skip != want[i]) return 0;
    return 1;
}
static int wait_state(int s, int ms) { for (int i = 0; i < ms / 10; i++) { if (state == s) return 1; usleep(10000); } return 0; }
#define CHECK(c, what) do { int ok_ = (c); printf("%s %s\n", ok_ ? "BIEN " : "FALLA", what); if (!ok_) fail++; } while (0)
static void ping(uint32_t dst) { uint8_t p[84] = {0x45, 0, 0, 84, 0, 0, 0, 0, 64, 1}; memcpy(p + 12, (void *)&ip.ip, 4); memcpy(p + 16, &dst, 4); p[20] = 8; for (int i = 28; i < 84; i++) p[i] = (uint8_t)i; drv_send_ip(p, 84); }
static void grande(uint32_t dst) { static uint8_t p[1228] = {0x45, 0, 0x04, 0xcc, 0, 0, 0, 0, 64, 1}; memcpy(p + 12, (void *)&ip.ip, 4); memcpy(p + 16, &dst, 4); p[20] = 8; drv_send_ip(p, sizeof p); }
/* Hace de telefono: contesta el DNS de los aparatos del repetidor */
static volatile int dns_ap;
static void afuera(const uint8_t *p, size_t n) {
    if (p[9] != 17 || p[22] || p[23] != 53) return;
    uint8_t r[600]; if (n > sizeof r) return; memcpy(r, p, n); memcpy(r + 12, p + 16, 4); memcpy(r + 16, p + 12, 4); memcpy(r + 20, p + 22, 2); memcpy(r + 22, p + 20, 2); r[30] |= 0x80; dns_ap++; ap_entrega(r, n);
}
/* Los aparatos salen por el adaptador, con la direccion que le dio el router */
static void por_adaptador(const uint8_t *p, size_t n) { uint8_t b[2048]; struct drv_ip yo; if (n > sizeof b || !drv_mi_ip(&yo)) return; memcpy(b, p, n); if (nat_sale(b, n, yo.ip, inet_addr("10.41.7.1"), yo.gw, 1500, ahora())) { nat_va++; drv_send_ip(b, n); } }
int main(int argc, char **argv) {
    int fail = 0; struct sockaddr_un a = {.sun_family = AF_UNIX}; (void)argc; setvbuf(stdout, NULL, _IOLBF, 0);
    strncpy(a.sun_path, argv[1], sizeof a.sun_path - 1); fwdir = argv[2]; const char *mode = argv[3]; verbose = getenv("V") != NULL;
    fd = socket(AF_UNIX, SOCK_STREAM, 0); if (connect(fd, (void *)&a, sizeof a)) { perror("connect"); return 1; }
    struct drv_ops o = {NULL, tx, asset, lg, st, pr, sc, ipf, ip6f, pk}; struct drv_opts oo = {.ipv6 = 1}; drv_set_opts(&oo); pthread_t t;
    drv_start(&o, 0); pthread_create(&t, NULL, rx, NULL);
    if (!strcmp(mode, "mudo")) { CHECK(wait_state(0, 9000) && code == E_NO_ANSWER, "un chip que no contesta se reporta"); drv_stop(true); return fail; }
    CHECK(wait_state(ST_READY, 20000), "el chip arranca");
    if (!strcmp(mode, "presenta")) {        /* como se presenta en cada red: oculta, con otra MAC, con otra direccion y con una fija */
        static char inf_[4096]; uint32_t g = inet_addr("192.168.50.1"); struct drv_red r = {.nombre = "mi telefono"}; drv_set_red(&r);
        drv_connect((const uint8_t *)"Escondida", 9, "noestoyaqui", false); CHECK(wait_state(ST_ONLINE, 15000), "entra a una red oculta"); usleep(1000000); uint32_t una = ip.ip; ping(g); usleep(300000); CHECK(pongs == 1 && una == inet_addr("192.168.50.23"), "y pasa datos por ella"); drv_disconnect(); wait_state(ST_READY, 5000);
        memcpy(r.mac, "\x02\xab\xcd\x01\x02\x03", 6); memcpy(r.id, "\x02\xab\xcd\x01\x02\x03", 6); drv_set_red(&r); pongs = 0; state = -1;
        drv_connect((const uint8_t *)"Casa Lalo", 9, "secreto123", false); CHECK(wait_state(ST_ONLINE, 15000), "entra con otra MAC"); usleep(1000000); ping(g); usleep(300000); CHECK(pongs == 1, "y pasa datos con ella"); drv_info(inf_, sizeof inf_); CHECK(strstr(inf_, "02:ab:cd:01:02:03") != NULL, "es la que se pidio");
        memcpy(r.id, "\x12\x55\x01\x02\x03\x04", 6); drv_set_red(&r); pongs = 0; drv_rejoin(); usleep(500000); CHECK(wait_state(ST_ONLINE, 15000), "vuelve a entrar para cambiar de direccion"); usleep(1200000); ping(g); usleep(300000); CHECK(ip.ip != una && pongs == 1, "el router le da otra direccion");
        r.fija = (struct drv_ip){inet_addr("192.168.50.60"), g, inet_addr("1.1.1.1"), 0, 24, 1500}; drv_set_red(&r); pongs = 0; drv_rejoin(); usleep(500000); CHECK(wait_state(ST_ONLINE, 15000), "entra con una direccion fija"); usleep(1200000); ping(g); usleep(300000); drv_info(inf_, sizeof inf_); CHECK(ip.ip == r.fija.ip && pongs == 1 && strstr(inf_, "ip_fija=1") && strstr(inf_, "ip_repetida=0"), "y pasa datos con ella");
        r.fija.ip = inet_addr("192.168.50.77"); drv_set_red(&r); drv_rejoin(); usleep(500000); wait_state(ST_ONLINE, 15000); usleep(700000); drv_info(inf_, sizeof inf_); CHECK(strstr(inf_, "ip_repetida=1") != NULL, "avisa si otro aparato ya tiene esa direccion");
        memset(&r, 0, sizeof r); drv_set_red(&r); drv_rejoin(); usleep(500000); wait_state(ST_ONLINE, 15000); usleep(1200000); pongs = 0; ping(g); usleep(300000); CHECK(pongs == 1 && ip.ip == una, "y regresa a la de fabrica"); drv_stop(true); return fail;
    }
    if (!strcmp(mode, "trabado")) {
        drv_connect((const uint8_t *)"Casa Lalo", 9, "secreto123", true); CHECK(wait_state(ST_ONLINE, 15000), "se conecta");
        ping(inet_addr("10.99.0.4")); CHECK(wait_state(ST_OFF, 40000) && code == E_STUCK, "nota que el chip se trabo y pide reiniciarlo"); drv_stop(true); usleep(200000); shutdown(fd, SHUT_RDWR); return fail;
    }
    if (!strcmp(mode, "examen")) {
        static char t[20000]; FILE *no = fopen("/tmp/examen_traba", "w"); if (no) fclose(no); drv_examen(0xffff); CHECK(wait_state(ST_OFF, 20000) && code == E_STUCK, "si una pregunta traba al chip, se reinicia"); remove("/tmp/examen_traba");
        drv_examen_dice(t, sizeof t); printf("%s", t); CHECK(strstr(t, "va=0\n") && strstr(t, "p|filtro|5|") && strstr(t, "p|enlace|3|") && strstr(t, "p|fabrica|1|"), "y dice cual fue"); drv_stop(true); usleep(200000); shutdown(fd, SHUT_RDWR); return fail;
    }
    drv_scan();
    for (int i = 0; i < 500 && !scans; i++) usleep(10000);
    CHECK(scans == 1 && wait_state(ST_READY, 1000), "encuentra redes");
    if (!strcmp(mode, "normal")) {
        drv_connect((const uint8_t *)"Casa Lalo", 9, "contrasena mala", false); CHECK(wait_state(ST_AUTH, 5000), "empieza el saludo"); CHECK(wait_state(ST_READY, 15000) && code == E_BAD_PASSWORD, "avisa si la contrasena esta mal");
        drv_connect((const uint8_t *)"Solo WPA3", 9, "clave equivocada", false); usleep(200000); CHECK(wait_state(ST_READY, 15000) && code == E_BAD_PASSWORD, "WPA3: avisa si la contrasena esta mal");
        drv_connect((const uint8_t *)"Solo WPA3", 9, "secreto de lalo", false); CHECK(wait_state(ST_ONLINE, 15000), "WPA3: entra con SAE y PMF"); usleep(1000000); ping(ip.gw); usleep(200000); CHECK(pongs == 1, "WPA3: pasa trafico"); pongs = 0; drv_disconnect(); wait_state(ST_READY, 5000); state = -1; usleep(200000);
        drv_connect((const uint8_t *)"Solo H2E", 8, "12345678", false); usleep(300000); CHECK(wait_state(ST_READY, 6000) && code == E_UNSUPPORTED_SEC, "avisa si la red pide algo que no maneja");
        drv_connect((const uint8_t *)"No existe", 9, "12345678", false); usleep(100000); CHECK(wait_state(ST_READY, 6000) && code == E_NOT_FOUND, "avisa si la red no existe");
        drv_connect((const uint8_t *)"Casa Lalo", 9, "secreto123", false); CHECK(wait_state(ST_ONLINE, 15000), "se conecta con WPA2 y DHCP");
        usleep(1000000); uint32_t gw = ip.gw, far = inet_addr("8.8.8.8"); for (int i = 0; i < 20; i++) { ping(i & 1 ? gw : far); usleep(5000); }
        usleep(300000); CHECK(pongs == 20 && !bad, "responde el ping (20 de 20)");
        CHECK(ip6.prefix == 64 && ip6.n_dns == 1 && ip6.mtu == 1480 && ip6.addr[0] == 0x20, "IPv6: toma direccion, DNS y MTU del router");
        { uint8_t q[104] = {0x60, [5] = 64, [6] = 58, [7] = 64}; struct drv_ip6 k = ip6; memcpy(q + 8, k.addr, 16); memcpy(q + 24, k.dns[0], 16); q[24] = 0x26; q[40] = 128; for (int i = 0; i < 10; i++) { drv_send_ip(q, 104); usleep(20000); } memcpy(q + 24, k.addr, 8); memset(q + 32, 0, 8); q[39] = 0x77; for (int i = 0; i < 5; i++) { drv_send_ip(q, 104); usleep(60000); } usleep(200000); printf("  pongs6=%d\n", pongs6); CHECK(pongs6 >= 13, "IPv6: ping hacia afuera y a un vecino"); }
        { static char t[2048]; drv_info(t, sizeof t); CHECK(strstr(t, "ancho_router=40\npuede40") || strstr(t, "puede40=1\nno_tolera40=0\ncede20=1\n"), "sabe si el router puede dar 40 MHz"); int antes = scans; drv_peek(); usleep(700000); drv_info(t, sizeof t); CHECK(scans == antes && state == ST_ONLINE && strstr(t, "puede40=1\n"), "vuelve a leer lo que anuncia el router sin salirse"); }
        uint32_t peer = inet_addr("192.168.50.77"); ping(peer); usleep(100000); ping(peer); usleep(200000); CHECK(pongs == 21, "encuentra por ARP a otro equipo de la red");
        ping(inet_addr("10.99.0.1")); for (int i = 0; i < 800 && bulk < 3000; i++) usleep(10000);
        printf("  recibidos %d, fuera de orden o danados %d\n", bulk, bad); CHECK(bulk == 3000 && !bad, "3000 paquetes revueltos y agrupados llegan en orden");
        struct drv_stats q; drv_get_stats(&q); printf("  enlace WiFi %d, %d MHz, %d Mbps\n", q.gen, q.width, q.mbps); CHECK(q.gen == 6 && q.width == 40 && q.mbps == 286, "lee la velocidad WiFi 6 del enlace");
        { static char t[40000]; drv_watch_link(true); usleep(2600000); drv_info(t, 2048); printf("%s", t);
          CHECK(strstr(t, "tx_mbps=286\n") && strstr(t, "ocupado=34\n") && strstr(t, "temperatura=47\n") && strstr(t, "rx_mcs=11\n") && strstr(t, "equipos=3\n") && strstr(t, "prioridad=1\n") && strstr(t, "ancho_router=40\n") && strstr(t, "router_s=259"), "da la informacion completa del enlace");
          drv_examen(0xffff); for (int i = 0; i < 1500; i++) { usleep(10000); drv_examen_dice(t, sizeof t); if (strstr(t, "van=16\n")) break; } printf("%s", t);
          CHECK(strstr(t, "va=0\nvan=16\n") && strstr(t, "p|firmware|1|") && strstr(t, "p|tasas|1|200|") && strstr(t, "p|contadores|2|0|") && strstr(t, "p|fabrica|1|16|") && strstr(t, "000102030405060708090a0b0c0d0e0f\n") && strstr(t, "p|filtro|2|"), "examen: dice que contesta y que no");
          drv_mira_enlace(true); { int m = bad; for (int i = 0; i < 20; i++) { grande(gw); usleep(100000); } bad = m; } drv_enlace_dice(t, sizeof t); printf("%s", t); drv_mira_enlace(false); CHECK(strstr(t, "t|6|40|286|200|180|88\n") && strstr(t, "r|6|40|286|") && strstr(t, "muestras=1\nmal=0\n") && state == ST_ONLINE, "enlace en vivo: cuenta por velocidad y no repite la misma muestra");
          FILE *viejo = fopen("/tmp/firmware_viejo", "w"); if (viejo) fclose(viejo); usleep(6500000); drv_info(t, 2048); remove("/tmp/firmware_viejo"); CHECK(strstr(t, "sin_temperatura=1\n") && strstr(t, "ocupado=-1\n") && !strstr(t, "tx_confirmados") && strstr(t, "tx_mbps=286\n") && state == ST_ONLINE, "un firmware que contesta corto no inventa datos");
          pongs = 0; ping(gw); usleep(300000); CHECK(pongs == 1 && state == ST_ONLINE, "y el examen no suelta la conexion");
          drv_find_hosts(t, sizeof t); printf("%s", t); CHECK(strstr(t, "192.168.50.1|0a:0b:0c:0d:0e:0f\n") && strstr(t, "192.168.50.77|0a:0b:0c:0d:0e:77\n"), "encuentra los equipos de la red");
          struct drv_opts q2 = {.priority = 1, .power_save = 1}; drv_set_opts(&q2); pongs = 0; ping(gw); usleep(300000); CHECK(pongs == 1, "los paquetes con prioridad tambien llegan"); q2.priority = q2.power_save = 0; drv_set_opts(&q2); }
        { static char t[4096]; int m = bad; ping(inet_addr("10.99.0.6")); usleep(200000); for (int i = 0; i < 100; i++) { grande(gw); usleep(100000); }
          drv_peek(); usleep(900000); drv_info(t, sizeof t); CHECK(strstr(t, "en40=0\n") && strstr(t, "ancho_router=20\n"), "nota que el router se bajo a 20 MHz");
          for (int i = 0; i < 160; i++) { ping(gw); usleep(100000); } drv_info(t, sizeof t); CHECK(!strstr(t, "en40="), "sin paquetes grandes no afirma en que ancho va"); bad = m; ping(inet_addr("10.99.0.7")); usleep(300000); }
        ping(inet_addr("10.99.0.2")); usleep(600000); pongs = 0; ping(gw); usleep(200000); CHECK(pongs == 1 && state == ST_ONLINE, "aguanta el cambio de llave de grupo");
        ping(inet_addr("10.99.0.3")); CHECK(wait_state(ST_LOST, 3000), "nota cuando el router lo saca"); CHECK(wait_state(ST_ONLINE, 20000), "se reconecta solo");
        { uint8_t u[40] = {0x45, [9] = 17, [22] = 0x23, 0x28}; bool g = is_urgent(u, 40); u[22] = 1; u[23] = 0xbb; CHECK(g && !is_urgent(u, 40), "distingue un juego de una descarga"); }
        CHECK(acks_ok(), "quita solo los acuses TCP que sobran");
        usleep(500000); ping(inet_addr("10.99.0.5")); CHECK(wait_state(ST_LOST, 20000), "nota que el router dejo de contestar sin avisar"); CHECK(wait_state(ST_ONLINE, 20000), "y vuelve a entrar solo");
        drv_disconnect(); CHECK(wait_state(ST_READY, 5000) && code == E_BY_USER, "se desconecta al pedirlo");
        { /* una copia abierta con el mismo nombre, y ademas fijada: no se entra a ella ni se queda sin red */
          struct drv_opts q = {.ipv6 = 1, .bssid = {0xde, 0xad, 0xbe, 0, 0, 1}}; drv_connect((const uint8_t *)"Casa Lalo", 9, "secreto123", false); wait_state(ST_ONLINE, 15000); ping(inet_addr("10.99.0.8")); usleep(200000); drv_scan(); usleep(1500000); drv_set_opts(&q); drv_disconnect(); wait_state(ST_READY, 5000); drv_connect((const uint8_t *)"Casa Lalo", 9, "secreto123", false);
          static char i[4096]; bool on = wait_state(ST_ONLINE, 15000); drv_info(i, sizeof i); CHECK(on && strstr(i, "bssid=aa:bb:cc:00:00:01"), "no cae en una red falsa abierta"); memset(q.bssid, 0, 6); drv_set_opts(&q); drv_disconnect(); wait_state(ST_READY, 5000); }
        drv_connect((const uint8_t *)"Cafe Abierto", 12, "", false); CHECK(wait_state(ST_ONLINE, 10000), "se conecta a una red abierta");
        struct drv_stats s; drv_get_stats(&s); CHECK(s.freq == 2462, "reporta el canal");
    }
    if (!strcmp(mode, "normal") || !strcmp(mode, "arranque")) {
        struct drv_ap_opts sola = {2462, inet_addr("10.41.7.1"), false, false}; drv_ap((const uint8_t *)"Lalo Repetidor", 14, "clave del repetidor", &sola, afuera); CHECK(wait_state(ST_AP, 6000), "crea su propia red");
        static char t[4000]; for (int i = 0; i < 300 && !strstr(t, "7461626c") && !(strstr(t, "546162") && strstr(t, "74656c65") && dns_ap); i++) { usleep(100000); ap_lista(t, sizeof t); } printf("%s", t);
        CHECK(strstr(t, "5a:11:22:33:44:01|10.41.7.") && strstr(t, "5461626c6574206465204c616c6f") && strstr(t, "5a:11:22:33:44:02|") && !strstr(t, "44:09"), "entran los que saben la clave y dice quienes son"); CHECK(dns_ap == 1, "lo de afuera sale por el telefono");
        for (int i = 0; i < 60; i++) { usleep(100000); ap_lista(t, sizeof t); } CHECK(strstr(t, "|-67|1|") || strstr(t, "|-66|1|"), "mide la senal de cada aparato");
        uint8_t m[6] = {0x5a, 0x11, 0x22, 0x33, 0x44, 1}; ap_bloqueados("5a:11:22:33:44:01"); drv_ap_saca(m); usleep(300000); ap_lista(t, sizeof t); CHECK(!strstr(t, "44:01"), "saca a un colado");
        drv_disconnect(); CHECK(wait_state(ST_READY, 5000) && code == E_BY_USER, "apaga su red"); drv_connect((const uint8_t *)"Casa Lalo", 9, "secreto123", false); CHECK(wait_state(ST_ONLINE, 15000), "y vuelve a ser cliente");
        /* recibe y reparte a la vez */
        ap_bloqueados(""); nat_limpia(); struct drv_ap_opts dos = {0, inet_addr("10.41.7.1"), false, true}; drv_ap((const uint8_t *)"Lalo Repetidor", 14, "clave del repetidor", &dos, por_adaptador);
        for (int i = 0; i < 350 && !nat_viene; i++) usleep(100000); usleep(1500000);
        ap_lista(t, sizeof t); printf("%s  van %d, vienen %d\n", t, nat_va, nat_viene); CHECK(drv_ap_como() == 2 && state == ST_ONLINE, "recibe y reparte a la vez, sin soltar la red"); CHECK(nat_viene > 0 && strstr(t, "44:01") && strstr(t, "44:02"), "los aparatos salen por el adaptador");
        pongs = bad = 0; for (int i = 0; i < 20; i++) { ping(ip.gw); usleep(20000); } usleep(300000); CHECK(pongs == 20 && !bad, "y el telefono sigue navegando igual");
        ping(inet_addr("10.99.0.3")); CHECK(wait_state(ST_LOST, 3000) && drv_ap_como() == 2, "si el router lo saca, su red sigue en pie"); CHECK(wait_state(ST_ONLINE, 20000), "y el se reconecta");
        ap_topes("5a:11:22:33:44:02 0 1 999990\n"); usleep(1500000); ap_lista(t, sizeof t); { char *q = strstr(t, "44:02|"); CHECK(q && strstr(q, "|1\n"), "se le acaba lo que podia gastar"); } ap_topes("");
        drv_latido(40); int va = pongs; usleep(1000000); static char inf[4096]; drv_info(inf, sizeof inf); CHECK(pongs == va && !bad && strstr(inf, "latido=40"), "los latidos no llegan a las apps"); drv_latido(0);
        drv_ap_fin(); usleep(500000); pongs = 0; ping(ip.gw); usleep(200000); CHECK(drv_ap_como() == 0 && state == ST_ONLINE && pongs == 1, "deja de repartir y la conexion sigue");
        FILE *no = fopen("/tmp/sin_junto", "w"); if (no) fclose(no); drv_ap((const uint8_t *)"Lalo Repetidor", 14, "clave del repetidor", &dos, por_adaptador); usleep(700000); remove("/tmp/sin_junto"); CHECK(drv_ap_como() == -1 && state == ST_ONLINE, "si el chip no quiere, avisa y no pierde la red");
    }
    drv_stop(true); usleep(200000); shutdown(fd, SHUT_RDWR); printf(fail ? "%d FALLAS\n" : "TODO BIEN\n", fail); return fail;
}
