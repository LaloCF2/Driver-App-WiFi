/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

enum wpa_group { GROUP_CCMP = 4, GROUP_TKIP = 2 };
enum wpa_result { WPA_IGNORED = 0, WPA_REPLY, WPA_INSTALL, WPA_GROUP_REKEY, WPA_BAD_MIC, WPA_ERROR };

struct wpa {
    uint8_t pmk[32], ptk[48], snonce[32], anonce[32];
    uint8_t aa[6], spa[6];
    uint8_t rsn_ie[64]; size_t rsn_ie_len;   /* el que mandamos al asociarnos */
    uint8_t replay[8]; bool replay_set, have_ptk, installed;
    uint8_t tk[16];
    uint8_t gtk[32]; size_t gtk_len; int gtk_idx;
    int akm;                    /* 2: WPA2; 6: WPA2 con SHA-256; 8: WPA3 (SAE) */
    uint8_t igtk[16]; int igtk_idx; bool has_igtk;      /* protege los avisos del router (PMF) */
};

/* Trama EAPOL de respuesta (sin cabecera Ethernet) */
struct wpa_out { uint8_t buf[256]; size_t len; };

void wpa_psk(const char *pass, const uint8_t *ssid, size_t ssid_len, uint8_t pmk[32]);
void wpa_start(struct wpa *w, const uint8_t aa[6], const uint8_t spa[6], const uint8_t snonce[32]);
/* Procesa una trama del punto de acceso. Devuelve que hay que hacer despues de mandar out. */
enum wpa_result wpa_rx(struct wpa *w, const uint8_t *eapol, size_t len, struct wpa_out *out);
