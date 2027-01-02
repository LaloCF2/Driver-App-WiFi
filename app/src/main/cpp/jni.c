/* Puente entre la app (Motor.kt) y el driver.
 * SPDX-License-Identifier: GPL-2.0-only */
#include "ap.h"
#include "casa.h"
#include "drv.h"
#include "filtro.h"
#include "wg.h"
#include "log.h"
#include "mal.h"
#include "nat.h"
#include "net.h"
#include "suma.h"
#include "usbfs.h"
#ifdef SIMULADOR
#include "simulador.h"
static int simulated;
#endif
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/resource.h>
#include <time.h>
#include <unistd.h>

static JavaVM *vm; static jobject cb; static AAssetManager *am; static jobject am_ref;
static jmethodID m_log, m_state, m_progress, m_scan, m_ip, m_ip6, m_owner, m_socket, m_socket_vpn;
static pthread_key_t key; static pthread_once_t once = PTHREAD_ONCE_INIT;
static pthread_mutex_t life = PTHREAD_MUTEX_INITIALIZER, tun_mx = PTHREAD_MUTEX_INITIALIZER;
static int tun = -1, wake = -1, phone = -1; static pthread_t tun_th; static bool viva;

static void detach(void *x) { (void)x; (*vm)->DetachCurrentThread(vm); }
static void mk(void) { pthread_key_create(&key, detach); }
static JNIEnv *env(void) {
    JNIEnv *e = NULL; pthread_once(&once, mk);
    if ((*vm)->GetEnv(vm, (void **)&e, JNI_VERSION_1_6) == JNI_EDETACHED) { if ((*vm)->AttachCurrentThread(vm, &e, NULL)) return NULL; pthread_setspecific(key, e); }
    return e;
}
static void done(JNIEnv *e) { if ((*e)->ExceptionCheck(e)) { (*e)->ExceptionDescribe(e); (*e)->ExceptionClear(e); } }
/* El texto puede traer bytes raros del chip: NewStringUTF aborta si no es valido */
static jstring str(JNIEnv *e, const char *s) {
    size_t n = strlen(s); jchar *w = malloc((n + 1) * sizeof *w); if (!w) return NULL;
    for (size_t i = 0; i < n; i++) w[i] = (unsigned char)s[i] < 128 ? (jchar)s[i] : '?';
    jstring r = (*e)->NewString(e, w, (jsize)n); free(w); return r;
}

static int asset(void *x, const char *name, uint8_t **out) {
    (void)x; char p[128]; snprintf(p, sizeof p, "fw/%s", name); AAsset *a = AAssetManager_open(am, p, AASSET_MODE_BUFFER); if (!a) return -1;
    int n = (int)AAsset_getLength(a); *out = malloc((size_t)n + 4); int r = *out ? AAsset_read(a, *out, (size_t)n) : -1; AAsset_close(a);
    if (r != n) { free(*out); *out = NULL; return -1; }
    return n;
}
static void on_log(void *x, int level, const char *s) {
    (void)x; __android_log_write(level == LOGERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, "WifiDriver", s);
    JNIEnv *e = env(); if (!e || !cb) return; jstring j = str(e, s); (*e)->CallVoidMethod(e, cb, m_log, level, j); done(e); (*e)->DeleteLocalRef(e, j);
}
static void on_state(void *x, int st, int code, const char *d) { (void)x; JNIEnv *e = env(); if (!e) return; jstring j = str(e, d); (*e)->CallVoidMethod(e, cb, m_state, st, code, j); done(e); (*e)->DeleteLocalRef(e, j); }
static void on_progress(void *x, int s, int t, const char *w) { (void)x; JNIEnv *e = env(); if (!e) return; jstring j = str(e, w); (*e)->CallVoidMethod(e, cb, m_progress, s, t, j); done(e); (*e)->DeleteLocalRef(e, j); }
static void on_scan(void *x, const char *l) { (void)x; JNIEnv *e = env(); if (!e) return; jstring j = str(e, l); (*e)->CallVoidMethod(e, cb, m_scan, j); done(e); (*e)->DeleteLocalRef(e, j); }
static void compara(const struct drv_ip *y);
static void on_ip(void *x, const struct drv_ip *i) { (void)x; compara(i); JNIEnv *e = env(); if (!e) return; (*e)->CallVoidMethod(e, cb, m_ip, (jint)i->ip, i->prefix, (jint)i->gw, (jint)i->dns1, (jint)i->dns2, i->mtu); done(e); }
static jbyteArray bytes(JNIEnv *e, const uint8_t *p, size_t n) { jbyteArray a = (*e)->NewByteArray(e, (jsize)n); if (a) (*e)->SetByteArrayRegion(e, a, 0, (jsize)n, (const jbyte *)p); return a; }
static void on_ip6(void *x, const struct drv_ip6 *i) {
    (void)x; JNIEnv *e = env(); if (!e) return; jbyteArray a = bytes(e, i->addr, 16), d = bytes(e, i->dns[0], (size_t)i->n_dns * 16); (*e)->CallVoidMethod(e, cb, m_ip6, a, i->prefix, d, i->mtu); done(e); (*e)->DeleteLocalRef(e, a); (*e)->DeleteLocalRef(e, d);
}
static int owner(int proto, int l, const uint8_t *sip, int sp, const uint8_t *dip, int dp) {
    JNIEnv *e = env(); if (!e || !cb) return -1;
    jbyteArray a = bytes(e, sip, (size_t)l), b = bytes(e, dip, (size_t)l); int u = (*e)->CallIntMethod(e, cb, m_owner, proto, a, sp, b, dp); if ((*e)->ExceptionCheck(e)) { done(e); u = -1; } (*e)->DeleteLocalRef(e, a); (*e)->DeleteLocalRef(e, b); return u;
}
/* Socket para el otro internet: Android lo saca de la VPN y lo amarra a esa red */
static int prepare(int fd) { JNIEnv *e = env(); if (!e || !cb) return -1; bool ok = (*e)->CallBooleanMethod(e, cb, m_socket, fd); if ((*e)->ExceptionCheck(e)) { done(e); ok = false; } return ok ? 0 : -1; }
static int prepare_vpn(int fd) { JNIEnv *e = env(); if (!e || !cb) return -1; bool ok = (*e)->CallBooleanMethod(e, cb, m_socket_vpn, fd); if ((*e)->ExceptionCheck(e)) { done(e); ok = false; } return ok ? 0 : -1; }
static void to_apps(const uint8_t *p, size_t n) { pthread_mutex_lock(&tun_mx); int f = tun >= 0 ? tun : phone; if (f >= 0) { ssize_t r = write(f, p, n); (void)r; } pthread_mutex_unlock(&tun_mx); }
/* La direccion que ven las apps. Casi siempre es la del adaptador, pero si este cambia de red a media llamada la de ellas se queda */
static struct drv_ip mi_casa; static volatile bool distinta; static volatile bool rutas;
static bool de_casa(struct drv_ip *y) { *y = mi_casa; return y->ip != 0; }
static void compara(const struct drv_ip *y) { struct drv_ip z; if (!y && drv_mi_ip(&z)) y = &z; distinta = mi_casa.ip && y && y->ip && y->ip != mi_casa.ip; }
static unsigned pu(const uint8_t *p, int d) { const uint8_t *q = p + (size_t)(p[0] & 15) * 4 + d; return (unsigned)q[0] << 8 | q[1]; }
static bool con_pu(const uint8_t *p, size_t n) { return n >= 28 && p[0] >> 4 == 4 && (p[9] == 6 || p[9] == 17) && !(p[6] & 0x1f) && !p[7] && n >= (size_t)(p[0] & 15) * 4 + 8; }
/* Lo ultimo antes de la app: se captura si lo pidieron, y si a esa app se le puso mal internet, se retrasa o se pierde */
static void a_apps(const uint8_t *p, size_t n) {
    if (rutas) {
        struct filtro_ruta r; bool h = filtro_ruta(p, n, true, &r); int c = cap_de(); if (c == -1 || (h && c == r.uid)) cap_guarda(p, n);
        if (mal_hay() && h && r.mal && con_pu(p, n) && !suma_tiene((int)pu(p, 2))) { mal_toma(p, n, true); return; }
    }
    to_apps(p, n);
}
/* Por donde salen los aparatos del repetidor. 0: el adaptador, y el telefono si aquel no tiene; 1: solo adaptador; 2: solo telefono; 3: los dos, cada sitio por el suyo */
static volatile bool reparte; static volatile int por, casa_vpn; static uint32_t casa_ip; static volatile uint32_t dns_ajeno, dns_vpn;
static int64_t ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000LL + t.tv_nsec / 1000000; }
/* El paquete vive en un bloque nuestro que ya nadie mas va a leer: se cambia ahi mismo */
static void on_packet(void *x, const uint8_t *q, size_t n) {
    (void)x; if (wg_entra(q, n)) return;
    uint8_t *p = (uint8_t *)(uintptr_t)q; if (reparte && n > 27 && nat_entra(p, n, ms())) { ap_entrega(p, n); return; }
    if (distinta && n >= 20 && p[0] >> 4 == 4) { struct drv_ip y; if (drv_mi_ip(&y) && !memcmp(p + 16, &y.ip, 4)) ip_cambia(p, n, 16, mi_casa.ip); }
    casa_entra(p, n); if (filtro_entra(p, n)) a_apps(p, n);
}
/* Lo que sale por el adaptador: cifrado si hay una VPN puesta. t: cual VPN; -1, ninguna */
static void por_aqui(int t, const uint8_t *p, size_t n) {
    if (t >= 0 && wg_sale(t, p, n)) return;
    if (distinta && n >= 20 && n <= 2048 && p[0] >> 4 == 4 && !memcmp(p + 12, &mi_casa.ip, 4)) { struct drv_ip y; uint8_t b[2048]; if (drv_mi_ip(&y)) { memcpy(b, p, n); ip_cambia(b, n, 12, y.ip); drv_send_ip(b, n); } return; }
    drv_send_ip(p, n);
}
static void afuera(const uint8_t *p, size_t n) { por_aqui(0, p, n); }
static void descifrado(const uint8_t *p, size_t n) { if (reparte && n > 27 && nat_entra((uint8_t *)(uintptr_t)p, n, ms())) { ap_entrega(p, n); return; } if (filtro_entra(p, n)) a_apps(p, n); }
static void shared(const uint8_t *p, size_t n) { filtro_anota(p, n); a_apps(p, n); }
/* Un paquete con mal internet que ya cumplio su espera */
static void tarde(const uint8_t *p, size_t n) { struct filtro_ruta r; filtro_ruta(p, n, false, &r); por_aqui(r.tunel, p, n); }

/* Lee todo lo que las apps tengan listo y lo manda en lote, sin los acuses que ya no hacen falta */
enum { LOTE = 32 };
static volatile bool first;
static volatile bool fast;
static int quien(const uint8_t *p, size_t n) { return fast && cap_de() == CAP_NADIE ? filtro_de_quien(p, n) : SUMA_NADIE; }
/* Ya paso el filtro: a donde va */
static void despacha(uint8_t *p, size_t n) {
    struct filtro_ruta r = {-1, 0, false}; if (rutas) { bool h = filtro_ruta(p, n, false, &r); int c = cap_de(); if (c == -1 || (h && c == r.uid)) cap_guarda(p, n); }
    if (casa_es(p)) { if (casa_sale(p, n)) por_aqui(-1, p, n); return; }
    bool suya = con_pu(p, n) && suma_tiene((int)pu(p, 0));
    if (r.mal && !suya && mal_hay()) { mal_toma(p, n, false); return; }
    if ((r.tunel || r.mal) && !suya) { por_aqui(r.tunel, p, n); return; }
    bool t = false; if (!suma_sale(p, n, filtro_escogida(p, n), quien(p, n), &t)) { if (!suma_udp(p, n)) afuera(p, n); } else if (t) filtro_interna(p, n);
}
static void *tun_loop(void *x) {
    int f = (int)(intptr_t)x; static uint8_t b[LOTE][2048]; struct pkt v[LOTE]; setpriority(PRIO_PROCESS, 0, -10);
    for (;;) {
        struct pollfd p[2] = {{f, POLLIN, 0}, {wake, POLLIN, 0}};
        if (poll(p, 2, -1) < 0) { if (errno == EINTR) continue; break; }
        if (p[1].revents) break;
        if (p[0].revents & (POLLERR | POLLNVAL | POLLHUP)) break;
        if (p[0].revents & POLLIN) {
            int k = 0; ssize_t n = 0;
            while (k < LOTE && (n = read(f, b[k], sizeof b[k])) > 0) { v[k] = (struct pkt){b[k], (size_t)n, false}; k++; }
            int err = errno;
            if (k > 1) thin_acks(v, k);
            for (int turn = first ? 0 : 1; turn < 2; turn++) for (int i = 0; i < k; i++) {      /* con prioridad, los juegos salen antes del lote */
                if (v[i].skip || (!turn && !is_urgent(v[i].p, v[i].n))) continue;
                uint8_t resp[FILTRO_RESP]; size_t rn;
                if (filtro_sale(v[i].p, v[i].n, resp, &rn)) despacha((uint8_t *)(uintptr_t)v[i].p, v[i].n);
                if (rn) a_apps(resp, rn);
                v[i].skip = true;
            }
            if (!k && (n == 0 || (err != EAGAIN && err != EINTR))) break;
        }
    }
    return NULL;
}
static void to_phone(const uint8_t *p, size_t n) { if (!filtro_entra(p, n)) return; pthread_mutex_lock(&tun_mx); if (phone >= 0) { ssize_t r = write(phone, p, n); (void)r; } pthread_mutex_unlock(&tun_mx); }
static void nowhere(const uint8_t *p, size_t n) { (void)p; (void)n; }
/* El relevo sirve a tres: a la VPN del adaptador, al control de apps sin adaptador y a los aparatos del repetidor */
static void suma_revisa(void) {     /* con life */
    static const struct suma_ops con_tun = {shared, afuera, prepare, a_apps, filtro_prestado}, con_tel = {to_phone, nowhere, prepare, to_phone, filtro_prestado};
    suma_parar(); if (tun >= 0) { suma_todo(false); suma_iniciar(&con_tun); } else if (phone >= 0 || reparte) { suma_todo(phone >= 0); suma_iniciar(&con_tel); } else suma_todo(false);
}
/* Un aparato del repetidor manda algo hacia afuera. Sus preguntas de nombres pasan por la misma lista de anuncios */
static void visita(const uint8_t *p, size_t n) {
    size_t h = (size_t)(p[0] & 15) * 4; if (n >= h + 8 && p[9] == 17 && !p[h + 2] && p[h + 3] == 53) { uint8_t r[FILTRO_RESP]; size_t rn; bool si = filtro_sale(p, n, r, &rn); if (rn) ap_entrega(r, rn); if (!si) return; }
    struct drv_ip yo; int via = por; bool hay = drv_mi_ip(&yo);
    if (casa_vpn && n <= 2048) {        /* sus aparatos tambien van por la VPN, sin instalarles nada */
        struct drv_ip c; uint8_t b[2048]; if (de_casa(&c)) { memcpy(b, p, n); if (!nat_sale(b, n, c.ip, casa_ip, dns_vpn, 1420, ms()) || wg_sale(0, b, n)) return; } if (casa_vpn == 2) return;
    }
    if (via == 3) { uint32_t d; memcpy(&d, p + 16, 4); via = hay && (d * 2654435761u >> 28) < 8 ? 1 : 2; } else if (via == 0) via = hay ? 1 : 2;
    if (p[9] == 17 && !memcmp(p + 16, &casa_ip, 4)) via = hay ? 1 : 2;        /* los nombres, por el que haya */
    if (via == 2) { suma_ajeno(p, n); return; }
    uint8_t b[2048]; if (!hay || n > sizeof b) return;
    memcpy(b, p, n); if (nat_sale(b, n, yo.ip, casa_ip, dns_ajeno ? dns_ajeno : yo.dns1 ? yo.dns1 : yo.gw, yo.mtu ? yo.mtu : 1500, ms())) drv_send_ip(b, n);
}
static void set_tun(int f) {       /* con life */
    if (tun >= 0) {
        uint64_t one = 1; ssize_t r = write(wake, &one, 8); (void)r; pthread_join(tun_th, NULL);
        pthread_mutex_lock(&tun_mx); close(tun); tun = -1; pthread_mutex_unlock(&tun_mx); close(wake); wake = -1;
    }
    if (f < 0) { suma_revisa(); return; }
    fcntl(f, F_SETFL, fcntl(f, F_GETFL) | O_NONBLOCK); wake = eventfd(0, EFD_CLOEXEC);
    pthread_mutex_lock(&tun_mx); tun = f; pthread_mutex_unlock(&tun_mx); casa_virtual(true); suma_revisa();
    if (pthread_create(&tun_th, NULL, tun_loop, (void *)(intptr_t)f)) { close(f); tun = -1; close(wake); wake = -1; }
}

JNIEXPORT jint JNI_OnLoad(JavaVM *v, void *r) { (void)r; vm = v; return JNI_VERSION_1_6; }
#define F(name) JNICALL Java_com_lalocf_wifidriver_motor_Motor_##name

/* Motor es uno solo y vive lo que la app: se guarda una vez */
static void know(JNIEnv *e, jobject self) {
    if (cb) return;
    jclass k = (*e)->GetObjectClass(e, self); jobject g = (*e)->NewGlobalRef(e, self);
    m_log = (*e)->GetMethodID(e, k, "onLog", "(ILjava/lang/String;)V"); m_state = (*e)->GetMethodID(e, k, "onState", "(IILjava/lang/String;)V");
    m_progress = (*e)->GetMethodID(e, k, "onProgress", "(IILjava/lang/String;)V"); m_scan = (*e)->GetMethodID(e, k, "onScan", "(Ljava/lang/String;)V");
    m_ip = (*e)->GetMethodID(e, k, "onIp", "(IIIIII)V"); m_owner = (*e)->GetMethodID(e, k, "onOwner", "(I[BI[BI)I"); m_ip6 = (*e)->GetMethodID(e, k, "onIp6", "([BI[BI)V"); m_socket = (*e)->GetMethodID(e, k, "onSocket", "(I)Z"); m_socket_vpn = (*e)->GetMethodID(e, k, "onSocketVpn", "(I)Z"); cb = g;
}
JNIEXPORT jint F(nativeStart)(JNIEnv *e, jobject self, jint fd, jint in_data, jint in_msg, jint out_data, jint out_msg, jboolean dw, jobject assets) {
    pthread_mutex_lock(&life); int r = -1;
    if (!viva) {
        know(e, self); am_ref = (*e)->NewGlobalRef(e, assets); am = AAssetManager_fromJava(e, am_ref); if (phone < 0 && tun < 0) filtro_iniciar(owner);
        struct drv_ops o = {NULL, usbfs_tx, asset, on_log, on_state, on_progress, on_scan, on_ip, on_ip6, on_packet}; struct usb_eps ep = {in_data, in_msg, out_data, out_msg};
        
#ifdef SIMULADOR
        simulated = in_data < 0; if (simulated) { o.usb_tx = sim_tx; r = sim_start(fd); if (!r && (r = drv_start(&o, dw))) sim_stop(); } else
#endif
        { r = usbfs_start(fd, &ep); if (!r) r = drv_start(&o, dw); }
        viva = !r; if (r) { usbfs_stop(); (*e)->DeleteGlobalRef(e, am_ref); am_ref = NULL; }
    }
    pthread_mutex_unlock(&life); return r;
}
static bool guarda;       /* el adaptador se va, pero las apps siguen por la VPN con el internet del telefono */
JNIEXPORT void F(nativeStop)(JNIEnv *e, jobject self, jboolean reboot) {
    (void)self; pthread_mutex_lock(&life);
    if (viva) {
        if (!guarda) set_tun(-1);
        drv_stop(reboot);
#ifdef SIMULADOR
        if (simulated) sim_stop();
#endif
        usbfs_stop(); (*e)->DeleteGlobalRef(e, am_ref); am_ref = NULL; viva = false; }
    pthread_mutex_unlock(&life);
}
JNIEXPORT void F(nativeSetTun)(JNIEnv *e, jobject self, jint fd) { (void)e; (void)self; pthread_mutex_lock(&life); if (viva || tun >= 0) set_tun(fd); else if (fd >= 0) close(fd); pthread_mutex_unlock(&life); }
JNIEXPORT void F(nativeKeep)(JNIEnv *e, jobject self, jboolean on) { (void)e; (void)self; guarda = on; }
/* La direccion con la que se armo la VPN de Android */
JNIEXPORT void F(nativeHome)(JNIEnv *e, jobject self, jint ip, jint prefix) { (void)e; (void)self; mi_casa.ip = (uint32_t)ip; mi_casa.prefix = prefix; compara(NULL); }
JNIEXPORT void F(nativeScan)(JNIEnv *e, jobject self) { (void)e; (void)self; drv_scan(); }
JNIEXPORT void F(nativeDisconnect)(JNIEnv *e, jobject self) { (void)e; (void)self; drv_disconnect(); }
JNIEXPORT void F(nativeConnect)(JNIEnv *e, jobject self, jbyteArray ssid, jbyteArray pass, jboolean insist) {
    (void)self; jsize n = (*e)->GetArrayLength(e, ssid), m = (*e)->GetArrayLength(e, pass); jbyte s[32]; char p[65] = {0}; if (n < 1 || n > 32 || m > 64) return;
    (*e)->GetByteArrayRegion(e, ssid, 0, n, s); (*e)->GetByteArrayRegion(e, pass, 0, m, (jbyte *)p); drv_connect((uint8_t *)s, (size_t)n, p, insist); memset(p, 0, sizeof p);
}
JNIEXPORT jlongArray F(nativeStats)(JNIEnv *e, jobject self) {
    (void)self; struct drv_stats s; drv_get_stats(&s); jlong v[7] = {(jlong)s.rx, (jlong)s.tx, s.rssi, s.freq, s.gen, s.width, s.mbps}; jlongArray a = (*e)->NewLongArray(e, 7); if (a) (*e)->SetLongArrayRegion(e, a, 0, 7, v); return a;
}
/* El chip quedo encendido de otra vez (Android cerro la app): se le pide que empiece de cero */
JNIEXPORT jint F(nativeReboot)(JNIEnv *e, jobject self, jint fd, jint in_data, jint in_msg, jint out_data, jint out_msg) {
    (void)e; (void)self; pthread_mutex_lock(&life); int r = -1;
    if (!viva) { struct drv_ops o = {.usb_tx = usbfs_tx, .log = on_log}; struct usb_eps ep = {in_data, in_msg, out_data, out_msg}; r = usbfs_start(fd, &ep); if (!r) r = drv_reboot_chip(&o); usbfs_stop(); }
    pthread_mutex_unlock(&life); return r;
}
JNIEXPORT jint F(nativeResetUsb)(JNIEnv *e, jobject self, jint fd) { (void)e; (void)self; return usbfs_reset(fd); }
JNIEXPORT void F(nativeOptions)(JNIEnv *e, jobject self, jintArray v, jbyteArray bssid) {
    (void)self; jint o[8] = {0}; struct drv_opts d = {0}; (*e)->GetIntArrayRegion(e, v, 0, 8, o); (*e)->GetByteArrayRegion(e, bssid, 0, 6, (jbyte *)d.bssid);
    d.band = o[0]; d.only20 = o[1]; d.max_gen = o[2]; d.power_cut = o[3]; d.random_mac = o[4]; d.power_save = o[5]; d.priority = o[6]; d.ipv6 = o[7];
    first = d.priority; usbfs_depth(d.priority ? 24 : 1000); drv_set_opts(&d);
}
/* v: ip, prefijo, puerta, dns1, dns2, mtu. ip 0: la que de el router */
static int ints(JNIEnv *e, jintArray a, int v[64]) { jsize n = (*e)->GetArrayLength(e, a); if (n > 64) n = 64; (*e)->GetIntArrayRegion(e, a, 0, n, v); return n; }
JNIEXPORT void F(nativeNet)(JNIEnv *e, jobject self, jbyteArray mac, jbyteArray id, jbyteArray name, jintArray v) {
    (void)self; struct drv_red r; memset(&r, 0, sizeof r); jint o[6] = {0}; (*e)->GetByteArrayRegion(e, mac, 0, 6, (jbyte *)r.mac); (*e)->GetByteArrayRegion(e, id, 0, 6, (jbyte *)r.id); jsize n = (*e)->GetArrayLength(e, name); if (n > 32) n = 32; (*e)->GetByteArrayRegion(e, name, 0, n, (jbyte *)r.nombre);
    (*e)->GetIntArrayRegion(e, v, 0, 6, o); r.fija = (struct drv_ip){(uint32_t)o[0], (uint32_t)o[2], (uint32_t)o[3], (uint32_t)o[4], o[1], o[5] > 0 ? o[5] : 1500}; drv_set_red(&r);
}
/* k: privada, publica y compartida, 96 bytes; v: ip, dns, servidor, puerto, latido. k vacia: se apaga */
JNIEXPORT void F(nativeVpn)(JNIEnv *e, jobject self, jint cual, jbyteArray k, jintArray v, jboolean strict) {
    static const struct wg_ops o = {drv_send_ip, descifrado, drv_mi_ip, de_casa, prepare_vpn}; know(e, self); if ((*e)->GetArrayLength(e, k) != 96) { wg_poner(cual, NULL, false); return; }
    struct wg_conf c; uint8_t b[96]; jint i[5]; memset(&c, 0, sizeof c); (*e)->GetByteArrayRegion(e, k, 0, 96, (jbyte *)b); (*e)->GetIntArrayRegion(e, v, 0, 5, i); memcpy(c.priv, b, 32); memcpy(c.pub, b + 32, 32); memcpy(c.psk, b + 64, 32);
    c.ip = (uint32_t)i[0]; c.dns = (uint32_t)i[1]; c.server = (uint32_t)i[2]; c.port = (uint16_t)i[3]; c.keepalive = i[4]; if (!cual) dns_vpn = c.dns; if (!wg_iniciar(&o)) wg_poner(cual, &c, strict); memset(b, 0, sizeof b); memset(&c, 0, sizeof c);
}
static jlongArray largos(JNIEnv *e, const int64_t *v, int n) { jlongArray a = (*e)->NewLongArray(e, n); if (a) (*e)->SetLongArrayRegion(e, a, 0, n, (const jlong *)v); return a; }
JNIEXPORT jlongArray F(nativeVpnState)(JNIEnv *e, jobject self, jint cual) { (void)self; int64_t v[6]; wg_estado(cual, v); return largos(e, v, 6); }
JNIEXPORT jint F(nativeVpnAir)(JNIEnv *e, jobject self) { (void)e; (void)self; return wg_aire(); }
JNIEXPORT jint F(nativeVpnPath)(JNIEnv *e, jobject self, jint via) { (void)e; (void)self; return wg_camino(via); }
JNIEXPORT void F(nativeVpnDoor)(JNIEnv *e, jobject self, jint out, jint udp, jint tcp) { (void)e; (void)self; wg_puerta(out, udp, tcp); }
JNIEXPORT void F(nativeVpnBlock)(JNIEnv *e, jobject self, jintArray ips) { (void)self; jint v[64]; jsize n = (*e)->GetArrayLength(e, ips); if (n > 64) n = 64; (*e)->GetIntArrayRegion(e, ips, 0, n, v); wg_fuera((const uint32_t *)v, n); }
JNIEXPORT jstring F(nativeVpnVisits)(JNIEnv *e, jobject self) { (void)self; static char b[24000]; static pthread_mutex_t m = PTHREAD_MUTEX_INITIALIZER; pthread_mutex_lock(&m); wg_visitas(b, sizeof b); jstring r = (*e)->NewStringUTF(e, b); pthread_mutex_unlock(&m); return r; }
JNIEXPORT jint F(nativeVpnTwice)(JNIEnv *e, jobject self, jint how) { know(e, self); return wg_doble(how); }
JNIEXPORT jboolean F(nativeVpnEcho)(JNIEnv *e, jobject self, jint cual, jint ip, jint k) { know(e, self); return wg_eco(cual, (uint32_t)ip, k); }
JNIEXPORT jint F(nativeVpnEchoMs)(JNIEnv *e, jobject self, jint k) { (void)e; (void)self; return wg_eco_ms10(k); }
JNIEXPORT jlongArray F(nativeVpnCounts)(JNIEnv *e, jobject self) { (void)self; int64_t v[5]; wg_cuentas(v); return largos(e, v, 5); }
JNIEXPORT jint F(nativeVpnGuests)(JNIEnv *e, jobject self) { (void)e; (void)self; return wg_visitantes(); }
JNIEXPORT void F(nativeShareVpn)(JNIEnv *e, jobject self, jint how) { (void)e; (void)self; casa_vpn = how; }
static int n_ruta, n_mal; static void revisa_rutas(void) { rutas = n_ruta || n_mal || cap_de() != CAP_NADIE; }
JNIEXPORT void F(nativeRoutes)(JNIEnv *e, jobject self, jintArray uid, jintArray cual) { (void)self; int u[64] = {0}, t[64] = {0}, n = ints(e, uid, u), m = ints(e, cual, t); if (m < n) n = m; filtro_desvia(u, t, n); filtro_olvida(); n_ruta = n; revisa_rutas(); }
/* v: retraso, brinco, pierde por mil, baja, sube, corta cada, corta dura. uid vacio: se quita */
JNIEXPORT void F(nativeBad)(JNIEnv *e, jobject self, jintArray uid, jintArray v) {
    (void)self; int u[64], c[64] = {0}, n = ints(e, uid, u); ints(e, v, c); struct mal_conf m = {c[0], c[1], c[2], c[3], c[4], c[5], c[6]}; filtro_malos(u, n); n_mal = n; mal_poner(n ? &m : NULL, tarde, to_apps); revisa_rutas();
}
JNIEXPORT jlongArray F(nativeBadStats)(JNIEnv *e, jobject self) { (void)self; int64_t v[3]; mal_cuentas(v); return largos(e, v, 3); }
JNIEXPORT void F(nativeCapture)(JNIEnv *e, jobject self, jint fd, jint uid, jlong max) { (void)e; (void)self; cap_poner(fd, uid, max); revisa_rutas(); }
JNIEXPORT jlongArray F(nativeCaptureStats)(JNIEnv *e, jobject self) { (void)self; int64_t v[3]; cap_cuentas(v); return largos(e, v, 3); }
JNIEXPORT void F(nativeNames)(JNIEnv *e, jobject self, jbyteArray a) { (void)self; size_t n = (size_t)(*e)->GetArrayLength(e, a); char *b = malloc(n + 1); if (!b) return; (*e)->GetByteArrayRegion(e, a, 0, (jsize)n, (jbyte *)b); b[n] = 0; casa_nombres(b); free(b); filtro_olvida(); }
JNIEXPORT void F(nativeRemember)(JNIEnv *e, jobject self, jboolean on) { (void)e; (void)self; filtro_recuerda(on); }
JNIEXPORT void F(nativeForget)(JNIEnv *e, jobject self) { (void)e; (void)self; filtro_olvida(); }
JNIEXPORT jlongArray F(nativeRememberStats)(JNIEnv *e, jobject self) { (void)self; int64_t v[3]; filtro_memoria(v); return largos(e, v, 3); }
JNIEXPORT jintArray F(nativeSignals)(JNIEnv *e, jobject self, jint ago) { (void)self; static int v[4000]; int n = drv_senales(ago, v, 4000); jintArray a = (*e)->NewIntArray(e, n); if (a) (*e)->SetIntArrayRegion(e, a, 0, n, v); return a; }
JNIEXPORT void F(nativeTight)(JNIEnv *e, jobject self, jboolean a, jboolean t) { (void)e; (void)self; suma_apretado(a, t); }
JNIEXPORT void F(nativeFree)(JNIEnv *e, jobject self, jintArray uid) { (void)self; int v[64], n = ints(e, uid, v); filtro_libres(v, n); }
JNIEXPORT void F(nativeWatch)(JNIEnv *e, jobject self, jboolean on) { (void)e; (void)self; drv_watch_link(on); }
JNIEXPORT jstring F(nativeInfo)(JNIEnv *e, jobject self) { (void)self; char b[2048]; drv_info(b, sizeof b); return str(e, b); }
JNIEXPORT void F(nativeExam)(JNIEnv *e, jobject self, jint which) { (void)e; (void)self; drv_examen((uint32_t)which); }
JNIEXPORT jstring F(nativeExamState)(JNIEnv *e, jobject self) { (void)self; size_t n = 20000; char *b = malloc(n); if (!b) return NULL; drv_examen_dice(b, n); jstring s = str(e, b); free(b); return s; }
JNIEXPORT void F(nativeLink)(JNIEnv *e, jobject self, jboolean on) { (void)e; (void)self; drv_mira_enlace(on); }
JNIEXPORT jstring F(nativeLinkState)(JNIEnv *e, jobject self) { (void)self; char b[4096]; drv_enlace_dice(b, sizeof b); return str(e, b); }
JNIEXPORT jstring F(nativeHosts)(JNIEnv *e, jobject self) { (void)self; size_t n = 1024 * 40; char *b = malloc(n); if (!b) return NULL; drv_find_hosts(b, n); jstring s = str(e, b); free(b); return s; }
JNIEXPORT jint F(nativeClearHalt)(JNIEnv *e, jobject self, jint fd, jint ep) { (void)e; (void)self; return usbfs_clear_halt(fd, (unsigned)ep); }

/* ---- filtro ---- */
static char *text(JNIEnv *e, jbyteArray a, size_t *n) { *n = (size_t)(*e)->GetArrayLength(e, a); char *b = malloc(*n + 1); if (b) { (*e)->GetByteArrayRegion(e, a, 0, (jsize)*n, (jbyte *)b); b[*n] = 0; } return b; }
JNIEXPORT void F(nativeFilter)(JNIEnv *e, jobject self, jboolean ads, jboolean plain_dns, jboolean no_quic, jboolean no_junk, jint slow_kbps, jint uid) {
    (void)e; (void)self; struct filtro_opts o = {ads, plain_dns, no_quic, no_junk, slow_kbps, uid}; filtro_opciones(&o);
}
JNIEXPORT jint F(nativeList)(JNIEnv *e, jobject self, jint which, jbyteArray a) { (void)self; size_t n; char *b = text(e, a, &n); if (!b) return 0; int k = filtro_lista(which, b, n); free(b); return k; }
JNIEXPORT void F(nativeExceptions)(JNIEnv *e, jobject self, jbyteArray ok, jbyteArray bad) { (void)self; size_t n; char *a = text(e, ok, &n), *b = text(e, bad, &n); if (a && b) filtro_excepciones(a, b); free(a); free(b); }
JNIEXPORT void F(nativeRules)(JNIEnv *e, jobject self, jintArray uid, jintArray mode) {
    (void)self; int u[128], m[128]; jsize n = (*e)->GetArrayLength(e, uid); if (n > 128) n = 128; if ((*e)->GetArrayLength(e, mode) < n) return;
    (*e)->GetIntArrayRegion(e, uid, 0, n, u); (*e)->GetIntArrayRegion(e, mode, 0, n, m); filtro_reglas(u, m, n);
}
JNIEXPORT jint F(nativeCut)(JNIEnv *e, jobject self, jint uid) { (void)e; (void)self; return filtro_cortar(uid); }
JNIEXPORT jlongArray F(nativeApps)(JNIEnv *e, jobject self) { (void)self; int64_t v[256 * FILTRO_CAMPOS]; int k = filtro_apps(v, 256) * FILTRO_CAMPOS; jlongArray a = (*e)->NewLongArray(e, k); if (a) (*e)->SetLongArrayRegion(e, a, 0, k, (const jlong *)v); return a; }
JNIEXPORT jlongArray F(nativeFilterStats)(JNIEnv *e, jobject self) { (void)self; int64_t v[4]; filtro_cuentas(v); jlongArray a = (*e)->NewLongArray(e, 4); if (a) (*e)->SetLongArrayRegion(e, a, 0, 4, (const jlong *)v); return a; }
JNIEXPORT jstring F(nativeBlocked)(JNIEnv *e, jobject self) { (void)self; char b[12000]; filtro_bloqueados(b, sizeof b); return str(e, b); }
JNIEXPORT jstring F(nativeWorld)(JNIEnv *e, jobject self) { (void)self; char b[16000]; filtro_mundo(b, sizeof b); return str(e, b); }
JNIEXPORT jstring F(nativeDests)(JNIEnv *e, jobject self, jint uid) { (void)self; char b[12000]; filtro_destinos(uid, b, sizeof b); return str(e, b); }
JNIEXPORT void F(nativeGame)(JNIEnv *e, jobject self, jintArray uid, jint kbps) { (void)self; int v[64], n = ints(e, uid, v); filtro_juego(v, n, kbps); }
JNIEXPORT void F(nativeShape)(JNIEnv *e, jobject self, jint down, jint up) { (void)e; (void)self; filtro_fila(down, up); }
JNIEXPORT void F(nativeShare)(JNIEnv *e, jobject self, jintArray uid, jint adapter, jint phone, jint how) { (void)self; int v[64], n = ints(e, uid, v); suma_solo(how & 1); filtro_suma(v, n, how & 2); suma_pesos(adapter, phone); }
JNIEXPORT void F(nativeShareLoad)(JNIEnv *e, jobject self, jint adapter, jint phone) { (void)e; (void)self; suma_carga(adapter, phone); }
/* 0: una de las que se amontonaron en el adaptador; 1: todas las que estan bajando por el; 2: las que van por el telefono */
JNIEXPORT jint F(nativeShareMove)(JNIEnv *e, jobject self, jint how) { (void)e; (void)self; return how == 2 ? suma_suelta() : filtro_mudar(suma_tiene, how == 1); }
JNIEXPORT jlongArray F(nativeShareStats)(JNIEnv *e, jobject self) { (void)self; int64_t v[6]; suma_cuentas(v); jlongArray a = (*e)->NewLongArray(e, 6); if (a) (*e)->SetLongArrayRegion(e, a, 0, 6, (const jlong *)v); return a; }
JNIEXPORT void F(nativePeek)(JNIEnv *e, jobject self) { (void)e; (void)self; drv_peek(); }
JNIEXPORT void F(nativeRejoin)(JNIEnv *e, jobject self) { (void)e; (void)self; drv_rejoin(); }
JNIEXPORT void F(nativeCool)(JNIEnv *e, jobject self, jint db) { (void)e; (void)self; drv_cool(db); }
/* Para el filtro sin adaptador: null, que pase; con bytes, la respuesta; vacio, se tira */
JNIEXPORT jbyteArray F(nativeCheck)(JNIEnv *e, jobject self, jbyteArray p, jint n) {
    (void)self; uint8_t b[2048], r[FILTRO_RESP]; size_t rn; if (n < 1 || n > (jint)sizeof b) return NULL;
    (*e)->GetByteArrayRegion(e, p, 0, n, (jbyte *)b); return filtro_sale(b, (size_t)n, r, &rn) ? NULL : bytes(e, r, rn);
}
JNIEXPORT void F(nativeFast)(JNIEnv *e, jobject self, jboolean on) { (void)e; (void)self; fast = on; suma_acelera(on); }
JNIEXPORT jint F(nativeWindow)(JNIEnv *e, jobject self) { (void)e; (void)self; return suma_ventana(); }
/* ---- repetidor, respaldo y oido ---- */
/* modo: 1 recibe y reparte a la vez; 2 red de invitados. sale: por donde (ver "por") */
JNIEXPORT void F(nativeShareNet)(JNIEnv *e, jobject self, jbyteArray ssid, jbyteArray pass, jint freq, jint ip, jint modo, jint sale) {
    (void)self; jsize n = (*e)->GetArrayLength(e, ssid), m = (*e)->GetArrayLength(e, pass); jbyte s[32]; char p[65] = {0}; if (n < 1 || n > 32 || m < 8 || m > 63) return;
    (*e)->GetByteArrayRegion(e, ssid, 0, n, s); (*e)->GetByteArrayRegion(e, pass, 0, m, (jbyte *)p); pthread_mutex_lock(&life);
    if (viva) { nat_limpia(); casa_ip = (uint32_t)ip; por = sale; reparte = true; suma_reparte(ap_entrega, (uint32_t)ip); if (tun < 0) suma_revisa(); struct drv_ap_opts o = {freq, (uint32_t)ip, (modo & 2) != 0, (modo & 1) != 0}; drv_ap((uint8_t *)s, (size_t)n, p, &o, visita); }
    pthread_mutex_unlock(&life); memset(p, 0, sizeof p);
}
JNIEXPORT void F(nativeShareEnd)(JNIEnv *e, jobject self) { (void)e; (void)self; pthread_mutex_lock(&life); if (reparte) { reparte = false; if (viva && drv_ap_como() != 1) drv_ap_fin(); if (tun < 0) suma_revisa(); } pthread_mutex_unlock(&life); }
JNIEXPORT void F(nativeShareKick)(JNIEnv *e, jobject self, jbyteArray mac) { (void)self; uint8_t m[6] = {0}; if ((*e)->GetArrayLength(e, mac) != 6) return; (*e)->GetByteArrayRegion(e, mac, 0, 6, (jbyte *)m); drv_ap_saca(m); }
JNIEXPORT void F(nativeShareBlock)(JNIEnv *e, jobject self, jbyteArray a) { (void)self; size_t n; char *b = text(e, a, &n); if (b) ap_bloqueados(b); free(b); }
JNIEXPORT jstring F(nativeShareList)(JNIEnv *e, jobject self) { (void)self; char b[4000]; ap_lista(b, sizeof b); return str(e, b); }
JNIEXPORT jint F(nativeShareState)(JNIEnv *e, jobject self) { (void)e; (void)self; return viva ? drv_ap_como() : 0; }
JNIEXPORT void F(nativeShareWay)(JNIEnv *e, jobject self, jint sale, jint dns) { (void)e; (void)self; por = sale; dns_ajeno = (uint32_t)dns; }
JNIEXPORT void F(nativeShareCaps)(JNIEnv *e, jobject self, jbyteArray a) { (void)self; size_t n; char *b = text(e, a, &n); if (b) ap_topes(b); free(b); }
JNIEXPORT void F(nativeSharePriority)(JNIEnv *e, jobject self, jbyteArray mac, jint kbps) { (void)self; uint8_t m[6]; bool hay = mac && (*e)->GetArrayLength(e, mac) == 6; if (hay) (*e)->GetByteArrayRegion(e, mac, 0, 6, (jbyte *)m); ap_prioridad(hay ? m : NULL, kbps); }
JNIEXPORT jboolean F(nativeShareYields)(JNIEnv *e, jobject self) { (void)e; (void)self; return ap_cediendo(); }
JNIEXPORT void F(nativeBeat)(JNIEnv *e, jobject self, jint cada) { (void)e; (void)self; drv_latido(cada); }
JNIEXPORT void F(nativeDns)(JNIEnv *e, jobject self, jint ip) { (void)e; (void)self; suma_dns((uint32_t)ip); }
JNIEXPORT void F(nativeBackup)(JNIEnv *e, jobject self, jboolean on) { (void)e; (void)self; suma_respaldo(on); }
JNIEXPORT void F(nativeHear)(JNIEnv *e, jobject self, jint level) { (void)e; (void)self; drv_oye(level); }
JNIEXPORT jstring F(nativeHeard)(JNIEnv *e, jobject self) { (void)self; char b[5000]; drv_oidos(b, sizeof b); return str(e, b); }
/* ---- sin adaptador: las apps con freno salen por el internet del telefono, pero pasando por aqui ---- */
JNIEXPORT void F(nativePhone)(JNIEnv *e, jobject self, jint fd) {
    pthread_mutex_lock(&life); know(e, self);
    if (fd >= 0) {
        if (!viva) filtro_iniciar(owner);
        casa_virtual(false);
        pthread_mutex_lock(&tun_mx); phone = fd; pthread_mutex_unlock(&tun_mx); suma_revisa();
    } else if (phone >= 0) { pthread_mutex_lock(&tun_mx); phone = -1; pthread_mutex_unlock(&tun_mx); suma_revisa(); }
    pthread_mutex_unlock(&life);
}
/* solo: nada mas por la VPN. true: ya se atendio */
JNIEXPORT jboolean F(nativePhoneOut)(JNIEnv *e, jobject self, jbyteArray p, jint n, jboolean solo) {
    (void)self; uint8_t b[2048]; if (n < 20 || n > (jint)sizeof b || phone < 0) return false;
    (*e)->GetByteArrayRegion(e, p, 0, n, (jbyte *)b); struct filtro_ruta r = {-1, 0, false}; if (rutas) { bool h = filtro_ruta(b, (size_t)n, false, &r); int c = cap_de(); if (c == -1 || (h && c == r.uid)) cap_guarda(b, (size_t)n); }
    if (r.tunel >= 0 && wg_sale(r.tunel, b, (size_t)n)) return true;
    if (solo) return false;
    if (!suma_sale(b, (size_t)n, false, SUMA_NADIE, NULL)) suma_udp(b, (size_t)n);
    return true;
}
/* Respuesta de un DNS con su cabecera IP, para la app que hizo la pregunta q */
JNIEXPORT jbyteArray F(nativeAnswer)(JNIEnv *e, jobject self, jbyteArray q, jint qn, jbyteArray d, jint dn) {
    (void)self; uint8_t b[2048], o[2048]; if (qn < 28 || qn > (jint)sizeof b || dn < 12 || dn > 1900) return NULL;
    (*e)->GetByteArrayRegion(e, q, 0, qn, (jbyte *)b); (*e)->GetByteArrayRegion(e, d, 0, dn, (jbyte *)o + 48); size_t n = dns_vuelta(b, (size_t)qn, o, (size_t)dn); if (!n) return NULL;
    filtro_entra(o, n); return bytes(e, o, n);
}
