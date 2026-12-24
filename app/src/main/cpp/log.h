/* SPDX-License-Identifier: GPL-2.0-only */
#pragma once
enum { LOGERROR = 1, LOGINFO = 2, LOGTRACE = 4, LOGDEBUG = 8 };
void aic_log(int level, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
