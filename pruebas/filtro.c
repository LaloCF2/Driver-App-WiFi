/* Pruebas del filtro: anuncios, conteo por app, freno, bloqueo y corte.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "../app/src/main/cpp/filtro.h"
#include <arpa/inet.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
static int fail, preguntas_dueno;
#define CHECK(c, what) do { int ok_ = (c); printf("%s %s\n", ok_ ? "BIEN " : "FALLA", what); if (!ok_) fail++; } while (0)
static int dueno(int proto, int l, const uint8_t *s, int sp, const uint8_t *d, int dp) { (void)proto; (void)l; (void)s; (void)d; (void)dp; preguntas_dueno++; return sp >= 40000 ? sp / 1000 * 1000 : -1; }
static void w16(uint8_t *p, unsigned v) { p[0] = (uint8_t)(v >> 8); p[1] = (uint8_t)v; }
static unsigned r16(const uint8_t *p) { return (unsigned)p[0] << 8 | p[1]; }
static unsigned suma(uint32_t s, const uint8_t *p, size_t n) { for (size_t i = 0; i + 1 < n; i += 2) s += r16(p + i); if (n & 1) s += (uint32_t)p[n - 1] << 8; while (s >> 16) s = (s & 0xffff) + (s >> 16); return s; }
static uint8_t p[2048], r[FILTRO_RESP]; static size_t rn;
static size_t ip(int proto, const char *a, const char *b, int sp, int dp, size_t carga) {
    size_t h = proto == 6 ? 20 : 8, t = 20 + h + carga; memset(p, 0, t); p[0] = 0x45; w16(p + 2, (unsigned)t); p[8] = 64; p[9] = (uint8_t)proto;
    uint32_t x = inet_addr(a), y = inet_addr(b); memcpy(p + 12, &x, 4); memcpy(p + 16, &y, 4); w16(p + 20, (unsigned)sp); w16(p + 22, (unsigned)dp);
    if (proto == 6) { p[32] = 0x50; p[33] = 0x10; p[27] = 100; p[31] = 200; } else w16(p + 24, (unsigned)(8 + carga));
    return t;
}
static size_t pregunta(const char *s, int tipo) {
    size_t t = ip(17, "192.168.50.23", "192.168.50.1", 5353, 53, 12); uint8_t *q = p + 28; q[0] = 0x12; q[1] = 0x34; q[2] = 1; q[5] = 1; q[11] = 1;     /* con EDNS, como Android */
    size_t k = t; while (*s) { const char *f = strchr(s, '.'); size_t l = f ? (size_t)(f - s) : strlen(s); p[k++] = (uint8_t)l; memcpy(p + k, s, l); k += l; s += l + !!f; }
    p[k++] = 0; w16(p + k, (unsigned)tipo); w16(p + k + 2, 1); k += 4; memset(p + k, 0, 11); p[k + 2] = 41; k += 11; w16(p + 2, (unsigned)k); w16(p + 24, (unsigned)(k - 20)); return k;
}
static bool sale(size_t n) { return filtro_sale(p, n, r, &rn); }
static bool bloquea(const char *s) { return !sale(pregunta(s, 1)) && rn; }
static bool ipv4_ok(void) { return rn >= 20 && r16(r + 2) == rn && suma(0, r, 20) == 0xffff && !memcmp(r + 12, p + 16, 4) && !memcmp(r + 16, p + 12, 4); }
static int64_t *app(int uid) { static int64_t v[256 * FILTRO_CAMPOS]; int k = filtro_apps(v, 256); for (int i = 0; i < k; i++) if (v[i * FILTRO_CAMPOS] == uid) return v + i * FILTRO_CAMPOS; return NULL; }
static char *archivo(const char *n, size_t *l) { FILE *f = fopen(n, "rb"); if (!f) return NULL; fseek(f, 0, SEEK_END); *l = (size_t)ftell(f); rewind(f); char *b = malloc(*l + 1); *l = fread(b, 1, *l, f); b[*l] = 0; fclose(f); return b; }

static bool ya_va(int p) { (void)p; return true; }
static bool ninguno(int p) { (void)p; return false; }
int main(int argc, char **argv) {
    struct filtro_opts o = {true, true, false, false, 2000, 40000}; filtro_iniciar(dueno); filtro_opciones(&o);
    static const char l[] = "# nota\n0.0.0.0 0.0.0.0\n127.0.0.1 localhost\n0.0.0.0 ads.ejemplo.com # x\r\n||rastreo.net^\n||otra.net^$third-party\n/regla[0-9]/\nDoble.Com\ndoble.com\n0.0.0.0 a..b\n\nsinpunto\nfinal.mx";
    CHECK(filtro_lista(0, l, sizeof l - 1) == 5, "lee la lista en sus tres formatos");
    CHECK(bloquea("ads.ejemplo.com") && ipv4_ok() && r16(r + 20) == 53 && r16(r + 22) == 5353 && r[28] == 0x12 && r[30] == 0x81 && r[31] == 0x80 && r[35] == 1 && !r[39], "contesta el anuncio con una direccion vacia");
    CHECK(rn == 28 + 12 + 21 + 16 && !memcmp(r + rn - 4, "\0\0\0\0", 4), "la respuesta mide lo justo");
    CHECK(bloquea("x.y.ADS.Ejemplo.com") && bloquea("doble.com") && bloquea("final.mx"), "tambien los subdominios y las mayusculas");
    CHECK(sale(pregunta("ejemplo.com", 1)) && sale(pregunta("noads.ejemplo.com", 1)) && sale(pregunta("com", 1)), "deja pasar lo que no esta en la lista");
    CHECK(!sale(pregunta("rastreo.net", 28)) && ipv4_ok() && r[35] == 1 && r16(r + rn - 18) == 16, "contesta IPv6 vacio"); CHECK(!sale(pregunta("rastreo.net", 65)) && ipv4_ok() && !r[35], "y a los demas tipos, sin datos");
    CHECK(bloquea("use-application-dns.net") && (r[31] & 15) == 3 && bloquea("chrome.cloudflare-dns.com"), "Firefox y Chrome regresan al DNS normal");
    filtro_excepciones("ads.ejemplo.com\n", "molesto.com\n"); CHECK(!bloquea("ads.ejemplo.com") && !bloquea("z.ads.ejemplo.com") && bloquea("www.molesto.com"), "lo que permite o bloquea la persona gana");
    { int64_t v[4]; filtro_cuentas(v); char b[4000]; filtro_bloqueados(b, sizeof b); CHECK(v[1] == 7 && v[2] == 5 && !strncmp(b, "www.molesto.com|1|0|5\n", 22) && strstr(b, "rastreo.net|2|") && !strstr(b, "cloudflare"), "lleva la cuenta y los nombres"); filtro_bloqueados(b, 30); CHECK(strlen(b) == 22, "no se pasa del espacio"); }
    o.anuncios = false; filtro_opciones(&o); CHECK(sale(pregunta("doble.com", 1)), "apagado no toca nada"); CHECK(sale(ip(6, "192.168.50.23", "1.1.1.1", 41000, 853, 0)), "ni el DNS cifrado"); o.anuncios = true; filtro_opciones(&o);

    size_t n = ip(6, "192.168.50.23", "1.1.1.1", 41000, 853, 0); CHECK(!sale(n) && rn == 40 && ipv4_ok() && r[33] == 0x14 && r[27] == 200 && r[31] == 100 && suma(6 + 20, r + 12, 28) == 0xffff, "cierra el DNS cifrado con un RST valido");
    n = ip(6, "192.168.50.23", "20.0.0.1", 42000, 443, 0); p[33] = 2; p[31] = 0; int antes = preguntas_dueno; CHECK(sale(n) && preguntas_dueno == antes + 1, "pregunta de quien es la conexion"); for (int i = 0; i < 9; i++) { n = ip(6, "192.168.50.23", "20.0.0.1", 42000, 443, 60); sale(n); } CHECK(preguntas_dueno == antes + 1, "solo una vez");
    n = ip(6, "20.0.0.1", "192.168.50.23", 443, 42000, 1400); for (int i = 0; i < 10; i++) if (!filtro_entra(p, n)) fail++;
    { int64_t *a = app(42000); CHECK(a && a[1] == 40 + 900 && a[2] == 14400 && a[3] == 1, "cuenta lo que gasta cada app"); }
    { int u[] = {42000, 43000, 40000}, m[] = {MODO_FRENO, MODO_BLOQUEO, MODO_BLOQUEO}; filtro_reglas(u, m, 3); }
    int64_t pasaron = 0; for (int i = 0; i < 1000; i++) { n = ip(6, "20.0.0.1", "192.168.50.23", 443, 42000, 1400); if (filtro_entra(p, n)) pasaron += (int64_t)n; usleep(900); }
    printf("  frenada a 2000 kbps, pasaron %lld KB en un segundo\n", (long long)pasaron / 1000); CHECK(pasaron > 200000 && pasaron < 480000, "frena una app a su tope");
    n = ip(6, "20.0.0.1", "192.168.50.23", 443, 42000, 0); CHECK(filtro_entra(p, n) && app(42000)[5] > 100, "sin tirar los acuses");
    n = ip(17, "192.168.50.23", "20.0.0.2", 43000, 5000, 100); CHECK(!sale(n) && rn == 56 && ipv4_ok() && r[20] == 3 && r[21] == 3 && suma(0, r + 20, rn - 20) == 0xffff && !memcmp(r + 28, p, 28), "deja sin internet a una app y le avisa");
    n = ip(6, "192.168.50.23", "20.0.0.2", 43001, 443, 0); p[33] = 2; CHECK(!sale(n) && rn == 40 && r[31] == 101, "tambien en TCP"); p[33] = 4; CHECK(sale(n), "pero deja salir la despedida");
    n = ip(6, "192.168.50.23", "20.0.0.3", 40000, 443, 10); CHECK(sale(n), "la propia app nunca se bloquea");
    n = ip(17, "192.168.50.23", "20.0.0.4", 44000, 443, 500); CHECK(sale(n), "QUIC pasa"); o.sin_quic = true; filtro_opciones(&o); CHECK(!sale(n) && rn, "y se rechaza si la persona lo pide"); o.sin_quic = false; filtro_opciones(&o);
    for (int i = 0; i < 300; i++) { n = ip(6, "20.0.0.5", "192.168.50.23", 443, 45000, 1400); if (!i) { size_t k = ip(6, "192.168.50.23", "20.0.0.5", 45000, 443, 0); sale(k); ip(17, "192.168.50.23", "20.0.0.6", 45001, 9000, 100); sale(128); n = ip(6, "20.0.0.5", "192.168.50.23", 443, 45000, 1400); } filtro_entra(p, n); size_t k = ip(17, "20.0.0.6", "192.168.50.23", 9000, 45001, 1000); filtro_entra(p, k); usleep(4000); }
    CHECK(app(45000)[4] > 100000, "mide la velocidad de cada app"); CHECK(filtro_cortar(-1) >= 1, "corta la descarga pesada y no el juego");
    n = ip(6, "192.168.50.23", "20.0.0.5", 45000, 443, 0); CHECK(!sale(n) && rn == 40 && !filtro_entra(p, ip(6, "20.0.0.5", "192.168.50.23", 443, 45000, 1400)), "la app se entera del corte"); CHECK(sale(ip(17, "192.168.50.23", "20.0.0.6", 45001, 9000, 100)), "el juego sigue");
    CHECK(sale(ip(1, "192.168.50.23", "8.8.8.8", 0, 0, 40)), "el ping no se toca");

    { static const char z[] = "casino.com\nads.ejemplo.com\n"; CHECK(filtro_lista(LISTA_APUESTAS, z, sizeof z - 1) == 2 && bloquea("www.casino.com"), "otra lista: apuestas"); o.anuncios = false; filtro_opciones(&o); CHECK(bloquea("casino.com") && sale(pregunta("doble.com", 1)), "cada lista se prende por su lado"); o.anuncios = true; filtro_opciones(&o); filtro_lista(LISTA_APUESTAS, "", 0); CHECK(sale(pregunta("casino.com", 1)), "y se quita"); }
    /* A donde se conecta cada app */
    { size_t k = pregunta("www.pagina.mx", 1); uint8_t d[600]; memcpy(d, p, k); uint8_t *q = d + 28; memcpy(d + 12, p + 16, 4); memcpy(d + 16, p + 12, 4); w16(d + 20, 53); w16(d + 22, 5353); q[2] = 0x81; q[3] = 0x80; q[7] = 2; q[11] = 0; size_t f = 28 + 12 + 15 + 4;
      static const uint8_t rr[] = {0xc0, 12, 0, 5, 0, 1, 0, 0, 0, 9, 0, 6, 3, 'c', 'd', 'n', 0xc0, 16, 0xc0, 43, 0, 1, 0, 1, 0, 0, 0, 9, 0, 4, 20, 0, 0, 44}; memcpy(d + f, rr, sizeof rr); f += sizeof rr; w16(d + 2, (unsigned)f); w16(d + 24, (unsigned)(f - 20)); filtro_entra(d, f);
      n = ip(6, "192.168.50.23", "20.0.0.44", 46000, 443, 100); sale(n); n = ip(6, "20.0.0.44", "192.168.50.23", 443, 46000, 1000); filtro_entra(p, n); char b[2000]; filtro_destinos(46000, b, sizeof b); printf("  %s", b); { char q[4000]; filtro_mundo(q, sizeof q); CHECK(strstr(q, "20.0.0.44|46000|140|1040|0|www.pagina.mx\n") != NULL, "y en que direccion esta cada uno"); } CHECK(!strcmp(b, "www.pagina.mx|140|1040|0|0|0|20.0.0.44\n"), "dice a donde se conecta cada app, por su nombre"); }
    /* Mientras se juega, lo demas comparte un tope */
    { int j[] = {47000}; filtro_juego(j, 1, 2000); int64_t otros = 0, juego = 0; ip(17, "192.168.50.23", "20.0.0.7", 47000, 9000, 100); sale(128); ip(6, "192.168.50.23", "20.0.0.8", 48000, 443, 0); sale(40); ip(6, "192.168.50.23", "20.0.0.8", 49000, 443, 0); sale(40);
      for (int i = 0; i < 700; i++) { n = ip(17, "20.0.0.7", "192.168.50.23", 9000, 47000, 1000); if (filtro_entra(p, n)) juego++; for (int k = 0; k < 2; k++) { n = ip(6, "20.0.0.8", "192.168.50.23", 443, k ? 48000 : 49000, 1400); if (filtro_entra(p, n)) otros += (int64_t)n; } usleep(1900); }
      printf("  juego %d de 700, los demas %lld KB, %d paquetes de juego por segundo\n", (int)juego, (long long)otros / 1000, (int)app(47000)[6]); CHECK(juego == 700 && otros < 700000 && otros > 100000 && app(47000)[6] > 200 && !app(48000)[6], "jugando, lo demas cede y el juego no pierde nada"); filtro_juego(j, 1, 0); }
    { filtro_fila(4000, 1000); int64_t baja = 0; for (int i = 0; i < 600; i++) { n = ip(6, "20.0.0.8", "192.168.50.23", 443, 48000, 1400); if (filtro_entra(p, n)) baja += (int64_t)n; usleep(1000); } printf("  con fila de 4000 kbps pasaron %lld KB\n", (long long)baja / 1000); CHECK(baja > 250000 && baja < 480000, "la fila le pone tope al total"); filtro_fila(0, 0); }
    /* IPv6 */
    { int u = 46000; filtro_suma(&u, 1, false); n = ip(17, "192.168.50.23", "20.0.0.9", 46001, 443, 100); CHECK(!sale(n) && rn && r[20] == 3, "una app que usa los dos no se va por QUIC, que no se puede repartir"); n = ip(17, "192.168.50.23", "20.0.0.9", 47001, 443, 100); CHECK(sale(n), "y a las demas no se les toca");
      n = ip(6, "192.168.50.23", "20.0.0.9", 46002, 443, 0); CHECK(sale(n), "por TCP si sale"); filtro_suma(&u, 0, false); n = ip(17, "192.168.50.23", "20.0.0.9", 46003, 443, 100); CHECK(sale(n), "y al apagar la suma regresa a lo de siempre"); }
    /* Todas suman, menos las de la lista; y las que se amontonan se pueden mudar */
    { int no = 48000; filtro_suma(&no, 1, true); n = ip(17, "192.168.50.23", "20.0.0.9", 46011, 443, 100); CHECK(!sale(n), "todas: cualquier app suma"); n = ip(17, "192.168.50.23", "20.0.0.9", 48011, 443, 100); CHECK(sale(n), "salvo las que se apartaron");
      for (int q = 0; q < 3; q++) { ip(6, "192.168.50.23", "20.0.0.12", 46021 + q, 443, 0); sale(40); } for (int i = 0; i < 240; i++) { for (int q = 0; q < 2; q++) { n = ip(6, "20.0.0.12", "192.168.50.23", 443, 46021 + q, 1400); filtro_entra(p, n); } usleep(5000); }
      CHECK(filtro_mudar(ya_va, false) == 0, "si ya van por el otro lado no se tocan"); CHECK(filtro_mudar(ninguno, false) == 1, "de dos descargas amontonadas se muda una"); CHECK(filtro_mudar(ninguno, false) == 0, "y con una sola ya no, porque no se gana nada");
      n = ip(6, "192.168.50.23", "20.0.0.12", 46021, 443, 0); bool c1 = !sale(n); n = ip(6, "192.168.50.23", "20.0.0.12", 46022, 443, 0); bool c2 = !sale(n); CHECK(c1 != c2, "la app se entera del corte y la abre otra vez"); CHECK(filtro_mudar(ninguno, true) == 1, "al cambiar de camino se cierran las que queden"); filtro_suma(&no, 0, false); }
    { uint8_t q[200] = {0x60, [6] = 17, [7] = 64, [8] = 0x20, 1, [23] = 5, [24] = 0x20, 1, [39] = 1}; size_t k = pregunta("ads.rastreo.net", 28); w16(q + 4, (unsigned)(k - 20)); memcpy(q + 40, p + 20, k - 20); k += 20; CHECK(!filtro_sale(q, k, r, &rn) && rn && r[0] >> 4 == 6 && !memcmp(r + 8, q + 24, 16) && r16(r + 4) + 40u == rn && suma(17 + (uint32_t)rn - 40, r + 8, rn - 8) == 0xffff, "IPv6: contesta el anuncio con suma correcta");
      uint8_t w[60] = {0x60, [5] = 20, [6] = 6, [7] = 64, [8] = 0x20, 1, [23] = 5, [24] = 0x26, 6, 0x47, 0, 0x47, 0, [38] = 0x11, 0x11, [40] = 0xa0, 0x28, 1, 0xbb, [47] = 9, [52] = 0x50, 2}; CHECK(!filtro_sale(w, 60, r, &rn) && rn == 60 && r[53] == 0x14 && r[51] == 10 && suma(6 + 20, r + 8, 52) == 0xffff, "IPv6: cierra el DNS cifrado con un RST valido"); }

    size_t ln; char *b; if (argc > 1 && (b = archivo(argv[1], &ln))) {
        int k = filtro_lista(0, b, ln); free(b); printf("  %d nombres en la lista incluida\n", k); filtro_excepciones("", ""); CHECK(k > 40000, "la lista incluida carga");
        static const char *const bien[] = {"connectivitycheck.gstatic.com", "www.google.com", "youtube.com", "i.ytimg.com", "rr1---sn-abc.googlevideo.com", "whatsapp.net", "g.whatsapp.net", "graph.facebook.com", "instagram.com", "api.telegram.org", "github.com", "raw.githubusercontent.com", "librespeed.org", "firebaseio.com", "lalocf-ports.xubi.org", "firestore.googleapis.com", "fcm.googleapis.com", "play.googleapis.com", "android.clients.google.com", "roblox.com", "epicgames.com", "samsungcloud.com", "netflix.com", "nflxvideo.net", "spotify.com", "tiktokcdn.com", "discord.com", "gamebanana.com", "mercadolibre.com.mx", "bbva.mx", "sat.gob.mx"};
        int mal = 0; for (size_t i = 0; i < sizeof bien / sizeof *bien; i++) if (bloquea(bien[i])) { printf("  bloquearia %s\n", bien[i]); mal++; } CHECK(!mal, "no bloquea paginas ni apps comunes");
        CHECK(bloquea("googleads.g.doubleclick.net") && bloquea("pagead2.googlesyndication.com") && bloquea("app-measurement.com"), "bloquea los anuncios mas comunes");
    }
    srand(7); for (int i = 0; i < 400000; i++) {        /* basura: que nunca lea ni escriba de mas */
        size_t t = i & 1 ? pregunta("a.rastreo.net", rand() % 70) : ip(rand() & 1 ? 6 : 17, "192.168.50.23", "20.0.0.9", rand() & 0xffff, rand() % 900, (size_t)(rand() % 60)); for (int k = rand() % 5; k; k--) p[(size_t)rand() % t] = (uint8_t)rand();
        size_t m = (size_t)rand() % 9 ? t : (size_t)rand() % (t + 1); uint8_t *q = malloc(m ? m : 1); memcpy(q, p, m); size_t x; if (filtro_sale(q, m, r, &x) && x) fail++; if (x > FILTRO_RESP) fail++; filtro_entra(q, m); free(q);
    }
    CHECK(1, "aguanta 400000 paquetes con basura"); printf(fail ? "%d FALLAS\n" : "TODO BIEN\n", fail); return !!fail;
}
