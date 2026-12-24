/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
#include <stddef.h>
#include <stdint.h>
int sim_start(int port);
int sim_tx(void *ctx, int msg, const uint8_t *buf, size_t len);
void sim_stop(void);
