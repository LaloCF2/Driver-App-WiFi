/* Pruebas del traductor de direcciones, con las sumas revisadas por un camino aparte.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "../app/src/main/cpp/nat.h"
#include <arpa/inet.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static int fail;
#define CHECK(c, what) do { int ok_ = (c); printf("%s %s\n", ok_ ? "BIEN " : "FALLA", what); if (!ok_) fail++; } while (0)
static void w16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }
static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static uint32_t junta(uint32_t s, const uint8_t *p, size_t n) { for (size_t i = 0; i + 1 < n; i += 2) s += r16(p + i); if (n & 1) s += (uint32_t)p[n - 1] << 8; return s; }
static unsigned cierra(uint32_t s) { while (s >> 16) s = (s & 0xffff) + (s >> 16); return s; }
static unsigned l4(const uint8_t *p, size_t n) { size_t h = (size_t)(p[0] & 15) * 4; return p[9] == 1 ? cierra(junta(0, p + h, n - h)) : cierra(junta(junta((uint32_t)(p[9] + n - h), p + 12, 8), p + h, n - h)); }
static bool sano(const uint8_t *p, size_t n) { return cierra(junta(0, p, (size_t)(p[0] & 15) * 4)) == 0xffff && l4(p, n) == 0xffff; }
static size_t arma(uint8_t *p, int pr, const char *a, const char *b, unsigned sp, unsigned dp, size_t carga, int fl) {
    static const uint8_t mss[8] = {1, 2, 4, 5, 0xb4, 1, 0, 0}; size_t op = pr == 6 && fl & 2 ? 8 : 0, h = pr == 6 ? 20 + op : 8, n = 20 + h + carga; memset(p, 0, n); p[0] = 0x45; w16(p + 2, (unsigned)n); p[8] = 64; p[9] = (uint8_t)pr; uint32_t x = inet_addr(a), y = inet_addr(b); memcpy(p + 12, &x, 4); memcpy(p + 16, &y, 4);
    for (size_t i = 0; i < carga; i++) p[20 + h + i] = (uint8_t)rand();
    uint8_t *q = p + 20; if (pr == 1) { q[0] = (uint8_t)fl; w16(q + 4, sp); w16(q + 6, dp); } else { w16(q, sp); w16(q + 2, dp); } if (pr == 17) w16(q + 4, (unsigned)(8 + carga)); if (pr == 6) { q[12] = (uint8_t)(h / 4 << 4); q[13] = (uint8_t)fl; memcpy(q + 20, mss, op); }
    w16(p + 10, ~cierra(junta(0, p, 20)) & 0xffff); w16(q + (pr == 6 ? 16 : pr == 17 ? 6 : 2), ~l4(p, n) & 0xffff); return n;
}
int main(void) {
    static uint8_t p[2048], v[2048]; uint32_t yo = inet_addr("192.168.50.23"), casa = inet_addr("10.41.7.1"), dns = inet_addr("192.168.50.1"); int malos = 0;
    for (int k = 0; k < 3000; k++) {        /* ida y vuelta de miles de conexiones, con cargas pares e impares */
        static const int prs[3] = {6, 17, 1}; int pr = prs[k % 3]; char a[20], b[20]; snprintf(a, 20, "10.41.7.%d", 20 + k % 7); snprintf(b, 20, "%d.%d.9.%d", 1 + k % 200, k % 251, 1 + k % 250); unsigned sp = 1024 + (unsigned)k, dp = 443; size_t n = arma(p, pr, a, b, sp, dp, (size_t)(rand() % 1300), pr == 1 ? 8 : 16);
        if (!nat_sale(p, n, yo, casa, dns, 1500, k) || !sano(p, n) || memcmp(p + 12, &yo, 4)) { malos++; continue; }
        unsigned np = pr == 1 ? r16(p + 24) : r16(p + 20); n = arma(v, pr, b, "192.168.50.23", pr == 1 ? np : dp, pr == 1 ? 443 : np, (size_t)(rand() % 1300), pr == 1 ? 0 : 16); uint32_t suyo = inet_addr(a);
        if (!nat_entra(v, n, k) || !sano(v, n) || memcmp(v + 16, &suyo, 4) || (pr == 1 ? r16(v + 24) : r16(v + 22)) != sp) malos++;
    }
    CHECK(!malos, "3000 conexiones van y vienen con sus sumas bien");
    size_t n = arma(p, 17, "10.41.7.20", "10.41.7.1", 5353, 53, 31, 0); bool ok = nat_sale(p, n, yo, casa, dns, 1500, 5000) && sano(p, n) && !memcmp(p + 16, &dns, 4); unsigned np = r16(p + 20); n = arma(v, 17, "192.168.50.1", "192.168.50.23", 53, np, 77, 0); CHECK(ok && nat_entra(v, n, 5001) && sano(v, n) && !memcmp(v + 12, &casa, 4) && r16(v + 22) == 5353, "los nombres se preguntan al router y la respuesta parece nuestra");
    n = arma(p, 6, "10.41.7.20", "1.2.3.4", 4000, 443, 0, 2); ok = nat_sale(p, n, yo, casa, dns, 1400, 5002) && sano(p, n) && r16(p + 43) == 1360; CHECK(ok, "ajusta el tamano de los pedazos, aunque venga en lugar impar");
    n = arma(p, 17, "10.41.7.21", "1.2.3.4", 4001, 443, 40, 0); nat_sale(p, n, yo, casa, dns, 1400, 5003); uint8_t m[100]; size_t k = arma(m, 1, "9.9.9.9", "192.168.50.23", 0, 1400, 28, 3); memcpy(m + 28, p, 28); m[22] = m[23] = 0; w16(m + 22, ~l4(m, k) & 0xffff); uint32_t suyo = inet_addr("10.41.7.21");
    CHECK(nat_entra(m, k, 5004) && sano(m, k) && !memcmp(m + 16, &suyo, 4) && !memcmp(m + 40, &suyo, 4) && r16(m + 48) == 4001 && cierra(junta(0, m + 28, 20)) == 0xffff, "los avisos de la red llegan a quien le tocan");
    n = arma(v, 6, "1.2.3.4", "192.168.50.23", 443, 45000, 10, 16); CHECK(!nat_entra(v, n, 5005), "lo del telefono no se toca");
    n = arma(p, 6, "10.41.7.20", "10.41.7.1", 4000, 80, 0, 2); CHECK(!nat_sale(p, n, yo, casa, dns, 1500, 5006), "nada mas que nombres hacia nosotros");
    for (int i = 0; i < 9000; i++) { n = arma(p, 17, "10.41.7.22", "5.6.7.8", (unsigned)(1024 + i), 500, 3, 0); if (!nat_sale(p, n, yo, casa, dns, 1500, 6000 + i)) malos++; }
    np = r16(p + 20); n = arma(v, 17, "5.6.7.8", "192.168.50.23", 500, np, 9, 0); CHECK(!malos && nat_entra(v, n, 15001) && r16(v + 22) == 1024 + 8999, "con la tabla llena se olvida lo mas viejo");
    srand(4); for (int i = 0; i < 200000; i++) { n = (size_t)(rand() % 120); for (size_t j = 0; j < n; j++) v[j] = (uint8_t)rand(); if (n > 9) { v[0] = (uint8_t)(0x40 | (4 + rand() % 6)); static const uint8_t t[3] = {1, 6, 17}; v[9] = t[rand() % 3]; v[2] = 0; v[3] = (uint8_t)n; v[6] = v[7] = 0; } if (n > 24 && i & 1) { w16(v + 22, 61010 + (unsigned)rand() % 4400); if (v[9] == 1) v[20] = (uint8_t)(i & 2 ? 3 : 0); } if (i & 4) nat_entra(v, n, 20000); else nat_sale(v, n, yo, casa, dns, 1300, 20000); }
    CHECK(1, "200 mil paquetes con basura no lo tumban"); return fail;
}
