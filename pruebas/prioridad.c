/* Prioridad de un aparato en la red propia: los demas ceden solo mientras el escogido la usa.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "../app/src/main/cpp/ap.c"
static int64_t reloj = 100000; static int64_t hora(void) { return reloj; }
static int fail;
#define CHECK(c, what) do { int ok_ = (c); printf("%s %s\n", ok_ ? "BIEN " : "FALLA", what); if (!ok_) fail++; } while (0)
static const u8 JUEGO[6] = {2, 0, 0, 0, 0, 1}, TELE[6] = {2, 0, 0, 0, 0, 2}, LAP[6] = {2, 0, 0, 0, 0, 3};
/* Mbps que le tocan a la tele pidiendo 40 durante "s" segundos; el escogido manda "pps" paquetes chicos por segundo */
static double corre(int s, int pps, double *lap) {
    uint64_t b = 0, l = 0; for (int ms = 0; ms < s * 1000; ms++) { reloj++; if (pps && ms % (1000 / pps) == 0) pasa(JUEGO, ms & 1, 90); for (int k = 0; k < 3; k++) if (pasa(TELE, 0, 1500)) b += 1500; if (lap && pasa(LAP, 0, 1500)) l += 1500; }
    if (lap) *lap = (double)l * 8 / 1000 / 1000 / s;
    return (double)b * 8 / 1000 / 1000 / s;
}
int main(void) {
    e.ahora = hora; on = true; double x = corre(2, 60, NULL); CHECK(x > 35, "sin prioridad nadie cede"); CHECK(!ap_cediendo(), "y no dice que ceden");
    ap_prioridad(JUEGO, 4000); x = corre(3, 0, NULL); CHECK(x > 35, "si el escogido no usa la red, tampoco");
    corre(1, 60, NULL); double l; x = corre(5, 60, &l); printf("      tele %.2f Mbps y laptop %.2f, tope 4\n", x, l); CHECK(ap_cediendo() && x + l > 3.4 && x + l < 4.4, "mientras juega, los demas se reparten el resto");
    int van = 0; for (int i = 0; i < 400; i++) { reloj++; pasa(JUEGO, 0, 90); van += pasa(TELE, 1, 60); for (int k = 0; k < 9; k++) pasa(TELE, 1, 1500); } CHECK(van == 400, "los paquetes chicos de los demas pasan siempre");
    reloj += 4000; CHECK(!ap_cediendo(), "a los tres segundos de que para, dejan de ceder"); x = corre(2, 0, NULL); CHECK(x > 35, "y vuelve toda la velocidad");
    x = corre(5, 2, NULL); CHECK(x > 35, "dos paquetes por segundo no cuentan como usarla");
    corre(1, 60, NULL); ap_prioridad(JUEGO, 9000); CHECK(ap_cediendo(), "cambiar cuanto se deja no interrumpe"); ap_prioridad(NULL, 0); x = corre(2, 60, NULL); CHECK(x > 35 && !ap_cediendo(), "al quitarla todos iguales");
    ap_topes("02:00:00:00:00:02 2000 0 0\n"); ap_prioridad(JUEGO, 9000); corre(1, 60, NULL); x = corre(5, 60, NULL); CHECK(x < 2.3, "el tope propio de cada quien sigue valiendo"); return fail;
}
