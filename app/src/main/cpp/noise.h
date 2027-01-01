/* Las piezas de WireGuard: X25519, ChaCha20-Poly1305 y BLAKE2s.
 * SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
void x25519(uint8_t out[32], const uint8_t k[32], const uint8_t u[32]);
/* llave de 0 a 32 bytes; varios trozos seguidos con blake2s_v */
void blake2s(uint8_t *out, size_t on, const uint8_t *key, size_t kn, const uint8_t *d, size_t n);
void blake2s2(uint8_t out[32], const uint8_t *a, size_t an, const uint8_t *b, size_t bn);
void hmac_blake2s(uint8_t out[32], const uint8_t *key, size_t kn, const uint8_t *d, size_t n);
/* out: n + 16. contador: los 8 bytes bajos del numero */
void sella(uint8_t *out, const uint8_t key[32], uint64_t contador, const uint8_t *ad, size_t an, const uint8_t *d, size_t n);
bool abre_sello(uint8_t *out, const uint8_t key[32], uint64_t contador, const uint8_t *ad, size_t an, const uint8_t *d, size_t n);      /* n incluye los 16 del sello */
bool abre_xsello(uint8_t *out, const uint8_t key[32], const uint8_t nonce[24], const uint8_t *ad, size_t an, const uint8_t *d, size_t n);
