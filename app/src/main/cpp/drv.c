/*
 * Driver del AIC8800DC / AIC8800FC en espacio de usuario.
 *
 * El chip es "FullMAC": busca redes, se asocia y cifra por su cuenta. Este
 * archivo le carga el firmware, le da ordenes, hace el saludo WPA2, pide una
 * direccion por DHCP y pasa los paquetes IP entre el adaptador y la VPN.
 *
 * El orden de arranque y el formato de los mensajes siguen al driver de Linux
 * (radxa-pkg/aic8800, src/USB): rwnx_cfg80211_init, rwnx_ic_system_init,
 * rwnx_ic_rf_init y rwnx_open.
 *
 * SPDX-License-Identifier: GPL-2.0-only
 */
#include "rwnx_main.h"
#include "rwnx_msg_tx.h"
#include "reg_access.h"
#include "aicwf_compat_8800dc.h"
#include "rx_hdr_extract.h"
#include "ap.h"
#include "crypto.h"
#include "drv.h"
#include "net.h"
#include "net6.h"
#include "sae.h"
#include "wpa.h"

#include <arpa/inet.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <time.h>
#include <unistd.h>

_Static_assert(sizeof(struct hw_rxhdr) == 56, "cabecera de recepcion");
_Static_assert(sizeof(struct txdesc_api) == 28, "descriptor de envio");
_Static_assert(sizeof(struct lmac_msg) == 8, "mensaje");
_Static_assert(sizeof(struct mm_key_add_req) == 44 && sizeof(struct mac_ssid) == 33, "ordenes");

enum { USB_DATA = 0x00, USB_CFG = 0x10, USB_CMD_RSP = 0x11, USB_DATA_CFM = 0x12, USB_PRINT = 0x13 };
enum { RX_HEAD = 60, NO_STA = 0xff, CMD_TIMEOUT_MS = 6000 };
enum { ETH_IP = 0x0800, ETH_ARP = 0x0806, ETH_IP6 = 0x86dd, ETH_PAE = 0x888e };

/* ---------- variables que espera el codigo original ---------- */
int testmode = 0;
u8 chip_id, chip_sub_id, chip_mcu_id;
char aic_fw_path[200];
int get_adap_test(void) { return 0; }
void get_userconfig_txpwr_ofst(txpwr_ofst_conf_t *o) { memset(o, 0, sizeof *o); }

/* ---------- estado ---------- */
struct bss { u8 bssid[6], ssid[32], ssid_len, sec, group, gen, width, side, load, nss, akm, heard; bool wmm, vi_acm, can40, picky, coex, pmf; int rssi_sum; u16 freq, stations, interval; s8 rssi; uint64_t tsf; int64_t tsf_at; };        /* tsf: microsegundos desde que el router prendio su Wi-Fi */
enum ev_type { EV_INIT, EV_SCAN, EV_CONNECT, EV_DISCONNECT, EV_CONN_IND, EV_DISC_IND, EV_EAPOL, EV_DHCP, EV_SCAN_DONE, EV_CRASH, EV_GONE, EV_AUTH_REQ, EV_AUTH, EV_RA, EV_PEEK, EV_REJOIN, EV_STOP, EV_AP, EV_AP_OFF, EV_AP_OUT, EV_AP_LOST, EV_MGMT, EV_KICK, EV_HEAR, EV_AP_EAPOL, EV_EXAMEN };
struct ev { struct ev *next; int type; size_t len; u8 data[]; };
struct reord_tid { bool on, ap; u16 next; int count; int64_t deadline; struct { u8 *f; u16 len, sn; bool amsdu; } slot[64]; };
struct arp_entry { uint32_t ip; u8 mac[6]; int64_t seen, asked; };
struct nd_entry { u8 ip[16], mac[6]; int64_t seen, asked; };

static struct drv_ops ops;
static struct rwnx_usbdev udev;
static struct rwnx_hw hw = {&udev};
static pthread_t ctl_thread;
static bool running;

static pthread_mutex_t cmd_send = PTHREAD_MUTEX_INITIALIZER;    /* una orden a la vez */
static pthread_mutex_t cmd_mx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t cmd_cv;
static struct { bool waiting, done; u16 id; void *cfm; size_t cfm_size, llego; } cmd;
static _Thread_local int cmd_ms; static _Thread_local size_t cmd_llego;       /* solo el examen: cuanto espera y cuantos bytes contestaron */
static u32 txcfm_last; static bool txcfm_done;
static volatile bool usb_dead, stopping;

static pthread_mutex_t q_mx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t q_cv;
static struct ev *q_head, **q_tail = &q_head;

static pthread_mutex_t link_mx = PTHREAD_MUTEX_INITIALIZER;     /* lo que comparten los hilos de datos */
static struct {
    bool assoc, online, qos, vi_ok; u8 vif, sta, mac[6], bssid[6]; struct drv_ip ip;
    struct arp_entry arp[16];
    bool v6; u8 ll[16], addr[16], gw6[16]; struct nd_entry nd[24];      /* v6: ya hay direccion publica */
} lk;
static uint64_t n_rx, n_tx; static volatile int last_rssi, last_freq, last_rate, last_bw40 = -1; static volatile int64_t bw40_at; static volatile int cool_db; static volatile int cmd_fail; static int64_t last_good;

static struct drv_opts opt;
/* Lo que se le muestra a la persona. Lo escribe el hilo de control o el de USB y lo lee la app */
static struct { char fw[64]; u32 feat, last_rx, failed, acks, noacks, chan, busy; int tx_rate, busy_pct, temp; bool temp_ok, temp_bad, con_acks; u16 aid; u8 vendedor; } inf;
/* Lo que cada paquete del router dice de como llego. Solo se cuenta */
static struct { u32 antena[4]; int rcpi[2], evm[2]; u32 n; } oye_ant;
static uint64_t p_rx, p_tx, n_lost, n_late; static volatile bool watching; static int64_t info_at, temp_at, online_at; static int64_t lease_until;
static struct { uint32_t ip; u8 mac[6]; } hosts[1024]; static int n_hosts; static volatile bool finding;
static struct bss list[96]; static int n_list; static pthread_mutex_t list_mx = PTHREAD_MUTEX_INITIALIZER;
static struct reord_tid tids[8];

/* Solo los toca el hilo de control */
static struct {
    int state; bool fw_ready, band5, scanning, want, scan_for_connect, scan_wanted;
    int64_t scan_deadline, conn_deadline, dhcp_at, renew_at, retry_at;
    u8 ssid[32]; size_t ssid_len; char pass[65]; int tries;
    struct bss cur; struct wpa wpa; bool associated, drop_disc;
    bool insist; int hs_fail, probes, blind; int64_t probe_at;
    u8 pending[512]; size_t pending_len;
    u8 ptk_idx, gtk_idx; u32 cfm_seq;
    int dhcp_type, dhcp_try; u32 xid; struct dhcp_lease lease;
    struct sae sae; int sae_step, sae_try; int64_t sae_at; u8 token[256]; size_t token_len;
    bool ap, apx; struct ap_red red; int oye, oye_vif; u8 ancho; u32 cf1, cf2; u16 apf;       /* ap: solo reparte; apx: recibe y reparte. ancho, cf1, cf2: como quedo el canal con el router */
    struct drv_red pres;
    int rs_try; int64_t rs_at, ra_until, ip_at; struct drv_ip6 ip6; int pass_no; bool peeking; int cooled;
} c;

static struct drv_red pres_pide = {.nombre = "android-usb-wifi"}; static pthread_mutex_t pres_mx = PTHREAD_MUTEX_INITIALIZER; static u8 mac_fabrica[6]; static volatile bool ip_repetida;
static volatile bool ap_on; static volatile bool ap_nueva[32]; static struct reord_tid ap_tids[32][8]; static bool rx_ap; static void (*ap_sale)(const uint8_t *, size_t);
static volatile bool ap_junto; static volatile int ap_como; static u8 ap_vif, ap_mac[6]; static volatile int latido_ms; static volatile int64_t ultimo_tx;
/* A quienes se oye hablar con nuestro router */
static struct { u8 mac[6]; int s16; int64_t at; u32 n; } oidos[64]; static pthread_mutex_t oido_mx = PTHREAD_MUTEX_INITIALIZER; static volatile int oyendo;

/* ---------- utilidades ---------- */
static int64_t now_ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000LL + t.tv_nsec / 1000000; }
static struct timespec at_ms(int64_t ms) { struct timespec t = {(time_t)(ms / 1000), (long)(ms % 1000) * 1000000}; return t; }
static void random_bytes(void *p, size_t n) {
    int fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC); size_t k = 0;
    while (fd >= 0 && k < n) { ssize_t r = read(fd, (u8 *)p + k, n - k); if (r <= 0) break; k += (size_t)r; }
    if (fd >= 0) close(fd);
    if (k < n) abort();         /* sin azar no hay cifrado seguro */
}
static unsigned be16(const u8 *p) { return (unsigned)p[0] << 8 | p[1]; }

void aic_log(int level, const char *fmt, ...) {
    char b[400]; va_list a; va_start(a, fmt); vsnprintf(b, sizeof b, fmt, a); va_end(a);
    for (size_t n = strlen(b); n && (b[n - 1] == '\n' || b[n - 1] == '\r' || b[n - 1] == ' ');) b[--n] = 0;
    if (level == LOGERROR && (!strncmp(b, "patch_tbl:", 10) || !strncmp(b, "misc_ram", 8))) level = LOGDEBUG;   /* no son errores */
    /* Tablas de potencia: cientos de lineas que siempre dicen lo mismo y tapan lo importante del registro */
    static const char *const ruido[] = {"rwnx_plat_nvram_set_value", "get_userconfig_", "rwnx_send_txpwr_"};
    for (size_t i = 0; i < sizeof ruido / sizeof *ruido; i++) if (level != LOGERROR && !strncmp(b, ruido[i], strlen(ruido[i]))) return;
    if (b[0] && ops.log) ops.log(ops.ctx, level, b);
}
static void set_state(int st, int code, const char *detail) {
    c.state = st; aic_log(LOGINFO, "estado %d codigo %d %s", st, code, detail ? detail : "");
    if (ops.state) ops.state(ops.ctx, st, code, detail ? detail : "");
}
static void step(int i, const char *what) { aic_log(LOGINFO, "paso %d: %s", i, what); if (ops.progress) ops.progress(ops.ctx, i, 10, what); }

static void post(int type, const void *d, size_t len) {
    struct ev *e = malloc(sizeof *e + len); if (!e) return;
    e->next = NULL; e->type = type; e->len = len; if (len) memcpy(e->data, d, len);
    pthread_mutex_lock(&q_mx); *q_tail = e; q_tail = &e->next; pthread_cond_signal(&q_cv); pthread_mutex_unlock(&q_mx);
}

/* ---------- ordenes al chip ---------- */
void *aic_msg_alloc(u16 id, u16 dest, u16 src, u16 len) {
    struct lmac_msg *m = calloc(1, sizeof *m + len); if (!m) return NULL;
    m->id = id; m->dest_id = dest; m->src_id = src; m->param_len = len; return m->param;
}
static struct lmac_msg *msg_of(const void *p) { return (struct lmac_msg *)((u8 *)(uintptr_t)p - offsetof(struct lmac_msg, param)); }
void aic_msg_free(const void *p) { free(msg_of(p)); }

int aic_msg_send(const void *param, int reqcfm, u16 cfm_id, void *cfm, size_t cfm_size) {
    struct lmac_msg *m = msg_of(param); u8 b[1536]; int ret = 0;
    size_t len = sizeof *m + m->param_len;
    if (len + 8 > sizeof b) { free(m); return -EINVAL; }
    memset(b, 0, len + 8);
    b[0] = (u8)(len + 4); b[1] = (u8)(((len + 4) >> 8) & 0x0f); b[2] = USB_CMD_RSP;     /* + 4 bytes vacios */
    memcpy(b + 8, m, len);
    u16 id = m->id; free(m);

    pthread_mutex_lock(&cmd_send);
    pthread_mutex_lock(&cmd_mx);
    cmd.waiting = reqcfm; cmd.done = false; cmd.id = cfm_id; cmd.cfm = cfm; cmd.cfm_size = cfm_size; cmd.llego = 0;
    if (cfm && cfm_size) memset(cfm, 0, cfm_size);
    pthread_mutex_unlock(&cmd_mx);
    if (usb_dead || ops.usb_tx(ops.ctx, 1, b, len + 8)) ret = -EIO;
    pthread_mutex_lock(&cmd_mx);
    if (!ret && reqcfm) {
        struct timespec t = at_ms(now_ms() + (cmd_ms ? cmd_ms : CMD_TIMEOUT_MS));
        while (!cmd.done && !usb_dead) if (pthread_cond_timedwait(&cmd_cv, &cmd_mx, &t)) break;
        if (!cmd.done) { ret = usb_dead ? -EIO : -ETIMEDOUT; if (!usb_dead) cmd_fail++; aic_log(LOGERROR, "sin respuesta: orden 0x%04x, esperaba 0x%04x", id, cfm_id); }
        else cmd_fail = 0;
    } else if (ret && !usb_dead) cmd_fail++;
    cmd_llego = cmd.llego; cmd.waiting = false; cmd.cfm = NULL;
    pthread_mutex_unlock(&cmd_mx);
    pthread_mutex_unlock(&cmd_send);
    return ret;
}
#define NEW(type, id, task) ((struct type *)aic_msg_alloc((id), (task), DRV_TASK_ID, sizeof(struct type)))
#define ASK(p, cfm_id, cfm) rwnx_send_msg(&hw, (p), 1, (cfm_id), (cfm))

int rwnx_request_firmware_common(struct rwnx_hw *h, u32 **buf, const char *name) {
    (void)h; u8 *b = NULL; int n = ops.asset(ops.ctx, name, &b);
    if (n <= 0) { aic_log(LOGERROR, "falta el archivo %s", name); *buf = NULL; return 0; }
    int cut = opt.power_cut + c.cooled;
    if (cut > 0 && strstr(name, "userconfig"))        /* baja cada nivel de potencia de la tabla del fabricante */
        for (int i = 0; i + 4 < n; i++) if ((!i || b[i - 1] == '\n') && !memcmp(b + i, "lvl_", 4)) {
            while (i < n && b[i] != '=') i++;
            if (i + 2 < n && b[i + 1] >= '0' && b[i + 1] <= '9' && b[i + 2] >= '0' && b[i + 2] <= '9') { int v = (b[i + 1] - '0') * 10 + b[i + 2] - '0' - cut; if (v < 10) v = 10; b[i + 1] = (u8)('0' + v / 10); b[i + 2] = (u8)('0' + v % 10); }
        }
    *buf = (u32 *)(void *)b; return n;
}
void rwnx_release_firmware_common(u32 **buf) { free(*buf); *buf = NULL; }

/* Igual que rwnx_send_rf_calib_req, rama de 8800DC/DW */
int rwnx_send_rf_calib_req(struct rwnx_hw *h, struct mm_set_rf_calib_cfm *cfm) {
    (void)h; xtal_cap_conf_t x = {0}; struct mm_set_rf_calib_req *r = NEW(mm_set_rf_calib_req, MM_SET_RF_CALIB_REQ, TASK_MM);
    if (!r) return -ENOMEM;
    r->cal_cfg_24g = 0x0f8f; r->param_alpha = 0x0c34c008; r->bt_calib_param = 0x264203;
    get_userconfig_xtal_cap(&x);
    if (x.enable) { r->xtal_cap = x.xtal_cap; r->xtal_cap_fine = x.xtal_cap_fine; }
    return ASK(r, MM_SET_RF_CALIB_CFM, cfm);
}

/* ---------- arranque ---------- */
static int usb_config(void) {
    static const u32 tbl[][2] = {{0x40200028, 0x0021047e}, {0x40200024, 0x0000011d}};
    struct dbg_mem_read_cfm r; int e = rwnx_send_dbg_mem_read_req(&hw, 0x40200024, &r); if (e) return e;
    if ((r.memdata & 0xffff) == 0x119)
        for (size_t i = 0; i < ARRAY_SIZE(tbl); i++) if ((e = rwnx_send_dbg_mem_write_req(&hw, tbl[i][0], tbl[i][1]))) return e;
    return 0;
}

static const u16 ch2[] = {2412, 2417, 2422, 2427, 2432, 2437, 2442, 2447, 2452, 2457, 2462, 2467, 2472};
static const u16 ch5[] = {5180, 5200, 5220, 5240, 5260, 5280, 5300, 5320, 5500, 5520, 5540, 5560, 5580, 5600, 5620, 5640, 5660, 5680, 5700, 5720, 5745, 5765, 5785, 5805, 5825};
/* En los canales 12 y 13 y en los que comparten con radares solo se escucha, no se pregunta */
static struct mac_chan_def chan(u16 f) {
    struct mac_chan_def d = {.freq = f, .band = f > 3000 ? PHY_BAND_5G : PHY_BAND_2G4, .tx_power = 20};
    if (f == 2467 || f == 2472 || (f >= 5260 && f <= 5720)) d.flags = CHAN_NO_IR;
    return d;
}

/* Lo que dice saber hacer el firmware (mm_version_cfm.features), igual que rwnx_handle_dynparams */
static int send_me_config(u32 feat) {
    struct me_config_req *r = NEW(me_config_req, ME_CONFIG_REQ, TASK_ME); if (!r) return -ENOMEM;
    /* Resultado de rwnx_handle_dynparams para DC/DW: una antena, 40 MHz, LDPC, STBC y SGI */
    r->ht_supp = true; r->ht_cap.ht_capa_info = 0x0001 | 0x0002 | 0x0020 | 0x0040 | 0x0100 | 0x0800;
    r->ht_cap.a_mpdu_param = 3 | 7 << 2;
    r->ht_cap.mcs_rate[0] = 0xff; r->ht_cap.mcs_rate[4] = 1; r->ht_cap.mcs_rate[10] = 150; r->ht_cap.mcs_rate[12] = 1;
    r->he_supp = true; r->he_cap.mac_cap_info[2] = 0x02;
    static const u8 phy[] = {0x06, 0xe0, 0x2b, 0x58, 0x0d, 0xc0, 0xcf, 0x00, 0x02, 0x30, 0x00}, ppe[] = {0x18, 0x1c, 0x07};
    memcpy(r->he_cap.phy_cap_info, phy, sizeof phy); memcpy(r->he_cap.ppe_thres, ppe, sizeof ppe);
    r->he_cap.mcs_supp.rx_mcs_80 = 0xfffd; r->he_cap.mcs_supp.tx_mcs_80 = 0xfffe;   /* recibe hasta MCS 9 y envia hasta MCS 11 */
    r->he_cap.mcs_supp.rx_mcs_160 = r->he_cap.mcs_supp.tx_mcs_160 = 0xffff;
    r->he_cap.mcs_supp.rx_mcs_80p80 = r->he_cap.mcs_supp.tx_mcs_80p80 = 0xffff;
    if (feat & BIT(MM_FEAT_VHT_BIT)) {      /* WiFi 5: 256-QAM con routers que no son WiFi 6 */
        r->vht_supp = true; r->vht_cap.vht_capa_info = 0x0010 | 0x0100;
        if (feat & BIT(MM_FEAT_BFMEE_BIT)) { r->vht_cap.vht_capa_info |= 0x7000; if (feat & BIT(MM_FEAT_MU_MIMO_RX_BIT)) r->vht_cap.vht_capa_info |= 0x100000; }
        r->vht_cap.rx_mcs_map = r->vht_cap.tx_mcs_map = 0xfffe; r->vht_cap.rx_highest = r->vht_cap.tx_highest = 200;
    }
    /* Paquetes agrupados de hasta 7935 bytes solo si el firmware dice que puede */
    if (!((feat >> MM_AMSDU_MAX_SIZE_BIT0) & 3)) r->ht_cap.ht_capa_info &= (u16)~0x0800; else if (r->vht_supp) r->vht_cap.vht_capa_info |= 1;
    if (opt.only20) { r->ht_cap.ht_capa_info &= (u16)~(0x0002 | 0x0040); r->ht_cap.mcs_rate[4] = 0; r->ht_cap.mcs_rate[10] = 72; r->he_cap.phy_cap_info[0] &= (u8)~0x02; }
    if (opt.max_gen && opt.max_gen < 6) { r->he_supp = false; memset(&r->he_cap, 0, sizeof r->he_cap); }
    if (opt.max_gen == 4) { r->vht_supp = false; memset(&r->vht_cap, 0, sizeof r->vht_cap); }
    r->ps_on = true; r->tx_lft = 1000; r->ant_div_on = true; r->phy_bw_max = opt.only20 ? PHY_CHNL_BW_20 : PHY_CHNL_BW_40;
    return ASK(r, ME_CONFIG_CFM, NULL);
}
static int send_chan_config(void) {
    struct me_chan_config_req *r = NEW(me_chan_config_req, ME_CHAN_CONFIG_REQ, TASK_ME); if (!r) return -ENOMEM;
    for (size_t i = 0; i < ARRAY_SIZE(ch2); i++) r->chan2G4[r->chan2G4_cnt++] = chan(ch2[i]);
    if (c.band5) for (size_t i = 0; i < ARRAY_SIZE(ch5); i++) r->chan5G[r->chan5G_cnt++] = chan(ch5[i]);
    return ASK(r, ME_CHAN_CONFIG_CFM, NULL);
}

static int load_firmware(void) {
    int e; if ((e = aicwf_plat_patch_load_8800dc(&hw))) return e;
    aicwf_patch_config_8800dc(&hw);
    if (usb_dead) return -EIO;
    if (chip_sub_id >= 1) { step(5, "Calibrando la antena"); if ((e = aicwf_dpd_calib_8800dc(&hw, &dpd_res))) return e; }
    if (udev.chipid == PRODUCT_ID_AIC8800DW) rwnx_plat_userconfig_load_8800dw(&hw); else rwnx_plat_userconfig_load_8800dc(&hw);
    return 0;
}

/* Sin ahorro de energia la radio no se duerme entre paquetes: da mas velocidad y menos cortes */
static void set_power_save(void) {
    struct me_set_ps_mode_req *ps = NEW(me_set_ps_mode_req, ME_SET_PS_MODE_REQ, TASK_ME);
    if (ps) { ps->ps_state = opt.power_save && !c.apx && !latido_ms ? MM_PS_MODE_ON_DYN : MM_PS_MODE_OFF; if (ASK(ps, ME_SET_PS_MODE_CFM, NULL)) aic_log(LOGINFO, "sin control del ahorro de energia"); }
}
static int bring_up(void) {
    struct dbg_mem_read_cfm r; struct mm_set_stack_start_cfm ss; struct mm_get_fw_version_cfm fv; struct mm_set_rf_calib_cfm rf;
    struct mm_get_mac_addr_cfm mac; struct mm_version_cfm ver; int e;
    step(1, "Saludando al adaptador");
    if ((e = usb_config())) return E_NO_ANSWER;
    step(2, "Identificando el chip");
    chip_mcu_id = 0; chip_id = 0; chip_sub_id = 0xee;
    system_config_8800dc(&hw);
    aic_log(LOGINFO, "chip_id=%02x sub=%02x mcu=%d", chip_id, chip_sub_id, chip_mcu_id);
    if (chip_sub_id > 2) return usb_dead ? E_NO_ANSWER : E_CHIP;
    step(3, "Cargando el firmware");
    if ((e = load_firmware())) return E_FIRMWARE;
    step(6, "Arrancando el firmware");
    if (chip_sub_id < 2 && rwnx_send_dbg_mem_mask_write_req(&hw, 0x4010300c, 1, 1)) return E_FIRMWARE;
    if (rwnx_send_dbg_mem_read_req(&hw, RAM_LMAC_FW_ADDR, &r) ||
        rwnx_send_dbg_start_app_req(&hw, RAM_LMAC_FW_ADDR, HOST_START_APP_DUMMY)) return E_FIRMWARE;
    if (rwnx_send_set_stack_start_req(&hw, 1, 0, 0, 0, &ss)) return E_FIRMWARE;
    c.band5 = ss.is_5g_support; inf.vendedor = ss.vendor_info;
    if (!rwnx_send_get_fw_version_req(&hw, &fv)) snprintf(inf.fw, sizeof inf.fw, "%.*s", (int)sizeof fv.fw_version - 1, (char *)fv.fw_version), aic_log(LOGINFO, "firmware %.*s, 5 GHz: %s", (int)sizeof fv.fw_version - 1, (char *)fv.fw_version, c.band5 ? "si" : "no");
    step(7, "Ajustando la radio");
    if (aicwf_set_rf_config_8800dc(&hw, &rf)) return E_FIRMWARE;
    if (rwnx_send_get_macaddr_req(&hw, &mac)) return E_FIRMWARE;
    pthread_mutex_lock(&link_mx);
    if (mac.mac_addr[0] | mac.mac_addr[1] | mac.mac_addr[2] | mac.mac_addr[3]) memcpy(lk.mac, mac.mac_addr, 6);
    else { random_bytes(lk.mac, 6); lk.mac[0] = (u8)((lk.mac[0] & 0xfc) | 2); }
    if (opt.random_mac) { random_bytes(lk.mac, 6); lk.mac[0] = (u8)(lk.mac[0] | 2); }
    lk.mac[0] &= 0xfe; memcpy(mac_fabrica, lk.mac, 6);
    pthread_mutex_unlock(&link_mx);
    step(8, "Configurando");
    if (rwnx_send_reset(&hw) || rwnx_send_version_req(&hw, &ver)) return E_FIRMWARE;
    aic_log(LOGINFO, "funciones del firmware 0x%08x, radio 0x%08x", ver.features, ver.version_phy_1);
    inf.feat = ver.features;
    if (send_me_config(ver.features) || send_chan_config()) return E_FIRMWARE;
    step(9, "Encendiendo la interfaz");
    struct mm_start_req *st = NEW(mm_start_req, MM_START_REQ, TASK_MM); if (!st) return E_FIRMWARE;
    st->uapsd_timeout = 300; st->lp_clk_accuracy = 20;
    if (ASK(st, MM_START_CFM, NULL)) return E_FIRMWARE;
    if (rwnx_send_dbg_mem_mask_write_req(&hw, 0x4033b300, 0xff, 0x0e) || rwnx_send_coex_req(&hw, 0, 1)) return E_FIRMWARE;
    struct mm_add_if_req *ai = NEW(mm_add_if_req, MM_ADD_IF_REQ, TASK_MM); struct mm_add_if_cfm ac; if (!ai) return E_FIRMWARE;
    ai->type = MM_STA; memcpy(ai->addr.array, lk.mac, 6);
    if (ASK(ai, MM_ADD_IF_CFM, &ac) || ac.status) return E_FIRMWARE;
    lk.vif = ac.inst_nbr;
    set_power_save();
    step(10, "Listo");
    return E_NONE;
}

/* ---------- busqueda de redes ---------- */
static const u8 *find_ie(const u8 *p, size_t n, int id, const u8 *oui4) {
    while (n >= 2 && (size_t)p[1] + 2 <= n) {
        if (p[0] == id && (!oui4 || (p[1] >= 4 && !memcmp(p + 2, oui4, 4)))) return p;
        n -= p[1] + 2u; p += p[1] + 2u;
    }
    return NULL;
}
static void classify(struct bss *b, const u8 *ie, size_t n, bool privacy) {
    static const u8 wpa1[4] = {0, 0x50, 0xf2, 1};
    const u8 *r = find_ie(ie, n, 48, NULL); b->group = GROUP_CCMP;
    if (!r) { b->sec = !privacy && !find_ie(ie, n, 221, wpa1) ? SEC_OPEN : SEC_OTHER; return; }
    const u8 *p = r + 2, *end = p + r[1]; bool ccmp = false, psk = false, psk2 = false, sae = false, ent = false, need_pmf = false, bip = true;
    b->sec = SEC_OTHER;
    if (end - p < 8) return;
    b->group = p[5]; p += 6;
    unsigned k = p[0] | p[1] << 8; p += 2; if ((size_t)(end - p) < k * 4u) return;
    for (; k; k--, p += 4) if (!memcmp(p, "\x00\x0f\xac\x04", 4)) ccmp = true;
    if (end - p < 2) return;
    k = p[0] | p[1] << 8; p += 2; if ((size_t)(end - p) < k * 4u) return;
    for (; k; k--, p += 4) if (!memcmp(p, "\x00\x0f\xac", 3)) {
        if (p[3] == 2) psk = true; else if (p[3] == 6) psk2 = true; else if (p[3] == 8) sae = true; else if (p[3] == 1 || p[3] == 3 || p[3] == 5) ent = true;
    }
    if (end - p >= 2) { need_pmf = p[0] & 0x40; p += 2; }
    if (end - p >= 2) { k = p[0] | p[1] << 8; p += 2; if ((size_t)(end - p) >= k * 16u + 4) bip = !memcmp(p + k * 16u, "\x00\x0f\xac\x06", 4); }
    /* 123 entre las velocidades: solo acepta la variante nueva de WPA3, que no manejamos */
    bool h2e = false; for (int id = 1; id <= 50; id += 49) { const u8 *v = find_ie(ie, n, id, NULL); for (int i = 0; v && i < v[1]; i++) if ((v[2 + i] & 0x7f) == 123) h2e = true; }
    if (psk && ccmp && !need_pmf && (b->group == GROUP_CCMP || b->group == GROUP_TKIP)) b->sec = SEC_WPA2, b->akm = 2;
    else if (sae && ccmp && bip && !h2e && b->group == GROUP_CCMP) b->sec = SEC_WPA3_ONLY, b->akm = 8, b->pmf = true;
    else if (psk2 && ccmp && bip && b->group == GROUP_CCMP) b->sec = SEC_WPA2, b->akm = 6, b->pmf = need_pmf;
    else if (ent) b->sec = SEC_ENTERPRISE;
}
static void on_scan_result(const u8 *p, size_t n) {
    const struct scanu_result_ind *r = (const void *)p; const size_t head = offsetof(struct scanu_result_ind, payload);
    if (n < head + 36) return;
    size_t len = r->length; if (len > n - head) len = n - head;
    if (len < 36) return;
    const u8 *f = p + head, *ie = f + 36; size_t il = len - 36; struct bss b = {0};
    memcpy(b.bssid, f + 16, 6); b.freq = r->center_freq; b.rssi = r->rssi;
    const u8 *s = find_ie(ie, il, 0, NULL); if (s && s[1] <= 32) { b.ssid_len = s[1]; memcpy(b.ssid, s + 2, s[1]); }
    bool blank = true; for (int i = 0; i < b.ssid_len; i++) if (b.ssid[i]) blank = false;
    if (blank) b.ssid_len = 0;
    classify(&b, ie, il, f[34] & 0x10);
    b.gen = find_ie(ie, il, 45, NULL) ? 4 : 0; if (b.freq > 3000 && find_ie(ie, il, 191, NULL)) b.gen = 5;
    for (const u8 *x = ie; (x = find_ie(x, il - (size_t)(x - ie), 255, NULL)); x += x[1] + 2) if (x[1] && x[2] == 35) { b.gen = 6; break; }
    /* En 2.4 GHz se cuela el anuncio de canales vecinos: el canal bueno es el que dice el propio router */
    if (b.freq < 3000) { const u8 *q = find_ie(ie, il, 3, NULL); int ch = q && q[1] ? q[2] : 0; if (!ch && (q = find_ie(ie, il, 61, NULL)) && q[1]) ch = q[2]; if (ch >= 1 && ch <= 13) b.freq = (u16)(2407 + 5 * ch); else if (ch == 14) b.freq = 2484; }
    for (int k = 7; k >= 0; k--) b.tsf = b.tsf << 8 | f[24 + k];
    b.tsf_at = now_ms(); b.interval = (u16)(f[32] | f[33] << 8); b.width = 20; b.nss = 1;
    const u8 *x = find_ie(ie, il, 45, NULL); if (x && x[1] >= 7) for (int k = 1; k < 4; k++) if (x[5 + k]) b.nss = (u8)(k + 1);
    if (x && x[1] >= 2) { unsigned h = x[2] | x[3] << 8; b.can40 = h & 2; b.picky = h & 0x4000; }
    if ((x = find_ie(ie, il, 61, NULL)) && x[1] >= 2) { if ((x[3] & 4) && (x[3] & 3)) { b.width = 40; b.side = x[3] & 3; } }
    if (((x = find_ie(ie, il, 127, NULL)) && x[1] >= 1 && (x[2] & 1)) || find_ie(ie, il, 74, NULL)) b.coex = true;       /* cede ante los vecinos, como pide la norma */
    if (b.freq > 3000 && (x = find_ie(ie, il, 192, NULL)) && x[1] >= 3 && x[2]) b.width = x[2] > 1 || (x[4] && x[4] != x[3]) ? 160 : 80;
    if ((x = find_ie(ie, il, 11, NULL)) && x[1] >= 5) { b.stations = (u16)(x[2] | x[3] << 8); b.load = (u8)(1 + x[4] * 100 / 255); }
    if ((x = find_ie(ie, il, 221, (const u8 *)"\x00\x50\xf2\x02")) && x[1] >= 24) { b.wmm = true; b.vi_acm = x[2 + 8 + 8] & 0x10; }
    pthread_mutex_lock(&list_mx);
    int i; for (i = 0; i < n_list; i++) if (!memcmp(list[i].bssid, b.bssid, 6)) break;
    /* Cada busqueda oye varias veces al mismo router: se promedia, y eso quita los brincos de una sola lectura */
    b.heard = 1; b.rssi_sum = b.rssi; if (i < n_list && list[i].heard < 200) { b.heard = (u8)(list[i].heard + 1); b.rssi_sum = list[i].rssi_sum + b.rssi; b.rssi = (s8)((b.rssi_sum - b.heard / 2) / b.heard); }
    if (c.associated && !memcmp(b.bssid, c.cur.bssid, 6)) { c.cur.width = b.width; c.cur.side = b.side; c.cur.can40 = b.can40; c.cur.picky = b.picky; c.cur.coex = b.coex; c.cur.load = b.load; c.cur.stations = b.stations; c.cur.tsf = b.tsf; c.cur.tsf_at = b.tsf_at; }
    if (i < n_list) { if (!b.ssid_len && list[i].ssid_len) { memcpy(b.ssid, list[i].ssid, 32); b.ssid_len = list[i].ssid_len; } list[i] = b; }
    else if (n_list < (int)ARRAY_SIZE(list)) list[n_list++] = b;
    pthread_mutex_unlock(&list_mx);
}
static void report_scan(void) {
    static char out[ARRAY_SIZE(list) * 160 + 1]; size_t n = 0; out[0] = 0;
    pthread_mutex_lock(&list_mx);
    for (int i = 0; i < n_list; i++) {
        struct bss *b = &list[i];
        n += (size_t)snprintf(out + n, sizeof out - n, "%02x:%02x:%02x:%02x:%02x:%02x|%d|%d|%d|", b->bssid[0], b->bssid[1], b->bssid[2], b->bssid[3], b->bssid[4], b->bssid[5], b->freq, b->rssi, b->sec);
        for (int k = 0; k < b->ssid_len; k++) n += (size_t)snprintf(out + n, sizeof out - n, "%02x", b->ssid[k]);
        n += (size_t)snprintf(out + n, sizeof out - n, "|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d\n", b->gen, b->width, b->side, b->load - 1, b->stations, b->nss, b->wmm, b->can40, b->picky, b->coex);
    }
    int found = n_list; pthread_mutex_unlock(&list_mx);
    aic_log(LOGINFO, "busqueda terminada: %d redes", found);
    if (ops.scan) ops.scan(ops.ctx, out);
}
static int start_scan(bool for_connect, bool more) {
    struct scanu_start_req *r = NEW(scanu_start_req, SCANU_START_REQ, TASK_SCANU); if (!r) return -ENOMEM;
    if (!more) { pthread_mutex_lock(&list_mx); n_list = 0; pthread_mutex_unlock(&list_mx); }
    r->duration = for_connect ? 0 : 110000;          /* lo que tarda un router en anunciarse */
    r->vif_idx = lk.vif; memset(r->bssid.array, 0xff, 6); r->ssid_cnt = 1;      /* un SSID vacio pregunta por todas */
    if (for_connect) { r->ssid[1].length = (u8)c.ssid_len; memcpy(r->ssid[1].array, c.ssid, c.ssid_len); r->ssid_cnt = 2; }
    for (size_t i = 0; i < ARRAY_SIZE(ch2); i++) r->chan[r->chan_cnt++] = chan(ch2[i]);
    if (c.band5) for (size_t i = 0; i < ARRAY_SIZE(ch5); i++) r->chan[r->chan_cnt++] = chan(ch5[i]);
    c.scanning = true; c.scan_for_connect = for_connect; c.scan_deadline = now_ms() + 15000;
    int e = ASK(r, SCANU_START_CFM_ADDTIONAL, NULL);
    if (e) c.scanning = false;
    return e;
}

/* Solo el canal del router: para saber si ya ofrece 40 MHz sin dejar la red mas que un instante */
static void peek(void) {
    struct scanu_start_req *r = NEW(scanu_start_req, SCANU_START_REQ, TASK_SCANU); if (!r) return;
    pthread_mutex_lock(&list_mx); for (int i = 0; i < n_list; i++) if (!memcmp(list[i].bssid, c.cur.bssid, 6)) list[i].heard = 0; pthread_mutex_unlock(&list_mx);
    r->vif_idx = lk.vif; memcpy(r->bssid.array, c.cur.bssid, 6); r->ssid_cnt = 1; r->ssid[0].length = (u8)c.ssid_len; memcpy(r->ssid[0].array, c.ssid, c.ssid_len);
    r->chan[r->chan_cnt++] = chan(c.cur.freq); r->duration = 110000;
    c.scanning = c.peeking = true; c.scan_for_connect = false; c.scan_deadline = now_ms() + 5000;
    if (ASK(r, SCANU_START_CFM_ADDTIONAL, NULL)) c.scanning = c.peeking = false;
}

/* ---------- envio de tramas ---------- */
static int send_frame(const u8 dst[6], u16 type, const u8 *body, size_t len, u32 confirm, bool urgent) {
    u8 b[2048]; struct txdesc_api d; size_t n = 4 + sizeof d + len;
    if (n + 4 > sizeof b) return -1;
    memset(&d, 0, sizeof d);
    pthread_mutex_lock(&link_mx);
    if (!lk.assoc) { pthread_mutex_unlock(&link_mx); return -1; }
    d.host.packet_len = (u16)len; d.host.status_desc_addr = confirm;
    memcpy(&d.host.eth_dest_addr, dst, 6); memcpy(&d.host.eth_src_addr, lk.mac, 6);
    d.host.ethertype = htons(type); d.host.ac = urgent && lk.qos ? 2 : 1; d.host.tid = !lk.qos ? 0xff : urgent ? 5 : 0; d.host.vif_idx = lk.vif; d.host.staid = lk.sta;
    pthread_mutex_unlock(&link_mx);
    memcpy(b + 4, &d, sizeof d); memcpy(b + 4 + sizeof d, body, len);
    if (confirm) while (n & 3) b[n++] = 0;
    b[0] = (u8)n; b[1] = (u8)((n >> 8) & 0x0f); b[2] = 1; b[3] = 0;
    return usb_dead ? -1 : ops.usb_tx(ops.ctx, 0, b, n);
}
/* Trama de administracion (con su cabecera 802.11), como rwnx_start_mgmt_xmit */
static int send_mgmt(u8 vif, const u8 *f, size_t len) {
    u8 b[1024]; struct txdesc_api d; size_t n = 4 + sizeof d + len; if (n > sizeof b) return -1;
    memset(&d, 0, sizeof d); d.host.packet_len = (u16)len; d.host.ac = 3; d.host.tid = 0xff; d.host.vif_idx = vif; d.host.staid = 0xff; d.host.flags = 1 << 3;
    memcpy(b + 4, &d, sizeof d); memcpy(b + 4 + sizeof d, f, len); b[0] = (u8)n; b[1] = (u8)((n >> 8) & 0x0f); b[2] = 1; b[3] = 0;
    return usb_dead ? -1 : ops.usb_tx(ops.ctx, 0, b, n);
}
/* EAPOL: se espera a que el chip diga que ya salio al aire */
static void send_eapol(const struct wpa_out *o) {
    u32 idx = c.cfm_seq++ & 0x3fffffff;
    pthread_mutex_lock(&cmd_mx); txcfm_done = false; txcfm_last = idx; pthread_mutex_unlock(&cmd_mx);
    if (send_frame(lk.bssid, ETH_PAE, o->buf, o->len, 1u << 31 | idx, false)) return;
    pthread_mutex_lock(&cmd_mx);
    struct timespec t = at_ms(now_ms() + 300);
    while (!txcfm_done && !usb_dead) if (pthread_cond_timedwait(&cmd_cv, &cmd_mx, &t)) break;
    if (!txcfm_done) aic_log(LOGERROR, "el chip no confirmo la trama EAPOL");
    pthread_mutex_unlock(&cmd_mx);
}
/* Como punto de acceso: a un aparato en particular o a todos */
static int send_ap(int sta, const u8 dst[6], const u8 src[6], uint16_t type, const u8 *body, size_t len, bool qos, bool mas) {
    u8 b[2048]; struct txdesc_api d; size_t n = 4 + sizeof d + len; if (n + 4 > sizeof b) return -1;
    memset(&d, 0, sizeof d); d.host.packet_len = (u16)len; memcpy(&d.host.eth_dest_addr, dst, 6); memcpy(&d.host.eth_src_addr, src, 6);
    d.host.ethertype = htons(type); d.host.ac = 1; d.host.tid = qos ? 0 : 0xff; d.host.vif_idx = ap_vif; d.host.staid = (u8)sta; if (mas) d.host.flags = 1 << 2;
    memcpy(b + 4, &d, sizeof d); memcpy(b + 4 + sizeof d, body, len); b[0] = (u8)n; b[1] = (u8)((n >> 8) & 0x0f); b[2] = 1; b[3] = 0;
    if (!ap_junto) { pthread_mutex_lock(&link_mx); n_tx += len; p_tx++; pthread_mutex_unlock(&link_mx); }      /* recibiendo y repartiendo, eso ya se conto al llegar del router */
    return usb_dead ? -1 : ops.usb_tx(ops.ctx, 2, b, n);
}
static const u8 BCAST[6] = {0xff, 0xff, 0xff, 0xff, 0xff, 0xff};
static void send_arp(int op, const u8 *dmac, uint32_t dip) {
    u8 b[28]; arp_build(b, op, lk.mac, lk.ip.ip, op == 1 ? NULL : dmac, dip); send_frame(op == 1 ? BCAST : dmac, ETH_ARP, b, 28, 0, false);
}
static void arp_learn(uint32_t ip, const u8 mac[6]) {        /* con link_mx */
    int o = 0; for (int i = 0; i < (int)ARRAY_SIZE(lk.arp); i++) { if (lk.arp[i].ip == ip) { o = i; break; } if (lk.arp[i].seen < lk.arp[o].seen && lk.arp[i].ip != lk.ip.gw) o = i; }
    lk.arp[o].ip = ip; memcpy(lk.arp[o].mac, mac, 6); lk.arp[o].seen = now_ms();
}
static bool arp_find(uint32_t ip, u8 mac[6], bool *ask) {    /* con link_mx */
    int64_t t = now_ms(); *ask = true; int freei = -1;
    for (int i = 0; i < (int)ARRAY_SIZE(lk.arp); i++) {
        struct arp_entry *a = &lk.arp[i];
        if (a->ip == ip) {
            *ask = t - a->asked > 1000 && (!a->seen || t - a->seen > 60000); if (*ask) a->asked = t;
            if (!a->seen) return false;
            memcpy(mac, a->mac, 6); return true;
        }
        if (!a->ip) freei = i;
    }
    if (freei >= 0) { lk.arp[freei].ip = ip; lk.arp[freei].asked = t; lk.arp[freei].seen = 0; }
    return false;
}

static struct nd_entry *nd_get(const u8 ip[16], bool make) {      /* con link_mx */
    struct nd_entry *o = &lk.nd[0]; for (int i = 0; i < (int)ARRAY_SIZE(lk.nd); i++) { struct nd_entry *a = &lk.nd[i]; if ((a->seen || a->asked) && !memcmp(a->ip, ip, 16)) return a; if (memcmp(a->ip, lk.gw6, 16) && (a->seen > a->asked ? a->seen : a->asked) < (o->seen > o->asked ? o->seen : o->asked)) o = a; }
    if (!make) return NULL;
    memset(o, 0, sizeof *o); memcpy(o->ip, ip, 16); return o;
}
static void send6(const u8 *p, size_t n) { u8 m[6]; if (n) { mac6(p + 24, m); send_frame(m, ETH_IP6, p, n, 0, false); } }
static void send_ip6(const u8 *p, size_t len) {
    if (len < 40) return;
    const u8 *dst = p + 24, *hop = dst; u8 mac[6]; bool ask = false, ok = true, near = (dst[0] == 0xfe && (dst[1] & 0xc0) == 0x80); int64_t t = now_ms();
    pthread_mutex_lock(&link_mx); if (!lk.online || !lk.v6) { pthread_mutex_unlock(&link_mx); return; }
    if (dst[0] == 0xff) mac6(dst, mac);
    else {
        if (!near && memcmp(dst, lk.addr, 8)) hop = lk.gw6;
        struct nd_entry *a = nd_get(hop, true); ask = t - a->asked > 1000 && (!a->seen || t - a->seen > 60000); if (ask) a->asked = t;
        ok = a->seen; memcpy(mac, a->mac, 6);
    }
    if (ok) { n_tx += len; p_tx++; }
    bool urgent = opt.priority && lk.vi_ok && is_urgent(p, len); u8 q[80], h[16]; memcpy(h, hop, 16); u8 yo[16]; memcpy(yo, lk.addr, 16); pthread_mutex_unlock(&link_mx);
    if (ask) send6(q, nd_ns(q, sizeof q, yo, lk.mac, h));
    if (ok) send_frame(mac, ETH_IP6, p, len, 0, urgent);
}
void drv_send_ip(const u8 *p, size_t len) {
    if (len && p[0] >> 4 == 6) { send_ip6(p, len); return; }
    if (len < 20 || p[0] >> 4 != 4) return;
    uint32_t dst, mask, hop; memcpy(&dst, p + 16, 4); u8 mac[6]; bool ask = false, ok = true;
    pthread_mutex_lock(&link_mx);
    if (!lk.online) { pthread_mutex_unlock(&link_mx); return; }
    mask = htonl(lk.ip.prefix ? 0xffffffffu << (32 - lk.ip.prefix) : 0);
    hop = (dst & mask) == (lk.ip.ip & mask) || !lk.ip.gw ? dst : lk.ip.gw;
    if (dst == 0xffffffff || ((dst & mask) == (lk.ip.ip & mask) && (dst | mask) == 0xffffffff)) memset(mac, 0xff, 6);
    else if (p[16] >= 224 && p[16] < 240) { mac[0] = 1; mac[1] = 0; mac[2] = 0x5e; mac[3] = p[17] & 0x7f; mac[4] = p[18]; mac[5] = p[19]; }
    else ok = arp_find(hop, mac, &ask);
    if (ok) { n_tx += len; p_tx++; ultimo_tx = now_ms(); }
    bool urgent = opt.priority && lk.vi_ok && is_urgent(p, len);
    pthread_mutex_unlock(&link_mx);
    if (ask) send_arp(1, NULL, hop);
    if (ok) send_frame(mac, ETH_IP, p, len, 0, urgent);
}

/* ---------- recepcion de tramas (hilo USB) ---------- */
static bool es_latido(const u8 *p, size_t n);
static void deliver6(const u8 *p, size_t n) {
    if (n < 40 || p[0] >> 4 != 6 || !opt.ipv6) return;
    size_t tot = 40 + be16(p + 4); if (tot > n) return;
    int t = nd_type(p, tot); u8 m[6], q[80];
    if (t == ND_RA) { post(EV_RA, p, tot); return; }
    if (t == ND_NS) {
        const u8 *o = p + 48; pthread_mutex_lock(&link_mx); bool mine = (lk.v6 && !memcmp(o, lk.addr, 16)) || !memcmp(o, lk.ll, 16); bool has = nd_mac(p, tot, 1, m);
        if (mine && has && p[8]) { struct nd_entry *a = nd_get(p + 8, true); memcpy(a->mac, m, 6); a->seen = now_ms(); } pthread_mutex_unlock(&link_mx);
        if (mine && has && p[8]) send_frame(m, ETH_IP6, q, nd_na(q, sizeof q, o, lk.mac, p + 8, true), 0, false);
        return;
    }
    if (t == ND_NA) {
        if (!nd_mac(p, tot, 2, m)) return;
        pthread_mutex_lock(&link_mx); struct nd_entry *a = nd_get(p + 48, false); if (a) { memcpy(a->mac, m, 6); a->seen = now_ms(); } pthread_mutex_unlock(&link_mx); return;
    }
    pthread_mutex_lock(&link_mx); bool on = lk.online && lk.v6 && !memcmp(p + 24, lk.addr, 16); if (on) { n_rx += tot; p_rx++; last_good = now_ms(); } pthread_mutex_unlock(&link_mx);
    if (on && ops.packet) ops.packet(ops.ctx, p, tot);
}
static void deliver(u16 type, const u8 *p, size_t n) {
    if (type == ETH_PAE) { post(EV_EAPOL, p, n > 512 ? 512 : n); return; }
    if (type == ETH_ARP && n >= 28) {
        uint32_t sip, tip; memcpy(&sip, p + 14, 4); memcpy(&tip, p + 24, 4); u8 smac[6]; memcpy(smac, p + 8, 6);
        pthread_mutex_lock(&link_mx); bool mine = lk.ip.ip && tip == lk.ip.ip;
        if (mine && sip && finding && memcmp(smac, lk.mac, 6)) {
            int k = 0; while (k < n_hosts && hosts[k].ip != sip) k++;
            if (k < (int)ARRAY_SIZE(hosts)) { hosts[k].ip = sip; memcpy(hosts[k].mac, smac, 6); if (k == n_hosts) n_hosts++; }
        }
        if (sip && sip == lk.ip.ip && memcmp(smac, lk.mac, 6)) ip_repetida = true;
        if (mine && sip) { arp_learn(sip, smac); last_good = now_ms(); }
        pthread_mutex_unlock(&link_mx);
        if (mine && be16(p + 6) == 1) send_arp(2, smac, sip);
        return;
    }
    if (type == ETH_IP6) { deliver6(p, n); return; }
    if (type != ETH_IP || n < 20 || p[0] >> 4 != 4) return;
    size_t tot = be16(p + 2); if (tot < 20 || tot > n) return;
    if (is_dhcp_reply(p, tot)) { post(EV_DHCP, p, tot); return; }
    pthread_mutex_lock(&link_mx); bool on = lk.online; if (on) { n_rx += tot; p_rx++; if (p[16] < 224) last_good = now_ms(); } pthread_mutex_unlock(&link_mx);
    if (latido_ms && es_latido(p, tot)) return;
    if (on && ops.packet) ops.packet(ops.ctx, p, tot);
}
/* f apunta a la carga: [tipo][datos] para una trama normal, o a las subtramas de un A-MSDU */
/* Lo que manda un aparato conectado a nuestra red: [destino][origen][carga] */
static void deliver_ap(const u8 *da, const u8 *sa, u16 type, const u8 *p, size_t n) {
    if (!ap_junto) { pthread_mutex_lock(&link_mx); n_rx += n; p_rx++; pthread_mutex_unlock(&link_mx); }
    if (ap_llega(sa, da, type, p, n) && n <= 512) { u8 b[518]; memcpy(b, sa, 6); memcpy(b + 6, p, n); post(EV_AP_EAPOL, b, n + 6); }
}
static void deliver_msdu(const u8 *f, size_t n, bool amsdu) {
    if (rx_ap) {
        if (n < 14) return;
        u8 sa[6]; memcpy(sa, f + 6, 6); if (!amsdu) { deliver_ap(f, sa, (u16)be16(f + 12), f + 14, n - 14); return; }
        f += 12; n -= 12; while (n > 16) { size_t sl = be16(f + 12); if (sl < 8 || sl + 14 > n) break; deliver_ap(f, sa, (u16)be16(f + 20), f + 22, sl - 8); size_t a = (sl + 14 + 3) & ~(size_t)3; if (a >= n) break; f += a; n -= a; }
        return;
    }
    if (!amsdu) { if (n > 2) deliver((u16)be16(f), f + 2, n - 2); return; }
    while (n > 16) {
        size_t sl = be16(f + 12); if (sl < 8 || sl + 14 > n) break;
        deliver((u16)be16(f + 20), f + 22, sl - 8);
        size_t a = (sl + 14 + 3) & ~(size_t)3; if (a >= n) break;
        f += a; n -= a;
    }
}
static bool sn_less(u16 a, u16 b) { return ((a - b) & 0xfff) > 2048; }
static void reord_pop(struct reord_tid *t) {
    rx_ap = t->ap;
    int i = t->next & 63;
    if (t->slot[i].f && t->slot[i].sn == t->next) { deliver_msdu(t->slot[i].f, t->slot[i].len, t->slot[i].amsdu); free(t->slot[i].f); t->slot[i].f = NULL; t->count--; }
    else n_lost++;
    t->next = (t->next + 1) & 0xfff;
}
static void reord_run(struct reord_tid *t) { while (t->count) { int i = t->next & 63; if (!t->slot[i].f || t->slot[i].sn != t->next) break; reord_pop(t); } }
static void reord_flush(struct reord_tid *t) { for (int k = 0; k < 64 && t->count; k++) reord_pop(t); t->on = false; }
static void reord_clear(struct reord_tid *v) { for (int i = 0; i < 8; i++) { for (int k = 0; k < 64; k++) free(v[i].slot[k].f); memset(&v[i], 0, sizeof v[i]); } }
static void reord_reset(void) { reord_clear(tids); }
/* Cuanto se espera a un paquete que falta antes de entregar los que ya llegaron. Lo repetido por aire llega en menos de 10 ms; esperar de mas se siente como un brinco de ping */
static int espera_orden(void) { return latido_ms ? 18 : 30; }
static void reord_in(struct reord_tid *t, u16 sn, const u8 *f, size_t n, bool amsdu) {
    rx_ap = t->ap; if (!t->on) { t->on = true; t->next = sn; }
    if (sn_less(sn, t->next)) { n_late++; deliver_msdu(f, n, amsdu); return; }
    while (((sn - t->next) & 0xfff) >= 64) { if (!t->count) t->next = (sn - 63) & 0xfff; else reord_pop(t); }
    int i = sn & 63;
    if (sn == t->next) { deliver_msdu(f, n, amsdu); t->next = (t->next + 1) & 0xfff; }
    else if (!t->slot[i].f) {
        u8 *cp = malloc(n); if (!cp) return;
        memcpy(cp, f, n); t->slot[i].f = cp; t->slot[i].len = (u16)n; t->slot[i].sn = sn; t->slot[i].amsdu = amsdu;
        if (!t->count++) t->deadline = now_ms() + espera_orden();
    }
    int before = t->count; reord_run(t); if (t->count && t->count != before) t->deadline = now_ms() + espera_orden();
}
static void reord_late(struct reord_tid *v, int64_t t) {
    for (int i = 0; i < 8; i++) if (v[i].count && t >= v[i].deadline) {
        while (v[i].count && !(v[i].slot[v[i].next & 63].f && v[i].slot[v[i].next & 63].sn == v[i].next)) reord_pop(&v[i]);
        reord_run(&v[i]); v[i].deadline = t + espera_orden();
    }
}
/* El modem de datos apaga su antena entre paquete y paquete, y volver a prenderla cuesta de 40 a 150 ms: ese es el brinco.
 * Un paquete chiquito que se muere a los tres saltos (no molesta a nadie) lo mantiene despierto */
enum { SELLO = 0x4c57 };
static void late(int64_t t) {
    static uint16_t k; if (!latido_ms || t - ultimo_tx < latido_ms) return;
    pthread_mutex_lock(&link_mx); bool on = lk.online; uint32_t yo = lk.ip.ip; pthread_mutex_unlock(&link_mx); if (!on || !yo) return;
    u8 p[32] = {0x45, 0, 0, 32, 0, 0, 0, 0, 3, 1}; static const u8 a[4] = {1, 1, 1, 1}; memcpy(p + 12, &yo, 4); memcpy(p + 16, a, 4); p[20] = 8; p[24] = SELLO >> 8; p[25] = SELLO & 255; p[26] = (u8)(k >> 8); p[27] = (u8)k++;
    for (int h = 0; h < 2; h++) { u8 *q = p + (h ? 20 : 0); u32 s = 0; for (int i = 0; i < (h ? 12 : 20); i += 2) s += be16(q + i); while (s >> 16) s = (s & 0xffff) + (s >> 16); s = ~s; u8 *w = p + (h ? 22 : 10); w[0] = (u8)(s >> 8); w[1] = (u8)s; }
    ultimo_tx = t; drv_send_ip(p, sizeof p);
}
/* Lo que contesten a un latido no le interesa a ninguna app */
static bool es_latido(const u8 *p, size_t n) {
    size_t h = (size_t)(p[0] & 15) * 4; if (p[9] != 1 || n < h + 8) return false;
    const u8 *q = p + h; if (!q[0]) return be16(q + 4) == SELLO;
    if (q[0] != 11 || n < h + 8 + 28) return false;
    const u8 *d = q + 8; return d[0] == 0x45 && d[9] == 1 && be16(d + 24) == SELLO;
}
void drv_usb_tick(void) {
    static bool was; pthread_mutex_lock(&link_mx); bool as = lk.assoc; pthread_mutex_unlock(&link_mx);
    if (was && !as) reord_reset();
    was = as; int64_t t = now_ms(); late(t);
    reord_late(tids, t); if (ap_on) for (int i = 0; i < 32; i++) reord_late(ap_tids[i], t);
}

/* Generacion, ancho y Mbps en un solo numero; 0 si no se reconoce */
static int pack_rate(int gen, int mcs, int gi, int nss, int bw) {
    static const u16 bits[] = {30, 60, 90, 120, 180, 240, 270, 300, 360, 400, 450, 500};    /* bits por tono x 60 */
    if (mcs > 11 || !gen) return 0;
    if (bw > 2) bw = 2;
    static const u16 tones[2][3] = {{52, 108, 234}, {234, 468, 980}};
    unsigned t = tones[gen == 6][bw] * bits[mcs] * (unsigned)nss;                             /* bits por simbolo x 60 */
    unsigned r; if (gen == 6) r = t * 10 / 60 / (gi == 0 ? 136 : gi == 1 ? 144 : 160); else r = gi ? t * 10 / 60 / 36 : t / 60 / 4;
    return gen << 24 | (20 << bw) << 12 | (int)(r & 0xfff);
}
/* Mientras alguien mira el enlace (o se examina) se junta a que velocidad va cada paquete, de ida y de vuelta. Las cuentas
 * solo suben; quien mira saca la diferencia. De ida las da el chip cada tanto: es una muestra, no todo lo enviado */
enum { N_VEL = 24 };
static struct { volatile bool va; int64_t at; int muestras, fallas; bool mal; u8 antes[200]; struct { int r; u32 n; } rx[N_VEL]; struct { int r; u32 n, si; u16 prob; } tx[N_VEL]; } vel;
static pthread_mutex_t vel_mx = PTHREAD_MUTEX_INITIALIZER;
static void vel_rx(int r) { pthread_mutex_lock(&vel_mx); for (int i = 0; i < N_VEL; i++) if (vel.rx[i].r == r || !vel.rx[i].n) { vel.rx[i].r = r; vel.rx[i].n++; break; } pthread_mutex_unlock(&vel_mx); }
/* mcs:7 ancho:2 guarda:2 formato:3 */
static int rate_de(u32 x) { int m = x & 0x7f, bw = x >> 7 & 3, gi = x >> 9 & 3, f = x >> 11 & 7; return f == 2 || f == 3 ? pack_rate(4, m & 7, gi, 1 + (m >> 3 & 7), bw) : f == 4 ? pack_rate(5, m & 15, gi, 1 + (m >> 4 & 7), bw) : f >= 5 ? pack_rate(6, m & 15, gi, 1 + (m >> 4 & 7), bw) : 0; }
/* A que velocidad mando el router este paquete */
static void note_rate(const struct rx_vector_1 *v) {
    int r = 0, m = 0, g = 0, s = 1;
    switch (v->format_mod) {
    case 2: case 3: m = v->ht.mcs & 7; s = 1 + (v->ht.mcs >> 3 & 3); g = v->ht.short_gi; r = pack_rate(4, m, g, s, v->ch_bw); break;
    case 4: m = v->vht.mcs; s = 1 + v->vht.nss; g = v->vht.short_gi; r = pack_rate(5, m, g, s, v->ch_bw); break;
    case 5: case 6: case 7: case 8: m = v->he.mcs; s = 1 + v->he.nss; g = v->he.gi_type; r = pack_rate(6, m, g, s, v->ch_bw); break;
    default: return;
    }
    if (vel.va && r) vel_rx(r);
    static int n40, nt; static int64_t desde; int64_t t = now_ms(); if (t - desde > 4000 && (nt >= 8 || t - desde > 20000)) { last_bw40 = nt >= 8 ? n40 * 100 / nt : -1; n40 = nt = 0; desde = bw40_at = t; }        /* con poco trafico se junta mas rato, y si no alcanza no se afirma nada */
    nt++; n40 += v->ch_bw > 0;
    if (r) { last_rate = r; inf.last_rx = (u32)(m | g << 8 | s << 16); }
}
/* La senal de un solo paquete brinca varios dB: se promedia cada cuarto de segundo y se suaviza */
static struct { int64_t t; int v; } oido_[2048]; static volatile unsigned oido_n;       /* cada paquete por separado, para notar si algo se mueve en medio */
int drv_senales(int64_t desde, int *v, int max) {      /* ms que hace y dBm, de viejo a nuevo */
    unsigned n = oido_n, i = n > 2048 ? n - 2000 : 0; int k = 0; int64_t t = now_ms(); for (; i != n; i++) { int64_t a = oido_[i & 2047].t; if (t - a > desde) continue; if (k + 2 > max) break; v[k++] = (int)(t - a); v[k++] = oido_[i & 2047].v; } return k;
}
static void note_signal(int v) {
    static int sum, k, soft; static int64_t at; if (v >= 0 || v < -110) return;
    int64_t t = now_ms(); oido_[oido_n & 2047].t = t; oido_[oido_n & 2047].v = v; oido_n++; if (!last_rssi || t - at > 5000) { soft = v * 16; last_rssi = v; sum = k = 0; at = t; return; }
    sum += v; k++; if (t - at < 250) return;
    soft += (sum * 16 / k - soft) * 2 / 5; last_rssi = (soft - 8) / 16; sum = k = 0; at = t;
}
/* Solo se mira la cabecera, que viaja sin cifrar: quien habla, si es con nuestro router, y con cuanta fuerza llega */
static void on_hear(const u8 *f, size_t n, int v) {
    if (n < 24 || v >= 0 || v < -110 || (f[0] & 0x0c) == 4 || (f[1] & 3) != 1 || memcmp(f + 4, lk.bssid, 6) || !memcmp(f + 10, lk.mac, 6) || (f[10] & 1)) return;
    pthread_mutex_lock(&oido_mx); int o = 0; int64_t t = now_ms();
    for (int i = 0; i < (int)ARRAY_SIZE(oidos); i++) { if (oidos[i].n && !memcmp(oidos[i].mac, f + 10, 6)) { o = i; goto ya; } if (oidos[i].at < oidos[o].at) o = i; }
    memcpy(oidos[o].mac, f + 10, 6); oidos[o].n = 0; oidos[o].s16 = v * 16;
ya: oidos[o].s16 += (v * 16 - oidos[o].s16) / 4; oidos[o].at = t; oidos[o].n++; pthread_mutex_unlock(&oido_mx);
}
static void on_data_ap(const struct hw_rxhdr *h, const u8 *f, size_t n) {
    if (n < 24) return;
    int s = h->flags_sta_idx, rs = h->hwvect.rx_vect1.rssi1; if (s < 32) ap_senal(s, rs);
    if (!(f[0] & 0x0c)) { if (f[0] != 0x80) post(EV_MGMT, f, n > 700 ? 700 : n); return; }
    if ((f[0] & 0x0f) != 0x08 || (f[1] & 3) != 1 || (f[0] & 0x40) || s >= 32) return;          /* solo datos de un aparato hacia nosotros */
    size_t hdr = 24; int tid = 0; bool qos = f[0] & 0x80, amsdu = false; u16 seq = (u16)(f[22] >> 4 | f[23] << 4); if (qos) { tid = f[24] & 7; amsdu = f[24] & 0x80; hdr += 2; } if (f[1] & 0x80) hdr += 4;
    if (h->hwvect.decr_status == RWNX_RX_HD_DECR_CCMP128) hdr += 8;
    if ((f[1] & 0x04) || (f[22] & 0x0f) || n < hdr + 8) return;
    if (amsdu && f[hdr] == 0xaa && f[hdr + 1] == 0xaa && f[hdr + 6] > 0x06) amsdu = false;
    u8 *q = (u8 *)(uintptr_t)f + hdr, t[12]; size_t l = n - hdr; if (!amsdu) { if (q[0] != 0xaa || q[1] != 0xaa) return; q += 6; l -= 6; }
    memcpy(t, f + 16, 6); memcpy(t + 6, f + 10, 6); q -= 12; memcpy(q, t, 12); l += 12;       /* la cabecera ya se leyo: su lugar se aprovecha */
    struct reord_tid *v = ap_tids[s]; if (ap_nueva[s]) { ap_nueva[s] = false; reord_clear(v); for (int i = 0; i < 8; i++) v[i].ap = true; }
    if (qos && h->flags_need_reord) reord_in(&v[tid], seq, q, l, amsdu); else { reord_flush(&v[tid]); rx_ap = true; deliver_msdu(q, l, amsdu); }
}
static void on_data(const u8 *b, size_t n) {
    struct hw_rxhdr h; if (n < RX_HEAD + 24) return;
    const u8 *w = b + RX_HEAD; memcpy(&h, b, sizeof h); if (ap_on && (!ap_junto || !memcmp(w + 4, ap_mac, 6) || (w[0] == 0x40 && (w[4] & 1)))) { size_t l = n - RX_HEAD; on_data_ap(&h, b + RX_HEAD, l > h.hwvect.len ? h.hwvect.len : l); return; }
    if (oyendo) on_hear(b + RX_HEAD, n - RX_HEAD, h.hwvect.rx_vect1.rssi1);
    if (n < RX_HEAD + 32) return;
    if (oyendo) { const u8 *f = b + RX_HEAD; if ((f[0] & 0x0c) == 8 && (f[1] & 3) == 1) return; if ((f[0] & 0x0c) == 8 && !(f[4] & 1) && memcmp(f + 4, lk.mac, 6)) return; if (memcmp(f + 10, lk.bssid, 6)) return; }      /* lo de otros no se toca */
    rx_ap = false; note_signal(h.hwvect.rx_vect1.rssi1);
    if (n > 700) note_rate(&h.hwvect.rx_vect1);
    oye_ant.antena[h.hwvect.rx_vect1.antenna_set & 3]++; oye_ant.n++; if (h.hwvect.rx_vect2_valid) { const struct rx_vector_2 *z = &h.hwvect.rx_vect2; oye_ant.rcpi[0] = z->rcpi1; oye_ant.rcpi[1] = z->rcpi2; oye_ant.evm[0] = z->evm1; oye_ant.evm[1] = z->evm2; }
    if (h.flags_is_80211_mpdu && n >= RX_HEAD + 30 && b[RX_HEAD] == 0xb0) { size_t l = n - RX_HEAD; if (h.hwvect.len < l) l = h.hwvect.len; if (l >= 30) post(EV_AUTH, b + RX_HEAD, l > 600 ? 600 : l); return; }
    if (!h.flags_upload || h.is_monitor_vif || h.flags_is_80211_mpdu || h.flags_is_4addr) return;
    const u8 *f = b + RX_HEAD; size_t len = n - RX_HEAD; if (len > h.hwvect.len) len = h.hwvect.len;
    if ((f[0] & 0x0f) != 0x08) return;
    size_t hdr = 24; int tid = 0; bool qos = f[0] & 0x80, amsdu = false; u16 seq = (u16)(f[22] >> 4 | f[23] << 4);
    if (qos) { tid = f[24] & 7; amsdu = f[24] & 0x80; hdr += 2; }
    if (f[1] & 0x80) hdr += 4;
    switch (h.hwvect.decr_status) {
    case RWNX_RX_HD_DECR_CCMP128: case RWNX_RX_HD_DECR_CCMP256: case RWNX_RX_HD_DECR_GCMP128: case RWNX_RX_HD_DECR_GCMP256: case RWNX_RX_HD_DECR_TKIP: hdr += 8; break;
    case RWNX_RX_HD_DECR_WEP: hdr += 4; break;
    default: break;
    }
    if ((f[1] & 0x04) || (f[22] & 0x0f)) return;                /* fragmentos: casi nadie los usa ya */
    if (len < hdr + 8) return;
    /* A veces la primera subtrama viene con LLC: entonces no es un A-MSDU de verdad */
    if (amsdu && len > hdr + 8 && f[hdr] == 0xaa && f[hdr + 1] == 0xaa && f[hdr + 6] > 0x06) amsdu = false;
    const u8 *body = f + hdr; size_t bl = len - hdr;
    if (!amsdu) { if (body[0] != 0xaa || body[1] != 0xaa) return; body += 6; bl -= 6; }
    pthread_mutex_lock(&link_mx); bool as = lk.assoc; pthread_mutex_unlock(&link_mx);
    bool eapol = !amsdu && be16(body) == ETH_PAE;
    if (!as && !eapol) return;
    if (eapol || !qos) deliver_msdu(body, bl, amsdu);
    else if (h.flags_need_reord) reord_in(&tids[tid], seq, body, bl, amsdu);
    else { reord_flush(&tids[tid]); deliver_msdu(body, bl, amsdu); }
}

static void on_msg(const u8 *m, size_t n) {
    if (n < 12) return;
    u16 id = (u16)(m[0] | m[1] << 8), pl = (u16)(m[6] | m[7] << 8); const u8 *p = m + 12; if (pl > n - 12) pl = (u16)(n - 12);
    switch (id) {
    case SCANU_RESULT_IND: { u8 al[2048] __attribute__((aligned(4))); if (pl <= sizeof al) { memcpy(al, p, pl); on_scan_result(al, pl); } return; }
    case SCANU_START_CFM: post(EV_SCAN_DONE, NULL, 0); return;
    case SM_CONNECT_IND: post(EV_CONN_IND, p, pl); return;
    case SM_DISCONNECT_IND: post(EV_DISC_IND, p, pl); return;
    case SM_EXTERNAL_AUTH_REQUIRED_IND: post(EV_AUTH_REQ, p, pl); return;
    case MM_PS_CHANGE_IND: if (ap_on && pl >= 2) ap_duerme(p[0], p[1]); return;
    case MM_TRAFFIC_REQ_IND: if (ap_on && pl >= 2) ap_pide(p[0], p[1]); return;
    case MM_APM_STALOSS_IND: if (ap_on && pl) post(EV_AP_LOST, p, 1); return;
    case MM_FW_PANIC_IND: case MM_FW_ASSERT_IND: aic_log(LOGERROR, "el firmware se cayo (0x%04x)", id); post(EV_CRASH, NULL, 0); return;
    default: break;
    }
    pthread_mutex_lock(&cmd_mx);
    if (cmd.waiting && !cmd.done && cmd.id == id) {
        if (cmd.cfm) memcpy(cmd.cfm, p, pl < cmd.cfm_size ? pl : cmd.cfm_size);
        cmd.llego = pl; cmd.done = true; pthread_cond_broadcast(&cmd_cv);
    } else aic_log(LOGDEBUG, "aviso 0x%04x de %d bytes", id, pl);
    pthread_mutex_unlock(&cmd_mx);
}

static void usb_packet(const u8 *b, size_t n) {
    if (n < 4) return;
    size_t len = b[0] | (size_t)b[1] << 8; u8 type = b[2] & 0x7f;
    if (!(b[2] & USB_CFG)) { on_data(b, n); return; }
    if (len > n - 4) len = n - 4;
    if (type == USB_CMD_RSP) on_msg(b + 4, len);
    else if (type == USB_DATA_CFM && len >= 8) {
        u32 idx; memcpy(&idx, b + 8, 4);
        pthread_mutex_lock(&cmd_mx); if (idx == txcfm_last) { txcfm_done = true; pthread_cond_broadcast(&cmd_cv); } pthread_mutex_unlock(&cmd_mx);
    } else if (type == USB_PRINT) aic_log(LOGDEBUG, "chip: %.*s", (int)len, (const char *)b + 4);
}
/* El chip parte en pedazos de 2048 lo que mide mas (los paquetes agrupados de los routers nuevos)
 * y a veces entrega dos seguidos en la misma lectura. Aqui se vuelven a armar. */
static size_t whole(const u8 *b) { size_t len = b[0] | (size_t)b[1] << 8; return b[2] & USB_CFG ? (len + 7) & ~(size_t)3 : len + RX_HEAD; }
void drv_usb_rx(int pipe, const u8 *b, size_t n) {
    static struct { u8 b[12288]; size_t n; } part[2]; typeof(part[0]) *w = &part[pipe & 1];
    if (!n) { w->n = 0; return; }
    bool full = n % 512 == 0;           /* una lectura que termina justo en un paquete USB completo puede tener continuacion */
    if (w->n) {
        size_t had = w->n, room = sizeof w->b - had, k = n < room ? n : room; memcpy(w->b + had, b, k); w->n = 0;
        size_t want = had + k >= 4 ? whole(w->b) : sizeof w->b + 1;
        if (want <= had + k) { usb_packet(w->b, want); b += want - had; n -= want - had; }
        else if (full && want <= sizeof w->b) { w->n = had + k; return; }
        /* si no cuadra se tira lo viejo y se sigue con lo nuevo */
    }
    while (n) {
        size_t t = n >= 4 ? whole(b) : n + 1;
        if (t <= n) { usb_packet(b, t); b += t; n -= t; continue; }
        bool blank = true; for (size_t i = 0; i < n && i < 12; i++) if (b[i]) blank = false;
        if (full && !blank && t <= sizeof w->b) { memcpy(w->b, b, n); w->n = n; }
        else if (n >= 12) usb_packet(b, n);
        return;
    }
}
void drv_usb_gone(void) {
    if (usb_dead) return;
    pthread_mutex_lock(&cmd_mx); usb_dead = true; pthread_cond_broadcast(&cmd_cv); pthread_mutex_unlock(&cmd_mx); post(EV_GONE, NULL, 0);
}

/* ---------- conexion (hilo de control) ---------- */
static void hear_off(void);
static void link_down(void) {
    hear_off();
    pthread_mutex_lock(&link_mx); lk.assoc = lk.online = lk.v6 = false; memset(lk.arp, 0, sizeof lk.arp); memset(lk.nd, 0, sizeof lk.nd); pthread_mutex_unlock(&link_mx);
    c.associated = false; c.dhcp_at = c.renew_at = c.conn_deadline = c.rs_at = c.ra_until = c.ip_at = 0; c.pending_len = 0; c.sae_step = 0; last_bw40 = -1; memset(&c.ip6, 0, sizeof c.ip6);
    c.dhcp_type = 0;
}
static void give_up(int code, const char *d) { c.want = c.insist = false; c.retry_at = 0; memset(c.pass, 0, sizeof c.pass); set_state(ST_READY, code, d); }

static int send_disconnect(u16 reason) {
    struct sm_disconnect_req *r = NEW(sm_disconnect_req, SM_DISCONNECT_REQ, TASK_SM); if (!r) return -ENOMEM;
    c.drop_disc = c.associated;         /* el aviso de esta desconexion ya no interesa */
    r->reason_code = reason; r->vif_idx = lk.vif; return ASK(r, SM_DISCONNECT_CFM, NULL);
}
static void ap_muere(void) { if (c.ap || c.apx) { ap_on = false; ap_acaba(); c.ap = c.apx = ap_junto = false; } ap_como = 0; }
static void stuck(const char *why) {
    aic_log(LOGERROR, "el chip necesita reiniciarse: %s", why);
    ap_muere(); link_down(); c.fw_ready = false; c.retry_at = 0; set_state(ST_OFF, E_STUCK, why);
}
static void retry_or_fail(int code, const char *d) {
    link_down();
    if (!c.want) { set_state(ST_READY, E_BY_USER, ""); return; }
    ++c.tries;
    if (!c.insist) {
        if (c.tries > 4) { give_up(code, d); return; }
        set_state(ST_LOST, code, d); c.retry_at = now_ms() + (c.tries > 1 ? 3000 : 500); return;
    }
    /* Ya habia funcionado. Si el router no se ve pero otros si, se apago o quedo lejos: se sigue esperando.
     * Si no se ve ninguno, o se ve y no hay forma de entrar, el trabado es el chip. */
    if (code != E_NOT_FOUND) c.blind++; else if (!n_list) c.blind += 2; else c.blind = 0;
    if (c.blind >= 6) { stuck("no hay forma de volver a entrar"); return; }
    set_state(ST_LOST, code, d); c.retry_at = now_ms() + (c.tries == 1 ? 300 : c.tries < 5 ? 2000 : c.tries < 12 ? 5000 : 15000);
}
/* Devuelve si hay que rendirse por la contrasena */
static bool handshake_failed(const char *d) {
    if (++c.hs_fail < (c.insist ? 4 : 1)) { retry_or_fail(E_REJECTED, d); return false; }
    link_down(); give_up(E_BAD_PASSWORD, d); return true;
}
static bool has_mac(const u8 m[6]) { return m[0] | m[1] | m[2] | m[3] | m[4] | m[5]; }
/* Con contrasena solo sirve un router que la pida: una copia abierta con el mismo nombre no es la red */
static bool usable(const struct bss *b) { return c.pass[0] ? b->sec == SEC_WPA2 || b->sec == SEC_WPA3_ONLY : b->sec == SEC_OPEN; }
/* El punto fijado solo cuenta si se ve y es de esta red: si no, se usa cualquiera */
static bool has_bssid(void) { for (int i = 0; i < n_list; i++) if (usable(&list[i]) && !memcmp(list[i].bssid, opt.bssid, 6) && list[i].ssid_len == c.ssid_len && !memcmp(list[i].ssid, c.ssid, c.ssid_len)) return true; return false; }
static bool pick_bss(void) {
    int best = -1, top = 0; bool other = false; bool seen = false; pthread_mutex_lock(&list_mx);
    for (int i = 0; i < n_list; i++) {
        if (list[i].ssid_len != c.ssid_len || memcmp(list[i].ssid, c.ssid, c.ssid_len)) continue;
        seen = true;
        if (!usable(&list[i])) continue;
        if (opt.band && (list[i].freq > 3000 ? 5 : 2) != opt.band) { other = true; continue; }
        if (has_mac(opt.bssid) && memcmp(opt.bssid, list[i].bssid, 6) && has_bssid()) continue;
        /* Con el mismo nombre en varias bandas gana la mas rapida, mientras la senal alcance */
        int s = list[i].rssi + (list[i].freq > 3000 && list[i].rssi > -72 ? 14 : 0) + (list[i].gen == 6 ? 5 : 0);
        if (best < 0 || s > top) { best = i; top = s; }
    }
    if (best >= 0) c.cur = list[best];
    pthread_mutex_unlock(&list_mx);
    if (best < 0 && other) { give_up(E_NOT_FOUND, "banda"); return false; }
    if (best < 0 && seen) { give_up(E_UNSUPPORTED_SEC, ""); return false; }
    return best >= 0;
}
static bool locked(void) { return c.cur.sec == SEC_WPA2 || c.cur.sec == SEC_WPA3_ONLY; }
/* Se presenta como la persona pidio para esta red. La MAC se cambia quitando y poniendo la interfaz, igual que al pasar de recibir a repartir */
static int set_vif(int type);
static void presenta(void) {
    pthread_mutex_lock(&pres_mx); c.pres = pres_pide; pthread_mutex_unlock(&pres_mx); u8 m[6]; memcpy(m, has_mac(c.pres.mac) ? c.pres.mac : mac_fabrica, 6); m[0] &= 0xfe; if (!memcmp(m, lk.mac, 6) || c.apx || c.associated) return;
    u8 antes[6]; memcpy(antes, lk.mac, 6); pthread_mutex_lock(&link_mx); memcpy(lk.mac, m, 6); pthread_mutex_unlock(&link_mx); hear_off();
    if (set_vif(MM_STA)) { aic_log(LOGERROR, "el chip no acepto la otra MAC"); pthread_mutex_lock(&link_mx); memcpy(lk.mac, antes, 6); pthread_mutex_unlock(&link_mx); set_vif(MM_STA); } else aic_log(LOGINFO, "se presenta con otra MAC");
    set_power_save();
}
static void do_connect(void) {
    presenta();
    struct sm_connect_req *r = NEW(sm_connect_req, SM_CONNECT_REQ, TASK_SM); struct sm_connect_cfm cf; if (!r) return;
    u8 nonce[32]; c.retry_at = 0; set_state(ST_CONNECTING, 0, "");
    r->ssid.length = (u8)c.ssid_len; memcpy(r->ssid.array, c.ssid, c.ssid_len); memcpy(r->bssid.array, c.cur.bssid, 6);
    r->chan = chan(c.cur.freq); r->chan.flags = 0; r->chan.tx_power = 0;
    r->flags = CONTROL_PORT_HOST | WPA_WPA2_IN_USE; r->ctrl_port_ethertype = htons(ETH_PAE);
    r->uapsd_queues = 1; r->vif_idx = lk.vif;
    c.sae_step = 0;
    if (locked()) {
        bool pmf = c.cur.pmf; u8 ie[28] = {48, (u8)(pmf ? 26 : 20), 1, 0, 0, 0x0f, 0xac, c.cur.group, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, c.cur.akm, (u8)(pmf ? 0xc0 : 0), 0, 0, 0, 0, 0x0f, 0xac, 6}; size_t il = pmf ? 28 : 22;
        memcpy(r->ie_buf, ie, il); r->ie_len = (u16)il; memcpy(c.wpa.rsn_ie, ie, il); c.wpa.rsn_ie_len = il; c.wpa.akm = c.cur.akm;
        if (pmf) r->flags |= MFP_IN_USE;
        if (c.cur.akm == 8) r->auth_type = 3;        /* SAE: el chip nos pide hacer el saludo */
        else wpa_psk(c.pass, c.ssid, c.ssid_len, c.wpa.pmk);
        random_bytes(nonce, 32); wpa_start(&c.wpa, c.cur.bssid, lk.mac, nonce);
    }
    memcpy(lk.bssid, c.cur.bssid, 6); c.conn_deadline = now_ms() + 12000; c.pending_len = 0;
    if (ASK(r, SM_CONNECT_CFM, &cf) || cf.status) { aic_log(LOGERROR, "el chip rechazo la conexion"); retry_or_fail(E_REJECTED, ""); }
}
/* ---------- saludo WPA3 ---------- */
static void sae_send(int seq) {
    u8 f[30 + SAE_COMMIT + sizeof c.token] = {0xb0}; size_t n = 30; memcpy(f + 4, c.cur.bssid, 6); memcpy(f + 10, lk.mac, 6); memcpy(f + 16, c.cur.bssid, 6); f[24] = 3; f[26] = (u8)seq;
    if (seq == 1) { memcpy(f + n, c.sae.commit, 2); n += 2; memcpy(f + n, c.token, c.token_len); n += c.token_len; memcpy(f + n, c.sae.commit + 2, SAE_COMMIT - 2); n += SAE_COMMIT - 2; }
    else { sae_confirm(&c.sae, f + n); n += SAE_CONFIRM; }
    c.sae_step = seq; c.sae_at = now_ms() + 700; send_mgmt(lk.vif, f, n);
}
static void sae_end(int status) {
    struct sm_external_auth_required_rsp *r = NEW(sm_external_auth_required_rsp, SM_EXTERNAL_AUTH_REQUIRED_RSP, TASK_SM); c.sae_step = 0; if (!r) return;
    r->vif_idx = lk.vif; r->status = (u16)status; ASK(r, SM_EXTERNAL_AUTH_REQUIRED_RSP_CFM, NULL);
}
static void sae_fail(bool pass) { aic_log(LOGINFO, "WPA3: no entro (%s)", pass ? "contrasena" : "el router no contesta"); sae_end(1); c.conn_deadline = 0; c.drop_disc = false; if (pass) handshake_failed("SAE"); else retry_or_fail(E_REJECTED, "SAE"); }
static void sae_begin(void) {
    if (c.cur.akm != 8 || !c.want) { sae_end(1); return; }
    u8 a[32], b[32]; int k = 0; do { random_bytes(a, 32); random_bytes(b, 32); } while (!sae_start(&c.sae, lk.mac, c.cur.bssid, c.pass, a, b) && ++k < 8);
    memset(a, 0, 32); memset(b, 0, 32); if (k == 8) { sae_fail(false); return; }
    c.token_len = 0; c.sae_try = 0; set_state(ST_AUTH, 0, ""); sae_send(1);
}
static void on_auth(const u8 *f, size_t n) {
    if (!c.sae_step || memcmp(f + 10, c.cur.bssid, 6) || f[24] != 3) return;
    unsigned seq = f[26] | f[27] << 8, st = f[28] | f[29] << 8; const u8 *d = f + 30; size_t l = n - 30;
    if (seq == 1 && c.sae_step == 1) {
        if (st == 76 && l > 2 && l - 2 <= sizeof c.token) { c.token_len = l - 2; memcpy(c.token, d + 2, l - 2); sae_send(1); return; }     /* router ocupado: pide que lo repitamos con su ficha */
        if (st || !sae_peer(&c.sae, d, l)) { aic_log(LOGINFO, "WPA3: respuesta %u", st); sae_fail(false); return; }
        c.sae_try = 0; sae_send(2);
    } else if (seq == 2 && c.sae_step == 2) {
        if (st || !sae_check(&c.sae, d, l)) { sae_fail(true); return; }
        memcpy(c.wpa.pmk, c.sae.pmk, 32); aic_log(LOGINFO, "WPA3: saludo completo"); c.conn_deadline = now_ms() + 10000; sae_end(0);
    }
}
static void sae_tick(int64_t t) {
    if (!c.sae_step || t < c.sae_at) return;
    if (++c.sae_try > 4) { sae_fail(c.sae_step == 2); return; }      /* con la clave mal, muchos routers solo se callan */
    sae_send(c.sae_step);
}

/* ---------- IPv6 ---------- */
static void v6_begin(void) {
    static const u8 fe[16] = {0xfe, 0x80}; if (!opt.ipv6) return;
    pthread_mutex_lock(&link_mx); addr6(lk.ll, fe, lk.mac); pthread_mutex_unlock(&link_mx); c.rs_try = 0; c.rs_at = now_ms() + 30;
}
static void on_ra(const u8 *p, size_t n) {
    struct ra6 r; if (!c.associated || !ra_parse(p, n, &r)) return;
    if (!r.router_s || !r.has_prefix) { c.rs_at = 0; return; }       /* este router no da salida por IPv6 */
    struct drv_ip6 k = {.prefix = 64, .mtu = r.mtu ? r.mtu : 1500, .n_dns = r.n_dns}; memcpy(k.dns, r.dns, sizeof k.dns); addr6(k.addr, r.prefix, lk.mac);
    u32 s = r.router_s < r.valid_s ? r.router_s : r.valid_s; c.ra_until = now_ms() + (int64_t)s * 1000; c.rs_try = 0; c.rs_at = c.ra_until - (s > 120 ? 60000 : (int64_t)s * 500);
    pthread_mutex_lock(&link_mx); lk.v6 = true; memcpy(lk.addr, k.addr, 16); memcpy(lk.gw6, r.src, 16);
    if (r.has_mac) { struct nd_entry *a = nd_get(r.src, true); memcpy(a->mac, r.mac, 6); a->seen = now_ms(); } pthread_mutex_unlock(&link_mx);
    if (!memcmp(&k, &c.ip6, sizeof k)) return;
    c.ip6 = k; u8 q[80]; send6(q, mld_join(q, sizeof q, lk.ll, k.addr)); send6(q, nd_na(q, sizeof q, k.addr, lk.mac, ALL_NODES6, false)); if (!r.has_mac) send6(q, nd_ns(q, sizeof q, lk.ll, lk.mac, r.src));
    aic_log(LOGINFO, "IPv6 listo, %d DNS, MTU %d", k.n_dns, k.mtu); if (ops.ip6) ops.ip6(ops.ctx, &k);
}
static void v6_tick(int64_t t) {
    if (c.ra_until && t > c.ra_until) { c.ra_until = 0; pthread_mutex_lock(&link_mx); lk.v6 = false; pthread_mutex_unlock(&link_mx); memset(&c.ip6, 0, sizeof c.ip6); aic_log(LOGINFO, "el router dejo de dar IPv6"); if (ops.ip6) ops.ip6(ops.ctx, &c.ip6); }
    if (!c.rs_at || t < c.rs_at || !c.associated) return;
    u8 q[80]; if (!c.rs_try) send6(q, mld_join(q, sizeof q, lk.ll, lk.ll));
    send6(q, nd_rs(q, sizeof q, lk.ll, lk.mac)); c.rs_at = ++c.rs_try < 5 ? t + (400 << c.rs_try) : 0;
}
static void en_linea(const struct dhcp_lease *l);
static void begin_dhcp(void) {
    if (!c.rs_at && !c.ra_until) v6_begin();
    if (c.pres.fija.ip) { struct dhcp_lease l = {.ip = c.pres.fija}; c.conn_deadline = 0; c.dhcp_type = 0; c.dhcp_at = c.renew_at = 0; aic_log(LOGINFO, "direccion fija, sin preguntarle al router"); en_linea(&l); return; }
    c.conn_deadline = 0; c.dhcp_type = 1; c.dhcp_try = 0; random_bytes(&c.xid, 4); c.dhcp_at = now_ms(); set_state(ST_DHCP, 0, "");
}
static int add_key(bool pair, const u8 *k, size_t n, int idx, u8 cipher, u8 *hw_idx) {
    u8 key[32]; struct mm_key_add_cfm cf; memcpy(key, k, n);
    if (cipher == MAC_CIPHER_TKIP) { memcpy(key + 16, k + 24, 8); memcpy(key + 24, k + 16, 8); }   /* las llaves MIC van al reves en el cliente */
    int e = rwnx_send_key_add(&hw, lk.vif, pair ? lk.sta : NO_STA, pair, key, (u8)n, (u8)idx, cipher, &cf);
    if (!e && !cf.status) { *hw_idx = cf.hw_key_idx; return 0; }
    aic_log(LOGERROR, "no se pudo instalar la llave (%d, %d)", e, cf.status); return -1;
}
static int add_gtk(void) {
    u8 k; if (c.wpa.has_igtk && c.cur.pmf) add_key(false, c.wpa.igtk, 16, c.wpa.igtk_idx, MAC_CIPHER_BIP_CMAC_128, &k);
    return add_key(false, c.wpa.gtk, c.wpa.gtk_len, c.wpa.gtk_idx, c.wpa.gtk_len == 32 ? MAC_CIPHER_TKIP : MAC_CIPHER_CCMP, &c.gtk_idx);
}
static void on_eapol(const u8 *p, size_t n) {
    if (!locked()) return;
    if (!c.associated) { if (n <= sizeof c.pending) { memcpy(c.pending, p, n); c.pending_len = n; } return; }   /* llego antes que el aviso */
    struct wpa_out out; enum wpa_result r = wpa_rx(&c.wpa, p, n, &out);
    aic_log(LOGINFO, "EAPOL de %zu bytes -> %d", n, r);
    if (out.len) send_eapol(&out);
    if (r == WPA_INSTALL) {
        if (add_key(true, c.wpa.tk, 16, 0, MAC_CIPHER_CCMP, &c.ptk_idx) || add_gtk() ||
            rwnx_send_me_set_control_port_req(&hw, true, lk.sta)) { send_disconnect(1); retry_or_fail(E_REJECTED, "llaves"); return; }
        memset(c.wpa.tk, 0, 16); if (c.state != ST_ONLINE) begin_dhcp();     /* el router puede cambiar la llave ya conectados */
    } else if (r == WPA_GROUP_REKEY) add_gtk();
    else if (r == WPA_BAD_MIC && !c.wpa.installed) { send_disconnect(1); handshake_failed(""); }
    else if (r == WPA_ERROR) { send_disconnect(1); link_down(); give_up(E_UNSUPPORTED_SEC, "EAPOL"); }
}
static void on_conn_ind(const u8 *d, size_t n) {
    struct sm_connect_ind i; memset(&i, 0, sizeof i); memcpy(&i, d, n < sizeof i ? n : sizeof i);
    aic_log(LOGINFO, "respuesta del punto de acceso: %d, canal %d MHz, ancho %d MHz, WiFi %d", i.status_code, i.center_freq, 20 << (i.width & 3), c.cur.gen);
    if (i.status_code && !c.conn_deadline) return;        /* cola de un intento que ya se dio por perdido */
    if (!c.want && !i.status_code) { send_disconnect(3); return; }
    if (i.status_code) { char s[16]; snprintf(s, sizeof s, "%d", i.status_code); retry_or_fail(E_REJECTED, s); return; }
    pthread_mutex_lock(&link_mx); lk.assoc = true; lk.sta = i.ap_idx; lk.qos = i.qos; lk.vi_ok = c.cur.wmm && !c.cur.vi_acm; inf.aid = i.aid; memcpy(lk.bssid, i.bssid.array, 6); pthread_mutex_unlock(&link_mx);
    last_freq = i.center_freq; last_rate = 0; c.ancho = i.width; c.cf1 = i.center_freq1; c.cf2 = i.center_freq2; c.associated = true; c.drop_disc = false; c.conn_deadline = now_ms() + 10000;
    if (c.cur.sec == SEC_OPEN) { if (rwnx_send_me_set_control_port_req(&hw, true, lk.sta)) retry_or_fail(E_REJECTED, ""); else begin_dhcp(); return; }
    set_state(ST_AUTH, 0, "");
    if (c.pending_len) { size_t k = c.pending_len; c.pending_len = 0; on_eapol(c.pending, k); }
}
static void on_disc_ind(const u8 *d, size_t n) {
    struct sm_disconnect_ind i = {0}; memcpy(&i, d, n < sizeof i ? n : sizeof i); char s[16]; snprintf(s, sizeof s, "%d", i.reason_code);
    aic_log(LOGINFO, "desconectado, motivo %d", i.reason_code);
    if (c.drop_disc) { c.drop_disc = false; return; }
    if (!c.associated && !c.conn_deadline) return;
    /* Si nos sacan a media presentacion casi siempre es la contrasena */
    bool handshake = c.associated && c.cur.akm != 8 && locked() && c.wpa.have_ptk && !c.wpa.installed;
    if (handshake && (i.reason_code == 15 || i.reason_code == 2 || c.tries >= 1)) { handshake_failed(s); return; }
    retry_or_fail(E_DISCONNECTED, s);
}
static void dhcp_tick(int64_t t) {
    if (!c.dhcp_at || t < c.dhcp_at) return;
    if (++c.dhcp_try > 6) {
        if (c.state == ST_ONLINE) { c.dhcp_type = 0; c.dhcp_at = 0; c.renew_at = t + 60000; return; }
        send_disconnect(3); link_down(); give_up(E_NO_DHCP, ""); return;
    }
    u8 b[400]; bool renew = c.state == ST_ONLINE;
    size_t n = dhcp_build(b, sizeof b, c.dhcp_type, c.xid, lk.mac, c.dhcp_type == 3 && !renew ? c.lease.ip.ip : 0, c.dhcp_type == 3 ? c.lease.server : 0, renew ? c.lease.ip.ip : 0, has_mac(c.pres.id) ? c.pres.id : lk.mac, c.pres.nombre);
    const u8 *dst = BCAST; u8 m[6]; bool ask;
    if (renew) { b[16] = b[17] = b[18] = b[19] = 0xff; pthread_mutex_lock(&link_mx); if (arp_find(c.lease.server, m, &ask)) { dst = m; memcpy(b + 16, &c.lease.server, 4); } pthread_mutex_unlock(&link_mx);
        b[10] = b[11] = 0; u32 s = 0; for (int i = 0; i < 20; i += 2) s += be16(b + i); while (s >> 16) s = (s & 0xffff) + (s >> 16); s = ~s; b[10] = (u8)(s >> 8); b[11] = (u8)s; }
    send_frame(dst, ETH_IP, b, n, 0, false);
    c.dhcp_at = t + (c.dhcp_try < 3 ? 1000 : 3000);
}
static void apx_off(void); static void apx_begin(void);
static void en_linea(const struct dhcp_lease *l) {
    c.lease = *l; ip_repetida = false; pthread_mutex_lock(&link_mx); lk.ip = l->ip; memset(lk.arp, 0, sizeof lk.arp); lk.online = true; pthread_mutex_unlock(&link_mx);
    c.tries = c.hs_fail = c.blind = c.probes = 0; c.insist = true; last_good = online_at = now_ms(); if (l->ip.gw) send_arp(1, NULL, l->ip.gw);
    if (c.pres.fija.ip) send_arp(1, NULL, l->ip.ip);      /* si alguien mas la tiene, contesta */
    set_state(ST_ONLINE, 0, ""); if (c.apx && c.apf != last_freq) { struct ap_red z = c.red; aic_log(LOGINFO, "el router cambio de canal: la red propia se cambia con el"); apx_off(); c.red = z; apx_begin(); } c.ip_at = now_ms() + (opt.ipv6 && !lk.v6 && c.rs_at ? 900 : 0);     /* un instante para que IPv6 entre en la misma VPN */
}
static void on_dhcp(const u8 *p, size_t n) {
    struct dhcp_lease l; if (!c.dhcp_type) return;
    int k = dhcp_parse(p, n, c.xid, lk.mac, &l);
    if (k == DHCP_OFFER && c.dhcp_type == 1) { c.lease = l; c.dhcp_type = 3; c.dhcp_try = 0; c.dhcp_at = now_ms(); }
    else if (k == DHCP_NAK) { if (c.state == ST_ONLINE) { pthread_mutex_lock(&link_mx); lk.online = false; pthread_mutex_unlock(&link_mx); } begin_dhcp(); }
    else if (k == DHCP_ACK && c.dhcp_type == 3) {
        if (!l.server) l.server = c.lease.server;
        bool fresh = c.state != ST_ONLINE; c.lease = l; c.dhcp_type = 0; c.dhcp_at = 0;
        lease_until = now_ms() + l.seconds * 1000LL;
        u32 half = l.seconds / 2; if (half < 60) half = 60; if (half > 86400) half = 86400; c.renew_at = now_ms() + half * 1000LL;
        if (!fresh) return;
        en_linea(&l);
    }
}
static void scan_done(void) {
    if (!c.scanning) return;
    c.scanning = false;
    if (c.peeking) { c.peeking = false; aic_log(LOGINFO, "el router anuncia %d MHz%s%s", c.cur.width, c.cur.can40 ? ", sabe 40" : "", c.cur.picky ? ", alguien no lo tolera" : ""); if (!c.scan_for_connect || !c.want) return; }
    report_scan();
    /* Una segunda vuelta encuentra a los que no se oyeron y afina la senal. Ya conectados no, porque corta el paso */
    if (!c.scan_for_connect && c.state == ST_SCANNING && !c.pass_no) { c.pass_no = 1; if (!start_scan(false, true)) return; }
    if (c.scan_for_connect && c.want) {
        c.scan_for_connect = false;
        if (pick_bss()) do_connect(); else if (c.want) { if (c.tries || c.insist) retry_or_fail(E_NOT_FOUND, ""); else give_up(E_NOT_FOUND, ""); }
    } else if (c.state == ST_SCANNING) set_state(ST_READY, 0, "");
}
/* ---------- repetidor (hilo de control) ---------- */
static int ap_mgmt_tx(const u8 *f, size_t n) { return send_mgmt(ap_vif, f, n); }
static int ap_sta_add(const struct ap_nuevo *s) {
    struct me_sta_add_req *r = NEW(me_sta_add_req, ME_STA_ADD_REQ, TASK_ME); struct me_sta_add_cfm cf; if (!r) return -1;
    memcpy(r->mac_addr.array, s->mac, 6); r->rate_set.length = (u8)s->n_rates; memcpy(r->rate_set.array, s->rates, (size_t)s->n_rates);
    if (s->con_ht) { r->flags |= STA_HT_CAPA; const u8 *h = s->ht; r->ht_cap.ht_capa_info = (u16)(h[0] | h[1] << 8); r->ht_cap.a_mpdu_param = h[2]; memcpy(r->ht_cap.mcs_rate, h + 3, 16); r->ht_cap.ht_extended_capa = (u16)(h[19] | h[20] << 8); r->ht_cap.tx_beamforming_capa = h[21] | (u32)h[22] << 8 | (u32)h[23] << 16 | (u32)h[24] << 24; r->ht_cap.asel_capa = h[25]; }
    if (s->qos) r->flags |= STA_QOS_CAPA;
    r->aid = s->aid; r->vif_idx = ap_vif; if (ASK(r, ME_STA_ADD_CFM, &cf) || cf.status) { aic_log(LOGERROR, "repetidor: el chip no acepto al aparato"); return -1; }
    if (cf.sta_idx < 32) ap_nueva[cf.sta_idx] = true;
    return cf.sta_idx;
}
static void ap_sta_del(int i) { struct me_sta_del_req *r = NEW(me_sta_del_req, ME_STA_DEL_REQ, TASK_ME); if (r) { r->sta_idx = (u8)i; ASK(r, ME_STA_DEL_CFM, NULL); } }
static int ap_key(int sta, const u8 k[16], int idx) { struct mm_key_add_cfm cf; u8 t[32] = {0}; memcpy(t, k, 16); return rwnx_send_key_add(&hw, ap_vif, sta < 0 ? NO_STA : (u8)sta, sta >= 0, t, 16, (u8)idx, MAC_CIPHER_CCMP, &cf) || cf.status ? -1 : 0; }
static int ap_abre(int sta) { return rwnx_send_me_set_control_port_req(&hw, true, (u8)sta); }
static void ap_tim(int sta, bool hay) { struct me_traffic_ind_req *r = NEW(me_traffic_ind_req, ME_TRAFFIC_IND_REQ, TASK_ME); if (r) { r->sta_idx = (u8)sta; r->tx_avail = hay; ASK(r, ME_TRAFFIC_IND_CFM, NULL); } }
static void ap_out(const u8 *p, size_t n) { if (ap_sale) ap_sale(p, n); }
static void ap_kick(void) { post(EV_KICK, NULL, 0); }
static void ap_dice(const char *s) { aic_log(LOGINFO, "%s", s); }
static int set_vif(int type) {      /* el chip cambia de cliente a punto de acceso quitando su interfaz y poniendo otra */
    struct mm_remove_if_req *q = NEW(mm_remove_if_req, MM_REMOVE_IF_REQ, TASK_MM); if (!q) return -1;
    q->inst_nbr = lk.vif; if (ASK(q, MM_REMOVE_IF_CFM, NULL)) return -1;
    struct mm_add_if_req *a = NEW(mm_add_if_req, MM_ADD_IF_REQ, TASK_MM); struct mm_add_if_cfm cf; if (!a) return -1;
    a->type = (u8)type; memcpy(a->addr.array, lk.mac, 6); if (ASK(a, MM_ADD_IF_CFM, &cf) || cf.status) return -1;
    lk.vif = cf.inst_nbr; return 0;
}
static void quita_vif(u8 v) { struct mm_remove_if_req *q = NEW(mm_remove_if_req, MM_REMOVE_IF_REQ, TASK_MM); if (q) { q->inst_nbr = v; ASK(q, MM_REMOVE_IF_CFM, NULL); } }
/* Deja de repartir sin tocar la conexion con el router */
static void apx_off(void) {
    if (!c.apx) return;
    ap_on = false; ap_acaba(); c.apx = ap_junto = false; ap_como = 0; for (int i = 0; i < 32; i++) ap_nueva[i] = true;
    if (usb_dead || !c.fw_ready) return;
    struct apm_stop_req *r = NEW(apm_stop_req, APM_STOP_REQ, TASK_APM); if (r) { r->vif_idx = ap_vif; ASK(r, APM_STOP_CFM, NULL); } quita_vif(ap_vif); set_power_save(); aic_log(LOGINFO, "dejo de repartir; la conexion sigue");
}
static void ap_off(int code) {
    apx_off(); if (!c.ap) return;
    ap_on = false; ap_acaba(); c.ap = false; ap_como = 0;
    if (!usb_dead && c.fw_ready) { struct apm_stop_req *r = NEW(apm_stop_req, APM_STOP_REQ, TASK_APM); if (r) { r->vif_idx = lk.vif; ASK(r, APM_STOP_CFM, NULL); } if (set_vif(MM_STA)) { stuck("no regreso de repetidor"); return; } set_power_save(); }
    memset(c.red.pass, 0, sizeof c.red.pass); for (int i = 0; i < 32; i++) ap_nueva[i] = true;
    if (c.fw_ready) set_state(ST_READY, code, "");
}
static const struct ap_env env_ap = {ap_mgmt_tx, send_ap, ap_sta_add, ap_sta_del, ap_key, ap_abre, ap_tim, ap_out, random_bytes, now_ms, ap_kick, ap_dice};
/* Anuncia la red de c.red en ap_vif. El canal se pide igual a como quedo con el router: asi el chip usa uno solo y no anda brincando */
static int ap_sube(u16 canal, u8 ancho, u32 cf1, u32 cf2) {
    ap_inicia(&env_ap, &c.red); struct apm_set_bcn_ie_req *b = NEW(apm_set_bcn_ie_req, APM_SET_BEACON_IE_REQ, TASK_APM); struct apm_start_req *r; struct apm_start_cfm cf = {0}; size_t tim = 0, n; if (!b) return -1;
    n = ap_anuncio(b->bcn_ie, sizeof b->bcn_ie, &tim); b->vif_idx = ap_vif; b->bcn_ie_len = (u16)n;
    if (ASK(b, APM_SET_BEACON_IE_CFM, NULL) || !(r = NEW(apm_start_req, APM_START_REQ, TASK_APM))) return -1;
    static const u8 basicas[4] = {0x82, 0x84, 0x8b, 0x96}; r->basic_rates.length = 4; memcpy(r->basic_rates.array, basicas, 4);
    r->chan = chan(canal); r->chan.flags = 0; r->center_freq1 = cf1; r->center_freq2 = cf2; r->ch_width = ancho; r->bcn_len = (u16)n; r->tim_oft = (u16)tim; r->tim_len = 6; r->bcn_int = 100;
    r->flags = CONTROL_PORT_HOST | WPA_WPA2_IN_USE; r->ctrl_port_ethertype = htons(ETH_PAE); r->vif_idx = ap_vif;
    if (ASK(r, APM_START_CFM, &cf) || cf.status) { aic_log(LOGERROR, "el chip no levanto la red (%d)", cf.status); return -1; }
    for (int i = 0; i < 32; i++) ap_nueva[i] = true;
    return ap_listo(cf.bcmc_idx);
}
/* Recibe y reparte a la vez: segunda interfaz en el mismo canal que el router. Si el chip no quiere, la conexion se queda como estaba */
static void apx_begin(void) {
    if (c.apx) apx_off();
    if (c.state != ST_ONLINE || last_freq > 3000) { ap_como = -1; return; }
    hear_off(); struct mm_add_if_req *a = NEW(mm_add_if_req, MM_ADD_IF_REQ, TASK_MM); struct mm_add_if_cfm cf; if (!a) { ap_como = -1; return; }
    memcpy(ap_mac, lk.mac, 6); ap_mac[0] |= 2; ap_mac[0] ^= 4; memcpy(c.red.mac, ap_mac, 6);        /* la misma cuenta que hace el fabricante para la segunda */
    a->type = MM_AP; memcpy(a->addr.array, ap_mac, 6); if (ASK(a, MM_ADD_IF_CFM, &cf) || cf.status) { aic_log(LOGERROR, "el chip no acepto la segunda interfaz"); ap_como = -1; return; }
    ap_vif = cf.inst_nbr; c.apx = true; c.apf = (u16)last_freq; c.red.freq = last_freq; set_power_save();
    if (ap_sube(c.apf, c.ancho, c.cf1 ? c.cf1 : c.apf, c.cf2)) { apx_off(); ap_como = -1; return; }
    ap_junto = true; ap_on = true; ap_como = 2; aic_log(LOGINFO, "recibe y reparte a la vez en %d MHz", c.apf);
}
static void ap_begin(void) {
    apx_off();
    if (c.associated || c.conn_deadline) send_disconnect(3);
    c.want = c.insist = false; c.retry_at = 0; link_down(); hear_off(); set_state(ST_CONNECTING, 0, "");
    c.ap = true; if (set_vif(MM_AP)) { c.ap = false; stuck("no acepto ser repetidor"); return; }
    ap_vif = lk.vif; ap_junto = false;
    struct me_set_ps_mode_req *ps = NEW(me_set_ps_mode_req, ME_SET_PS_MODE_REQ, TASK_ME); if (ps) { ps->ps_state = MM_PS_MODE_OFF; ASK(ps, ME_SET_PS_MODE_CFM, NULL); }
    memcpy(c.red.mac, lk.mac, 6); memcpy(ap_mac, lk.mac, 6); if (ap_sube((u16)c.red.freq, PHY_CHNL_BW_20, (u32)c.red.freq, 0)) { ap_off(E_REJECTED); return; }
    ap_on = true; ap_como = 1; last_freq = c.red.freq; last_rate = 0; aic_log(LOGINFO, "repetidor encendido en %d MHz", c.red.freq); set_state(ST_AP, 0, "");
}
/* ---------- oir a los demas ---------- */
static int set_filter(bool todo) {
    struct mm_set_filter_req *r = NEW(mm_set_filter_req, MM_SET_FILTER_REQ, TASK_MM); if (!r) return -1;
    r->filter = 1u << 28 | 1u << 26 | 1u << 24 | 1u << 17 | 1u << 15 | 1u << 10 | 1u << 9 | 1u << 7 | 1u << 3 | 1u << 2 | (todo ? 1u << 6 | 1u << 4 : 0);
    return ASK(r, MM_SET_FILTER_CFM, NULL);
}
static void hear_off(void) {
    if (!c.oye) return;
    oyendo = 0; c.oye = 0; if (!c.fw_ready || usb_dead) return;
    set_filter(false); if (c.oye_vif >= 0) { struct mm_remove_if_req *q = NEW(mm_remove_if_req, MM_REMOVE_IF_REQ, TASK_MM); if (q) { q->inst_nbr = (u8)c.oye_vif; ASK(q, MM_REMOVE_IF_CFM, NULL); } } c.oye_vif = -1;
}
static void hear(int nivel) {
    if (c.apx && nivel > 1) nivel = 1;
    if (nivel <= 0 || c.state != ST_ONLINE) { hear_off(); return; }
    if (c.oye >= nivel) return;
    if (!c.oye) { c.oye_vif = -1; pthread_mutex_lock(&oido_mx); memset(oidos, 0, sizeof oidos); pthread_mutex_unlock(&oido_mx); if (set_filter(true)) { aic_log(LOGINFO, "este chip no deja oir a otros"); set_filter(false); return; } c.oye = 1; oyendo = 1; aic_log(LOGINFO, "oyendo a los aparatos de la red"); }
    if (nivel < 2 || c.oye_vif >= 0) return;
    struct mm_add_if_req *a = NEW(mm_add_if_req, MM_ADD_IF_REQ, TASK_MM); struct mm_add_if_cfm cf; if (!a) return;
    a->type = MM_MONITOR; memcpy(a->addr.array, lk.mac, 6); c.oye = 2; if (!ASK(a, MM_ADD_IF_CFM, &cf) && !cf.status) { c.oye_vif = cf.inst_nbr; aic_log(LOGINFO, "oido con interfaz de escucha"); }
}
/* ---------- examen del chip ----------
 * Preguntas que solo leen. No hay ninguna que escriba, cambie la radio, mueva patas ni entre en modo de fabrica.
 * Las ultimas tres no tienen explicado en el codigo del fabricante que contestan: por eso van al final, y si una traba
 * al chip se sabe cual fue. Una por vuelta, para no detener lo demas. El orden es el mismo que en Examen.kt */
enum { X_NADA, X_SI, X_NO, X_SIN_RED, X_SALTADA, X_TRABO };
#define T(id) (u16)((id) >> 10)
static const struct pregunta { const char *k; u16 id, cfm; u8 largo, red; u32 p[4]; } preg[] = {
    {"chip", DBG_MEM_READ_REQ, DBG_MEM_READ_CFM, 4, 0, {0x40500000}},
    {"firmware", MM_GET_FW_VERSION_REQ, MM_GET_FW_VERSION_CFM, 1, 0, {0}},
    {"mac", MM_GET_MAC_ADDR_REQ, MM_GET_MAC_ADDR_CFM, 4, 0, {1}},
    {"funciones", MM_VERSION_REQ, MM_VERSION_CFM, 0, 0, {0}},
    {"temperatura", MM_SET_VENDOR_HWCONFIG_REQ, MM_SET_VENDOR_HWCONFIG_CFM, sizeof(struct mm_get_chip_temp_req), 0, {CHIP_TEMP_GET_REQ}},
    {"compensa", MM_SET_VENDOR_SWCONFIG_REQ, MM_SET_VENDOR_SWCONFIG_CFM, 12, 0, {TEMP_COMP_GET_REQ}},
    {"banderas", MM_SET_VENDOR_SWCONFIG_REQ, MM_SET_VENDOR_SWCONFIG_CFM, 12, 0, {EXT_FLAGS_GET_REQ}},
    {"boton", MM_GET_WIFI_DISABLE_REQ, MM_GET_WIFI_DISABLE_CFM, 4, 0, {0}},
    {"descanso", DBG_GET_SYS_STAT_REQ, DBG_GET_SYS_STAT_CFM, 0, 0, {0}},
    {"enlace", MM_GET_STA_INFO_REQ, MM_GET_STA_INFO_CFM, 4, 1, {0}},
    {"tasas", ME_RC_STATS_REQ, ME_RC_STATS_CFM, 1, 1, {0}},
    {"reloj", DBG_MEM_READ_REQ, DBG_MEM_READ_CFM, 4, 0, {0x40500010}},
    {"pll", DBG_MEM_READ_REQ, DBG_MEM_READ_CFM, 4, 0, {0x40505010}},
    {"contadores", MM_GET_STATISTIC_REQ, MM_GET_STATISTIC_CFM, 16, 0, {0}},
    {"fabrica", DBG_EF_USRDATA_READ_REQ, DBG_EF_USRDATA_READ_CFM, 16, 0, {0}},
    {"filtro", MM_GET_APF_PROG_REQ, MM_GET_APF_PROG_CFM, 16, 0, {0}},
};
enum { N_PREG = sizeof preg / sizeof *preg };
/* Sobrevive a que el chip se reinicie, para poder decir que pregunta lo trabo */
static struct { bool va; int i; u32 cuales; int64_t desde; struct { u8 st; u16 n, ms; u8 d[512]; } r[N_PREG]; } ex; static pthread_mutex_t ex_mx = PTHREAD_MUTEX_INITIALIZER;
static void examen_pon(int i, u8 st, const u8 *d, size_t n, int ms) {
    pthread_mutex_lock(&ex_mx); ex.r[i].st = st; ex.r[i].n = (u16)n; ex.r[i].ms = (u16)ms; if (d) memcpy(ex.r[i].d, d, n < 512 ? n : 512); ex.i = i + 1; if (ex.i >= N_PREG) ex.va = false; pthread_mutex_unlock(&ex_mx);
}
static void examen_trabo(void) { pthread_mutex_lock(&ex_mx); if (ex.va) { ex.r[ex.i].st = X_TRABO; ex.va = false; } pthread_mutex_unlock(&ex_mx); }
static void examen_tick(int64_t t) {
    if (!ex.va) return;
    if ((c.scanning || c.conn_deadline || (c.associated && c.state != ST_ONLINE)) && t - ex.desde < 45000) return;     /* a media conexion no se estorba */
    int i = ex.i; const struct pregunta *q = &preg[i];
    if (!(ex.cuales >> i & 1)) { examen_pon(i, X_SALTADA, NULL, 0, 0); return; }
    if (q->red && !c.associated) { examen_pon(i, X_SIN_RED, NULL, 0, 0); return; }
    u8 *p = aic_msg_alloc(q->id, T(q->id), DRV_TASK_ID, q->largo); if (!p) { examen_pon(i, X_NO, NULL, 0, 0); return; }
    memcpy(p, q->p, q->largo); if (q->id == MM_GET_STA_INFO_REQ) { p[0] = lk.sta; memcpy(p + 1, "sta", 3); } else if (q->id == ME_RC_STATS_REQ) p[0] = lk.sta;
    static u8 d[512]; int antes = cmd_fail; int64_t t0 = now_ms(); cmd_ms = 1500; int e = aic_msg_send(p, 1, q->cfm, d, sizeof d); int ms = (int)(now_ms() - t0);
    if (!e) { examen_pon(i, X_SI, d, cmd_llego < sizeof d ? cmd_llego : sizeof d, ms); cmd_ms = 0; aic_log(LOGINFO, "examen: %s contesto %d bytes", q->k, (int)cmd_llego); return; }
    /* No contesto. Puede ser que no sepa, o que se haya trabado: se le pregunta algo que siempre contesta */
    struct dbg_mem_read_cfm r; bool vivo = !usb_dead && !rwnx_send_dbg_mem_read_req(&hw, 0x40500000, &r); cmd_ms = 0;
    aic_log(LOGINFO, "examen: %s no contesto; chip %s", q->k, vivo ? "vivo" : "trabado");
    if (vivo) { cmd_fail = antes; examen_pon(i, X_NO, NULL, 0, ms); return; }
    if (usb_dead) { ex.va = false; return; }        /* lo quitaron: no se culpa a la pregunta */
    examen_trabo(); stuck("examen");
}
void drv_examen(uint32_t cuales) { if (running) post(EV_EXAMEN, &cuales, 4); }
void drv_examen_dice(char *out, size_t cap) {
    size_t n = 0; out[0] = 0; pthread_mutex_lock(&ex_mx);
    n += (size_t)snprintf(out, cap, "va=%d\nvan=%d\nvendedor=%d\nantenas=%u,%u,%u,%u\nrcpi=%d,%d\nevm=%d,%d\n", ex.va, ex.i, inf.vendedor, oye_ant.antena[0], oye_ant.antena[1], oye_ant.antena[2], oye_ant.antena[3], oye_ant.rcpi[0], oye_ant.rcpi[1], oye_ant.evm[0], oye_ant.evm[1]);
    for (int i = 0; i < N_PREG; i++) {
        size_t m = ex.r[i].n; if (n + 60 + m * 2 >= cap) break;
        n += (size_t)snprintf(out + n, cap - n, "p|%s|%d|%d|%d|", preg[i].k, ex.r[i].st, (int)m, ex.r[i].ms); for (size_t k = 0; k < m; k++) n += (size_t)snprintf(out + n, cap - n, "%02x", ex.r[i].d[k]); out[n++] = '\n'; out[n] = 0;
    }
    pthread_mutex_unlock(&ex_mx);
}
static void handle(struct ev *e) {
    if (e->type != EV_GONE && e->type != EV_INIT && !c.fw_ready) return;
    switch (e->type) {
    case EV_INIT: {
        set_state(ST_LOADING, 0, ""); int r = bring_up();
        if (r) { set_state(ST_OFF, usb_dead ? E_UNPLUGGED : r, ""); break; }
        cmd_fail = 0; c.fw_ready = true; set_state(ST_READY, 0, ""); break; }
    case EV_AP: memcpy(&c.red, e->data, sizeof c.red); if (c.red.junto) { if (c.ap) ap_off(E_NONE); apx_begin(); } else ap_begin(); break;
    case EV_AP_OFF: ap_off(E_BY_USER); ap_como = 0; break;
    case EV_AP_OUT: if (c.ap || c.apx) ap_saca(e->data); break;
    case EV_AP_LOST: if (c.ap || c.apx) ap_perdido(e->data[0]); break;
    case EV_AP_EAPOL: if ((c.ap || c.apx) && e->len > 6) ap_eapol(e->data, e->data + 6, e->len - 6); break;
    case EV_MGMT: if (c.ap || c.apx) ap_mgmt(e->data, e->len); break;
    case EV_KICK: break;
    case EV_HEAR: hear(e->data[0]); break;
    case EV_EXAMEN: if (!ex.va) { pthread_mutex_lock(&ex_mx); memset(&ex, 0, sizeof ex); memcpy(&ex.cuales, e->data, 4); ex.desde = now_ms(); ex.va = true; pthread_mutex_unlock(&ex_mx); aic_log(LOGINFO, "examen: empieza"); } break;
    case EV_SCAN:
        if (c.scanning || c.ap) break;
        if (c.apx) { report_scan(); break; }       /* cambiar de canal dejaria a los conectados sin red */
        if (c.associated && c.state != ST_ONLINE) break;
        if (!c.associated && c.conn_deadline) break;
        c.pass_no = 0; if (start_scan(false, false)) { report_scan(); break; }
        if (c.state == ST_READY) set_state(ST_SCANNING, 0, "");
        break;
    case EV_CONNECT: {
        if (c.ap) ap_off(E_NONE);
        const u8 *d = e->data; c.insist = *d++; size_t sl = d[0];
        if (c.associated || c.conn_deadline) { send_disconnect(3); link_down(); }
        c.ssid_len = sl; memcpy(c.ssid, d + 1, sl); memset(c.pass, 0, sizeof c.pass); memcpy(c.pass, d + 1 + sl, e->len - 2 - sl); c.hs_fail = c.blind = 0;
        c.want = true; c.tries = 0; c.retry_at = 0; set_state(ST_CONNECTING, 0, "");
        if (c.scanning) { c.scan_for_connect = true; break; }
        if (pick_bss()) do_connect(); else if (c.want && start_scan(true, false)) give_up(E_NOT_FOUND, ""); break; }
    case EV_DISCONNECT:
        if (c.ap) { ap_off(E_BY_USER); break; }
        c.want = c.insist = false; c.retry_at = 0; memset(c.pass, 0, sizeof c.pass);
        if (c.associated || c.conn_deadline) send_disconnect(3);
        link_down(); set_state(ST_READY, E_BY_USER, ""); break;
    case EV_CONN_IND: on_conn_ind(e->data, e->len); break;
    case EV_DISC_IND: on_disc_ind(e->data, e->len); break;
    case EV_EAPOL: if (!c.ap) on_eapol(e->data, e->len); break;
    case EV_DHCP: on_dhcp(e->data, e->len); break;
    case EV_AUTH_REQ: sae_begin(); break;
    case EV_AUTH: on_auth(e->data, e->len); break;
    case EV_RA: on_ra(e->data, e->len); break;
    case EV_PEEK: if (c.state == ST_ONLINE && !c.scanning && !c.apx) peek(); break;
    case EV_REJOIN: if (c.state == ST_ONLINE) { aic_log(LOGINFO, "se vuelve a entrar a la red"); send_disconnect(3); link_down(); c.want = c.insist = true; c.tries = 0; set_state(ST_LOST, E_NONE, ""); c.retry_at = now_ms() + 200; } break;
    case EV_SCAN_DONE: scan_done(); break;
    case EV_CRASH: examen_trabo(); c.fw_ready = false; ap_off(0); ap_como = 0; link_down(); c.fw_ready = false; set_state(ST_OFF, E_CRASHED, ""); break;
    case EV_GONE: ex.va = false; c.fw_ready = false; ap_off(0); link_down(); c.fw_ready = false; if (c.state != ST_OFF) set_state(ST_OFF, E_UNPLUGGED, ""); break;
    default: break;
    }
}
static volatile bool ps_changed;
static void ask_link(int64_t t) {
    struct mm_get_sta_info_cfm s; info_at = t + 2000;
    struct mm_get_sta_info_compat_req *q = NEW(mm_get_sta_info_compat_req, MM_GET_STA_INFO_REQ, TASK_MM); if (!q) return;
    q->sta_idx = lk.sta; memcpy(q->pattern, "sta", 3);
    if (!ASK(q, MM_GET_STA_INFO_CFM, &s)) {
        inf.tx_rate = rate_de(s.rate_info); inf.failed = s.txfailed;
        if (cmd_llego < sizeof s) { inf.con_acks = false; inf.busy_pct = -1; return; }       /* el firmware de 2022 solo contesta 12 bytes: ni acuses ni canal ocupado */
        inf.con_acks = true; inf.acks = s.ack_succ_stat; inf.noacks = s.ack_fail_stat;
        u32 a = s.chan_time, b = s.chan_busy_time;      /* si son acumulados se usa la diferencia */
        if (a > inf.chan && b >= inf.busy && inf.chan) { a -= inf.chan; b -= inf.busy; }
        inf.busy_pct = a && b <= a ? (int)((uint64_t)b * 100 / a) : -1; inf.chan = s.chan_time; inf.busy = s.chan_busy_time;
    }
}
/* Cuanto de lo que se manda le llega al router, segun el propio chip */
static void ask_vel(int64_t t) {
    vel.at = t + 350; u8 *q = aic_msg_alloc(ME_RC_STATS_REQ, (u16)(ME_RC_STATS_REQ >> 10), DRV_TASK_ID, 1); if (!q) return;
    q[0] = lk.sta; static u8 d[256]; int antes = cmd_fail; cmd_ms = 1500; int e = aic_msg_send(q, 1, ME_RC_STATS_CFM, d, sizeof d); cmd_ms = 0;
    if (e) { if (!usb_dead) cmd_fail = antes; if (++vel.fallas >= 2) vel.mal = true; return; }
    vel.fallas = 0; if (cmd_llego < 142) { vel.mal = true; return; }
    pthread_mutex_lock(&vel_mx);
    if (memcmp(vel.antes, d, sizeof vel.antes)) {        /* la misma muestra no se cuenta dos veces */
        memcpy(vel.antes, d, sizeof vel.antes); vel.muestras++;
        for (int i = 0; i < 10; i++) {
            const u8 *x = d + 22 + i * 12; u32 n = x[0] | x[1] << 8, si = x[2] | x[3] << 8; int r = rate_de(x[6] | x[7] << 8); if (!n || !r) continue; if (si > n) si = n;
            for (int k = 0; k < N_VEL; k++) if (vel.tx[k].r == r || !vel.tx[k].n) { vel.tx[k].r = r; vel.tx[k].n += n; vel.tx[k].si += si; vel.tx[k].prob = (u16)(x[4] | x[5] << 8); break; }
        }
    }
    pthread_mutex_unlock(&vel_mx);
}
void drv_mira_enlace(bool on) { pthread_mutex_lock(&vel_mx); if (on && !vel.va) { memset(&vel, 0, sizeof vel); } vel.va = on; pthread_mutex_unlock(&vel_mx); }
void drv_enlace_dice(char *out, size_t cap) {
    pthread_mutex_lock(&vel_mx); size_t n = (size_t)snprintf(out, cap, "va=%d\nmuestras=%d\nmal=%d\n", vel.va, vel.muestras, vel.mal);
    for (int i = 0; i < N_VEL && n + 60 < cap; i++) if (vel.rx[i].n) n += (size_t)snprintf(out + n, cap - n, "r|%d|%d|%d|%u\n", vel.rx[i].r >> 24, vel.rx[i].r >> 12 & 0xfff, vel.rx[i].r & 0xfff, vel.rx[i].n);
    for (int i = 0; i < N_VEL && n + 60 < cap; i++) if (vel.tx[i].n) n += (size_t)snprintf(out + n, cap - n, "t|%d|%d|%d|%u|%u|%d\n", vel.tx[i].r >> 24, vel.tx[i].r >> 12 & 0xfff, vel.tx[i].r & 0xfff, vel.tx[i].n, vel.tx[i].si, vel.tx[i].prob * 100 / 65535);
    pthread_mutex_unlock(&vel_mx);
}
static void ask_temp(int64_t t) {
    if (inf.temp_bad || t < temp_at) return;
    struct mm_get_chip_temp_req *k = NEW(mm_get_chip_temp_req, MM_SET_VENDOR_HWCONFIG_REQ, TASK_MM); struct mm_set_vendor_hwconfig_cfm tc; if (!k) return;
    k->hwconfig_id = CHIP_TEMP_GET_REQ; temp_at = t + (watching ? 5000 : 15000);
    if (ASK(k, MM_SET_VENDOR_HWCONFIG_CFM, &tc) || cmd_llego < 5) { inf.temp_bad = true; inf.temp_ok = false; cmd_fail = 0; return; }        /* este firmware no la da, o contesta vacio */
    inf.temp = tc.chip_temp_cfm.degree; inf.temp_ok = inf.temp > -40 && inf.temp < 130 && inf.temp != 0;
}
/* Cada pocos segundos sin recibir nada se le pregunta al router si sigue ahi. Si no contesta, se
 * averigua quien fallo: con el chip vivo basta volver a entrar; si no, hay que reiniciarlo. */
static void watch(int64_t t) {
    if (c.state != ST_ONLINE || !lk.ip.gw) return;
    pthread_mutex_lock(&link_mx); int64_t quiet = t - last_good; pthread_mutex_unlock(&link_mx);
    if (quiet < 6000) { c.probes = 0; return; }
    if (t < c.probe_at) return;
    c.probe_at = t + 1000;
    if (++c.probes <= 6) { send_arp(1, NULL, lk.ip.gw); return; }
    struct dbg_mem_read_cfm r; c.probes = 0;
    bool alive = !rwnx_send_dbg_mem_read_req(&hw, 0x40500000, &r);
    aic_log(LOGERROR, "%d s sin saber del router; senal %d dBm, chip %s", (int)(quiet / 1000), last_rssi, alive ? "vivo" : "sin contestar");
    if (!alive) { stuck("no contesta"); return; }
    send_disconnect(3); retry_or_fail(E_DISCONNECTED, "sin respuesta");
}
static void tick(void) {
    if (!c.fw_ready) return;
    int64_t t = now_ms();
    if (cmd_fail >= 2) { stuck("no contesta"); return; }
    watch(t); if (!c.fw_ready) return;
    if (watching && c.associated && t > info_at) ask_link(t);
    if (c.associated || c.ap || c.apx) ask_temp(t);
    if (vel.va && !vel.mal && c.state == ST_ONLINE && !ex.va && !c.scanning && t > vel.at) ask_vel(t);
    if (c.ap || c.apx) ap_tick();
    if (c.cooled != cool_db) {      /* se vuelve a leer la tabla de potencia y se manda como al arrancar */
        c.cooled = cool_db; if (udev.chipid == PRODUCT_ID_AIC8800DW) rwnx_plat_userconfig_load_8800dw(&hw); else rwnx_plat_userconfig_load_8800dc(&hw);
        aic_log(LOGINFO, "potencia %d dB abajo por calor: %s", c.cooled, rwnx_send_txpwr_lvl_req(&hw) ? "no se pudo" : "listo");
    }
    sae_tick(t); if (!c.fw_ready) return;
    v6_tick(t); if (c.ip_at && (t > c.ip_at || lk.v6)) { c.ip_at = 0; if (ops.ip) ops.ip(ops.ctx, &c.lease.ip); }
    if (ps_changed) { ps_changed = false; set_power_save(); }
    if (c.scanning && t > c.scan_deadline) { aic_log(LOGERROR, "la busqueda no termino"); scan_done(); }
    if (c.conn_deadline && t > c.conn_deadline) {
        c.conn_deadline = 0; bool hs = c.associated && c.cur.akm != 8 && locked() && c.wpa.have_ptk; if (c.sae_step) sae_end(1); send_disconnect(1);
        if (hs) handshake_failed(""); else retry_or_fail(E_REJECTED, "tiempo");
    }
    if (c.retry_at && t > c.retry_at) { c.retry_at = 0; if (c.scanning) c.scan_for_connect = true; else if (start_scan(true, false)) give_up(E_NOT_FOUND, ""); }
    if (c.renew_at && t > c.renew_at && c.state == ST_ONLINE) { c.renew_at = 0; c.dhcp_type = 3; c.dhcp_try = 0; random_bytes(&c.xid, 4); c.dhcp_at = t; }
    dhcp_tick(t);
    examen_tick(t);
}
static void *ctl_main(void *u) {
    (void)u;
    while (!stopping) {
        pthread_mutex_lock(&q_mx);
        if (!q_head) { struct timespec t = at_ms(now_ms() + 100); pthread_cond_timedwait(&q_cv, &q_mx, &t); }
        struct ev *e = q_head; if (e) { q_head = e->next; if (!q_head) q_tail = &q_head; }
        pthread_mutex_unlock(&q_mx);
        if (e) { handle(e); free(e); }
        tick();
    }
    return NULL;
}

/* ---------- lo que llama la app ---------- */
int drv_start(const struct drv_ops *o, int is_dw) {
    if (running) return -1;
    static bool once; if (!once) {
        pthread_condattr_t a; pthread_condattr_init(&a); pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
        pthread_cond_init(&cmd_cv, &a); pthread_cond_init(&q_cv, &a); once = true;
    }
    ops = *o; udev.chipid = is_dw ? PRODUCT_ID_AIC8800DW : PRODUCT_ID_AIC8800DC;
    memset(&c, 0, sizeof c); memset(&lk, 0, sizeof lk); memset(&cmd, 0, sizeof cmd); n_list = 0; n_rx = n_tx = 0; last_rssi = last_freq = last_rate = cmd_fail = 0;
    memset(&inf, 0, sizeof inf); inf.busy_pct = -1; p_rx = p_tx = n_lost = n_late = 0; info_at = temp_at = 0; ps_changed = false; cool_db = 0; last_bw40 = -1;
    memset(&oye_ant, 0, sizeof oye_ant); pthread_mutex_lock(&ex_mx); ex.va = false; pthread_mutex_unlock(&ex_mx);
    drv_usb_rx(0, NULL, 0); drv_usb_rx(1, NULL, 0);
    usb_dead = stopping = false; running = true; post(EV_INIT, NULL, 0);
    if (pthread_create(&ctl_thread, NULL, ctl_main, NULL)) { running = false; return -1; }
    return 0;
}
static int order_reboot(void) {
    struct dbg_start_app_req *r = NEW(dbg_start_app_req, DBG_START_APP_REQ, TASK_DBG); if (!r) return -ENOMEM;
    r->bootaddr = 2000; r->boottype = HOST_START_APP_REBOOT; return rwnx_send_msg(&hw, r, 0, 0, NULL);
}
int drv_reboot_chip(const struct drv_ops *o) { if (running) return -1; ops = *o; usb_dead = false; int e = order_reboot(); usb_dead = true; return e; }
static void abort_commands(void) { pthread_mutex_lock(&cmd_mx); usb_dead = true; pthread_cond_broadcast(&cmd_cv); pthread_mutex_unlock(&cmd_mx); }
void drv_stop(bool reboot_chip) {
    if (!running) return;
    bool gone = usb_dead; stopping = true; post(EV_STOP, NULL, 0);
    if (!c.fw_ready || !reboot_chip) abort_commands();
    pthread_join(ctl_thread, NULL);
    if (reboot_chip && !gone) {
        usb_dead = false;
        if (c.associated && c.fw_ready) send_disconnect(3);
        /* Reinicio en 2 s, como rwnx_send_reboot: asi la proxima vez el chip empieza limpio */
        order_reboot();
    }
    usb_dead = true; ap_on = false; ap_acaba(); ap_junto = false; ap_como = 0; link_down(); memset(&c.wpa, 0, sizeof c.wpa); memset(c.pass, 0, sizeof c.pass);
    pthread_mutex_lock(&q_mx); while (q_head) { struct ev *e = q_head; q_head = e->next; free(e); } q_tail = &q_head; pthread_mutex_unlock(&q_mx);
    running = false;
}
void drv_latido(int ms) { ms = ms < 1 ? 0 : ms < 20 ? 20 : ms; bool cambia = !ms != !latido_ms; latido_ms = ms; if (running && cambia) ps_changed = true; }
int drv_ap_como(void) { return ap_como; }
void drv_ap_fin(void) { if (running) post(EV_AP_OFF, NULL, 0); }
bool drv_mi_ip(struct drv_ip *ip) { pthread_mutex_lock(&link_mx); bool on = lk.online && lk.ip.ip; *ip = lk.ip; pthread_mutex_unlock(&link_mx); return on; }
void drv_set_opts(const struct drv_opts *o) { bool ps = opt.power_save != o->power_save; opt = *o; if (running && ps) ps_changed = true; }
void drv_watch_link(bool on) { watching = on; }
void drv_ap(const uint8_t *ssid, size_t n, const char *pass, const struct drv_ap_opts *o, void (*sale)(const uint8_t *, size_t)) {
    struct ap_red r = {.ssid_n = (int)n, .freq = o->freq, .ip = o->ip, .aparte = o->aparte, .junto = o->junto}; if (!running || !n || n > 32 || strlen(pass) < 8 || strlen(pass) > 63) return;
    memcpy(r.ssid, ssid, n); strcpy(r.pass, pass); ap_sale = sale; ap_como = 0; post(EV_AP, &r, sizeof r); memset(&r, 0, sizeof r);
}
void drv_ap_saca(const uint8_t mac[6]) { if (running) post(EV_AP_OUT, mac, 6); }
void drv_oye(int nivel) { u8 v = (u8)nivel; if (running) post(EV_HEAR, &v, 1); }
void drv_oidos(char *out, size_t cap) {
    size_t n = 0; out[0] = 0; int64_t t = now_ms(); pthread_mutex_lock(&oido_mx);
    for (int i = 0; i < (int)ARRAY_SIZE(oidos) && n + 64 < cap; i++) if (oidos[i].n && t - oidos[i].at < 120000) { const u8 *m = oidos[i].mac; n += (size_t)snprintf(out + n, cap - n, "%02x:%02x:%02x:%02x:%02x:%02x|%d|%lld|%u\n", m[0], m[1], m[2], m[3], m[4], m[5], oidos[i].s16 / 16, (long long)(t - oidos[i].at), oidos[i].n); }
    pthread_mutex_unlock(&oido_mx);
}
void drv_peek(void) { if (running) post(EV_PEEK, NULL, 0); }
void drv_set_red(const struct drv_red *r) { pthread_mutex_lock(&pres_mx); pres_pide = *r; pthread_mutex_unlock(&pres_mx); }
void drv_rejoin(void) { if (running) post(EV_REJOIN, NULL, 0); }
void drv_cool(int db) { cool_db = db < 0 ? 0 : db > 9 ? 9 : db; }
void drv_find_hosts(char *out, size_t cap) {
    out[0] = 0; if (!running) return;
    pthread_mutex_lock(&link_mx); bool on = lk.online; uint32_t me = ntohl(lk.ip.ip); int prefix = lk.ip.prefix; n_hosts = 0; pthread_mutex_unlock(&link_mx);
    if (!on || prefix > 30) return;
    if (prefix < 22) prefix = 24;                   /* en redes enormes solo se revisa la vecindad */
    uint32_t mask = 0xffffffffu << (32 - prefix), net = me & mask, last = net | ~mask; finding = true;
    for (int turn = 0; turn < 3 && running; turn++) {
        for (uint32_t h = net + 1; h < last && running; h++) {
            if (h == me) continue;
            bool seen = false; pthread_mutex_lock(&link_mx); for (int k = 0; k < n_hosts; k++) if (hosts[k].ip == htonl(h)) seen = true; pthread_mutex_unlock(&link_mx);
            if (!seen) { send_arp(1, NULL, htonl(h)); usleep(prefix < 24 ? 1200 : 3000); }
        }
        usleep(500000);
    }
    finding = false; size_t n = 0; pthread_mutex_lock(&link_mx);
    for (int k = 0; k < n_hosts && n + 48 < cap; k++) {
        const u8 *i = (const u8 *)&hosts[k].ip, *m = hosts[k].mac;
        n += (size_t)snprintf(out + n, cap - n, "%d.%d.%d.%d|%02x:%02x:%02x:%02x:%02x:%02x\n", i[0], i[1], i[2], i[3], m[0], m[1], m[2], m[3], m[4], m[5]);
    }
    pthread_mutex_unlock(&link_mx);
}
void drv_info(char *out, size_t cap) {
    size_t n = 0; out[0] = 0; int64_t t = now_ms();
#define PUT(...) do { if (n < cap) n += (size_t)snprintf(out + n, cap - n, __VA_ARGS__); } while (0)
#define MACF "%02x:%02x:%02x:%02x:%02x:%02x\n"
#define MACV(m) (m)[0], (m)[1], (m)[2], (m)[3], (m)[4], (m)[5]
    if (!running) return;
    PUT("chip=%02x.%d\nfw=%s\nfunciones=%08x\nbanda5=%d\n", chip_id, chip_sub_id, inf.fw, inf.feat, c.band5);
    pthread_mutex_lock(&link_mx); bool as = lk.assoc, on = lk.online, qos = lk.qos, vi = lk.vi_ok; u8 bs[6], me[6]; memcpy(bs, lk.bssid, 6); memcpy(me, lk.mac, 6);
    unsigned long long a = p_rx, b = p_tx; pthread_mutex_unlock(&link_mx);
    PUT("mac=" MACF, MACV(me)); if (ap_como) PUT("reparte=%d\n", ap_como); if (latido_ms) PUT("latido=%d\n", latido_ms);
    if (inf.temp_ok) PUT("temperatura=%d\n", inf.temp); else if (inf.temp_bad) PUT("sin_temperatura=1\n");
    if (c.cooled) PUT("enfriando=%d\n", c.cooled);
    if (as) {
        struct bss k = c.cur; u32 r = inf.last_rx; int tx = inf.tx_rate;
        PUT("bssid=" MACF, MACV(bs));
        PUT("canal_mhz=%d\nseguridad=%d\ngrupo=%d\nintervalo=%d\nequipos=%d\ncarga_router=%d\nantenas_router=%d\nancho_router=%d\nwmm=%d\nprioridad=%d\naid=%d\n",
            last_freq, k.sec, k.group, k.interval, k.stations, k.load - 1, k.nss, k.width, qos, vi, inf.aid & 0x3fff);
        PUT("puede40=%d\nno_tolera40=%d\ncede20=%d\npmf=%d\nakm=%d\n", k.can40, k.picky, k.coex, k.pmf, k.akm); if (last_bw40 >= 0 && t - bw40_at < 15000) PUT("en40=%d\n", last_bw40);
        if (k.tsf) { uint64_t s = k.tsf / 1000000 + (uint64_t)(t - k.tsf_at) / 1000; if (s < 157680000) PUT("router_s=%llu\n", (unsigned long long)s); }        /* mas de 5 anos: el router no lo llena bien */
        if (last_rate) PUT("rx_mcs=%d\nrx_guarda=%d\nrx_flujos=%d\n", r & 15, r >> 8 & 3, r >> 16);
        if (tx) PUT("tx_gen=%d\ntx_ancho=%d\ntx_mbps=%d\n", tx >> 24, tx >> 12 & 0xfff, tx & 0xfff);
        PUT("tx_fallidos=%u\nocupado=%d\n", inf.failed, inf.busy_pct); if (inf.con_acks) PUT("tx_confirmados=%u\ntx_sin_confirmar=%u\n", inf.acks, inf.noacks);
    }
    PUT("paquetes_rx=%llu\npaquetes_tx=%llu\nperdidos=%llu\ntarde=%llu\n", a, b, (unsigned long long)n_lost, (unsigned long long)n_late);
    if (on) { u8 g[6]; bool x; pthread_mutex_lock(&link_mx); bool hay = arp_find(lk.ip.gw, g, &x); pthread_mutex_unlock(&link_mx); if (hay) PUT("puerta_mac=" MACF, MACV(g)); }
    if (on) PUT("en_linea_s=%lld\nrenta_s=%u\nrenta_queda_s=%lld\ndhcp=%u\nip_repetida=%d\nip_fija=%d\n", (long long)((t - online_at) / 1000), c.lease.seconds, (long long)((lease_until - t) / 1000), c.lease.server, ip_repetida, c.pres.fija.ip != 0);
}
void drv_scan(void) { if (running) post(EV_SCAN, NULL, 0); }
void drv_connect(const uint8_t *ssid, size_t sl, const char *pass, bool insist) {
    u8 b[128]; size_t pl = pass ? strlen(pass) : 0; if (!running || !sl || sl > 32 || pl > 64) return;
    b[0] = insist; b[1] = (u8)sl; memcpy(b + 2, ssid, sl); if (pl) memcpy(b + 2 + sl, pass, pl); post(EV_CONNECT, b, 2 + sl + pl); memset(b, 0, sizeof b);
}
void drv_disconnect(void) { if (running) post(EV_DISCONNECT, NULL, 0); }
void drv_get_stats(struct drv_stats *s) { pthread_mutex_lock(&link_mx); s->rx = n_rx; s->tx = n_tx; pthread_mutex_unlock(&link_mx); s->rssi = last_rssi; s->freq = last_freq; int r = last_rate; s->gen = r >> 24; s->width = r >> 12 & 0xfff; s->mbps = r & 0xfff; }
