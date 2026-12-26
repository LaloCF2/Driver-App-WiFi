/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stddef.h>
#include <stdint.h>
void sha1(const uint8_t *d, size_t n, uint8_t out[20]);
void hmac_sha1(const uint8_t *key, size_t klen, const uint8_t *d, size_t n, uint8_t out[20]);
void pbkdf2_sha1(const char *pass, const uint8_t *salt, size_t salt_len, int iter, uint8_t *out, size_t out_len);
void prf_sha1(const uint8_t *key, size_t klen, const char *label, const uint8_t *data, size_t dlen, uint8_t *out, size_t olen);
/* AES key unwrap (RFC 3394) con llave de 128 bits. n = bytes de salida, multiplo de 8. */
int aes_unwrap(const uint8_t kek[16], const uint8_t *in, uint8_t *out, size_t n);
/* Lo contrario: n bytes de entrada, n + 8 de salida */
void aes_wrap(const uint8_t kek[16], const uint8_t *in, uint8_t *out, size_t n);
int ct_equal(const uint8_t *a, const uint8_t *b, size_t n);
/* Para WPA3 (SAE) y las redes que usan SHA-256 */
void hmac_sha256(const uint8_t *key, size_t klen, const uint8_t *d, size_t n, uint8_t out[32]);
/* KDF-SHA256 de 802.11, 12.7.1.7.2 */
void kdf_sha256(const uint8_t *key, size_t klen, const char *label, const uint8_t *data, size_t dlen, uint8_t *out, size_t olen);
void aes_cmac(const uint8_t key[16], const uint8_t *d, size_t n, uint8_t out[16]);
