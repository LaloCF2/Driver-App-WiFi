/* Entrada a redes WPA3-Personal: SAE (IEEE 802.11-2020, 12.4) con la curva P-256 (grupo 19).
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
enum { SAE_COMMIT = 98, SAE_CONFIRM = 34 };     /* grupo, escalar y punto; contador y firma */
struct sae { uint32_t rnd[8], pwe[2][8]; uint8_t commit[SAE_COMMIT], peer[SAE_COMMIT], kck[32], pmk[32], pmkid[16]; uint16_t sent; bool have_peer, done; };
/* rnd y mask: 32 bytes al azar cada uno. false si esa pareja no sirve (hay que sacar otra) */
bool sae_start(struct sae *s, const uint8_t me[6], const uint8_t ap[6], const char *pass, const uint8_t rnd[32], const uint8_t mask[32]);
/* Compromiso del punto de acceso (desde el grupo). false si no es valido */
bool sae_peer(struct sae *s, const uint8_t *c, size_t n);
void sae_confirm(struct sae *s, uint8_t out[SAE_CONFIRM]);
bool sae_check(struct sae *s, const uint8_t *c, size_t n);
