/* Nombres de la casa, memoria de nombres, mal internet, captura y a cual VPN va cada app */
#include "../app/src/main/cpp/filtro.h"
#include "../app/src/main/cpp/casa.h"
#include "../app/src/main/cpp/mal.h"
#include "../app/src/main/cpp/wg.h"
#include <arpa/inet.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
static int fail; static uint8_t p[2048], r[FILTRO_RESP]; static size_t rn;
#define CHECK(c, m) do { if (c) printf("BIEN  %s\n", m); else { printf("FALLA %s\n", m); fail++; } } while (0)
static unsigned r16(const uint8_t *q) { return (unsigned)q[0] << 8 | q[1]; }
static void w16(uint8_t *q, unsigned v) { q[0] = (uint8_t)(v >> 8); q[1] = (uint8_t)v; }
static unsigned suma(uint32_t s, const uint8_t *q, size_t n) { for (size_t i = 0; i + 1 < n; i += 2) s += r16(q + i); if (n & 1) s += (uint32_t)q[n - 1] << 8; while (s >> 16) s = (s & 0xffff) + (s >> 16); return s; }
static bool sano(const uint8_t *q) { size_t n = r16(q + 2), h = (size_t)(q[0] & 15) * 4; return suma(0, q, h) == 0xffff && suma((uint32_t)(q[9] + n - h), q + 12, 8 + (n - h)) == 0xffff; }
static size_t ip(int pr, const char *s, const char *d, unsigned a, unsigned b, const void *x, size_t n) {
    size_t h = pr == 6 ? 40 : 28, t = h + n; memset(p, 0, h); p[0] = 0x45; w16(p + 2, (unsigned)t); p[8] = 64; p[9] = (uint8_t)pr; inet_pton(AF_INET, s, p + 12); inet_pton(AF_INET, d, p + 16); w16(p + 10, 0xffff & ~suma(0, p, 20));
    w16(p + 20, a); w16(p + 22, b); if (pr == 6) { p[32] = 0x50; p[33] = n ? 0x18 : 2; } else w16(p + 24, (unsigned)(8 + n)); if (n) memcpy(p + h, x, n); w16(p + (pr == 6 ? 36 : 26), 0xffff & ~suma((uint32_t)(pr + t - 20), p + 12, t - 12)); return t;
}
static size_t pregunta(uint8_t *d, const char *s, unsigned id) { memset(d, 0, 12); w16(d, id); d[2] = 1; d[5] = 1; size_t k = 12; while (*s) { const char *f = strchr(s, '.'); size_t l = f ? (size_t)(f - s) : strlen(s); d[k++] = (uint8_t)l; memcpy(d + k, s, l); k += l; s += l + (f != NULL); } d[k++] = 0; w16(d + k, 1); w16(d + k + 2, 1); return k + 4; }
static int dueno(int pr, int l, const uint8_t *s, int sp, const uint8_t *d, int dp) { return sp < 20000 ? 10000 + sp : 10000 + sp / 1000 * 1000; }
static int salieron, entraron; static int64_t t_entra; static uint8_t ult[4]; static bool orden = true;
static int64_t ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000LL + t.tv_nsec / 1000000; }
static void sale_(const uint8_t *q, size_t n) { __atomic_add_fetch(&salieron, 1, __ATOMIC_SEQ_CST); }
static void entra_(const uint8_t *q, size_t n) { unsigned v = r16(q + 28); static unsigned a; if (entraron && v < a) orden = false; a = v; t_entra = ms(); __atomic_add_fetch(&entraron, 1, __ATOMIC_SEQ_CST); }
int main(void) {
    struct filtro_opts o = {.uid_propio = 77}; filtro_iniciar(dueno); filtro_opciones(&o); uint8_t d[600]; size_t k, n;
    casa_nombres("nube.casa|192.168.50.9|8080\nmc.casa|192.168.50.10|0\nyo.casa|127.0.0.1|0\n");
    k = pregunta(d, "nube.casa", 7); n = ip(17, "192.168.50.23", "8.8.8.8", 5353, 53, d, k); CHECK(!filtro_sale(p, n, r, &rn) && rn && sano(r) && !memcmp(r + rn - 4, "\xc6\x12\x35\x01", 4), "nube.casa se contesta aqui mismo, sin listas");
    k = pregunta(d, "YO.casa", 7); n = ip(17, "192.168.50.23", "8.8.8.8", 5353, 53, d, k); CHECK(!filtro_sale(p, n, r, &rn) && !memcmp(r + rn - 4, "\x7f\0\0\1", 4), "yo.casa es este telefono"); k = pregunta(d, "otra.casa", 7); n = ip(17, "192.168.50.23", "8.8.8.8", 5353, 53, d, k); CHECK(filtro_sale(p, n, r, &rn) && !rn, "y los demas salen a internet");
    n = ip(6, "192.168.50.23", "198.18.53.1", 40000, 80, "GET", 3); CHECK(casa_sale(p, n) && !memcmp(p + 16, "\xc0\xa8\x32\x09", 4) && r16(p + 22) == 8080 && sano(p), "lo que va al 80 llega a su puerto");
    n = ip(6, "192.168.50.9", "192.168.50.23", 8080, 40000, "200", 3); casa_entra(p, n); CHECK(!memcmp(p + 12, "\xc6\x12\x35\x01", 4) && r16(p + 20) == 80 && sano(p), "y regresa como si fuera ese nombre"); n = ip(6, "192.168.50.9", "192.168.50.23", 8080, 40001, "200", 3); casa_entra(p, n); CHECK(p[12] == 192 && r16(p + 20) == 8080, "a lo demas no se le toca");
    n = ip(17, "192.168.50.23", "198.18.53.2", 40002, 19132, "mc", 2); CHECK(casa_sale(p, n) && p[19] == 10 && r16(p + 22) == 19132 && sano(p), "sin puerto puesto, se respeta el de la app");
    /* memoria de nombres */
    filtro_recuerda(true); k = pregunta(d, "pagina.mx", 1); n = ip(17, "192.168.50.23", "8.8.8.8", 5400, 53, d, k); CHECK(filtro_sale(p, n, r, &rn) && !rn, "la primera vez se pregunta");
    static const uint8_t rr[] = {0xc0, 12, 0, 1, 0, 1, 0, 0, 0, 1, 0, 4, 20, 0, 0, 44}; d[2] = 0x81; d[3] = 0x80; d[7] = 1; memcpy(d + k, rr, 16); n = ip(17, "8.8.8.8", "192.168.50.23", 53, 5400, d, k + 16); CHECK(filtro_entra(p, n), "la respuesta pasa");
    uint8_t q[600]; k = pregunta(q, "Pagina.MX", 99); n = ip(17, "192.168.50.23", "8.8.8.8", 5401, 53, q, k); bool pasa = filtro_sale(p, n, r, &rn); CHECK(!pasa && rn == 28 + k + 16 && sano(r) && r16(r + 28) == 99 && !memcmp(r + 28 + 13, "Pagina", 6) && !memcmp(r + rn - 4, rr + 12, 4), "la segunda se contesta de memoria, con las letras como las pidio");
    sleep(2); k = pregunta(q, "pagina.mx", 100); n = ip(17, "192.168.50.23", "8.8.8.8", 5402, 53, q, k); CHECK(filtro_sale(p, n, r, &rn) && rn, "ya vencida se contesta igual, y se vuelve a preguntar"); w16(d, 100); n = ip(17, "8.8.8.8", "192.168.50.23", 53, 5402, d, k + 16); CHECK(!filtro_entra(p, n), "y esa respuesta ya no le llega a la app"); int64_t v[6]; filtro_memoria(v); CHECK(v[1] == 2 && v[2] == 1, "lleva la cuenta");
    filtro_olvida(); n = ip(17, "192.168.50.23", "8.8.8.8", 5403, 53, q, k); CHECK(filtro_sale(p, n, r, &rn) && !rn, "al cambiar de red se olvida"); filtro_recuerda(false);
    /* a cual VPN va cada app */
    { int u[] = {10050, 10060}, t[] = {2, -1}; filtro_desvia(u, t, 2); int m[] = {10070}; filtro_malos(m, 1); struct filtro_ruta x; n = ip(6, "192.168.50.23", "20.0.0.1", 50, 443, "", 0); filtro_sale(p, n, r, &rn); CHECK(filtro_ruta(p, n, false, &x) && x.uid == 10050 && x.tunel == 2 && !x.mal, "cada app sabe su VPN");
      n = ip(17, "192.168.50.23", "8.8.8.8", 60, 53, q, k); filtro_sale(p, n, r, &rn); CHECK(filtro_ruta(p, n, false, &x) && x.tunel == -1, "tambien sus preguntas de nombres"); n = ip(6, "192.168.50.23", "20.0.0.1", 70, 443, "", 0); filtro_sale(p, n, r, &rn); n = ip(6, "20.0.0.1", "192.168.50.23", 443, 70, "x", 1); CHECK(filtro_ruta(p, n, true, &x) && x.mal && !x.tunel, "y de regreso"); filtro_desvia(u, t, 0); filtro_malos(m, 0); }
    { n = ip(6, "192.168.50.23", "20.0.0.3", 80, 80, "GET / HTTP/1.1\r\nHost: una.pagina.sin.cifrar.mx\r\n\r\n", 50); filtro_sale(p, n, r, &rn); char b[500]; filtro_destinos(10080, b, sizeof b); printf("  %s", b); CHECK(strstr(b, "20.0.0.3|90|0|0|0|90|20.0.0.3\n") != NULL, "dice cuanto salio sin cifrar"); }
    /* mal internet */
    { struct mal_conf c = {.retraso = 200}; mal_poner(&c, sale_, entra_); int64_t t = ms(); uint8_t b[2] = {0, 0}; for (int i = 0; i < 50; i++) { w16(b, (unsigned)i); n = ip(17, "20.0.0.1", "192.168.50.23", 9, 90, b, 2); mal_toma(p, n, true); } usleep(60000); CHECK(!entraron, "el retraso detiene los paquetes"); usleep(80000); printf("  llegaron %d a los %lld ms\n", entraron, (long long)(t_entra - t)); CHECK(entraron == 50 && orden && t_entra - t >= 99 && t_entra - t < 130, "y los entrega a su tiempo y en orden"); }
    { struct mal_conf c = {.pierde = 300, .brinco = 60}; mal_poner(&c, sale_, entra_); int a = salieron; for (int i = 0; i < 2000; i++) { n = ip(17, "192.168.50.23", "20.0.0.1", 90, 9, "a", 1); mal_toma(p, n, false); if (i % 100 == 0) usleep(5000); } usleep(150000); printf("  con 30%% de pérdida pasaron %d de 2000\n", salieron - a); CHECK(salieron - a > 1300 && salieron - a < 1500, "pierde lo que se le pide"); }
    { struct mal_conf c = {.baja = 1000}; static uint8_t x[1400]; mal_poner(&c, sale_, entra_); int a = entraron; int64_t t = ms(); while (ms() - t < 1500) { n = ip(17, "20.0.0.1", "192.168.50.23", 9, 90, x, 1400); mal_toma(p, n, true); usleep(2000); } int kb = (entraron - a) * 1428 * 8 / 1500; printf("  a 1000 kbps pasaron %d kbps\n", kb); CHECK(kb > 850 && kb < 1150, "y va a la velocidad escogida"); mal_poner(NULL, NULL, NULL); usleep(50000); mal_cuentas(v); CHECK(v[2] == 0 && !mal_hay(), "al quitarlo entrega lo que tenia"); }
    /* captura */
    { char f[] = "/tmp/capXXXXXX"; int h = mkstemp(f); cap_poner(h, 10050, 1 << 20); for (int i = 0; i < 100; i++) { n = ip(17, "192.168.50.23", "20.0.0.1", 90, 9, "hola", 4); cap_guarda(p, n); } CHECK(cap_de() == 10050, "captura una app"); cap_poner(-1, 0, 0); FILE *g = fopen(f, "rb"); uint8_t b[100]; size_t m = fread(b, 1, 72, g); fseek(g, 0, SEEK_END); long l = ftell(g); fclose(g); unlink(f); uint32_t w[6]; memcpy(w, b, 24); uint32_t z; memcpy(&z, b + 32, 4); CHECK(m == 72 && w[0] == 0xa1b2c3d4 && w[5] == 101 && z == 32 && l == 24 + 100 * 48 && cap_de() == CAP_NADIE, "y el archivo es como lo espera Wireshark"); }
    printf(fail ? "%d FALLAS\n" : "TODO BIEN\n", fail); return !!fail;
}
