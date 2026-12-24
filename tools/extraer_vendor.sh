#!/bin/sh
# Vuelve a sacar del driver de Radxa las partes que se usan sin cambios.
# Uso: tools/extraer_vendor.sh /ruta/a/aic8800/src/USB/driver_fw/drivers/aic8800/aic8800_fdrv
# (con debian/patches/series ya aplicado). Las cabeceras *_extract.h son recortes a mano.
set -e
S=$1; D="$(dirname "$0")/../app/src/main/cpp/vendor"
cp "$S"/lmac_types.h "$S"/lmac_mac.h "$S"/lmac_msg.h "$S"/reg_access.h "$S"/aicwf_compat_8800dc.c "$S"/aicwf_compat_8800dc.h "$D/"
f() { awk -v n="$1" '$0 ~ "^(int|void|static int|static void|static)[^;]*[ *]"n"\\(" {p=1} p{print} p&&/^}/{print "";exit}' "$2"; }
{ printf '/* Extraido sin cambios de radxa-pkg/aic8800 (GPL-2.0) */\n#include "rwnx_main.h"\n'
  for x in reset version_req key_add key_del coex_req rf_config_req get_macaddr_req set_stack_start_req get_fw_version_req txpwr_lvl_req txpwr_ofst_req me_set_control_port_req dbg_mem_read_req dbg_mem_write_req dbg_mem_mask_write_req dbg_mem_block_write_req dbg_start_app_req; do f rwnx_send_$x "$S/rwnx_msg_tx.c"; done; } > "$D/msg_tx_extract.c"
