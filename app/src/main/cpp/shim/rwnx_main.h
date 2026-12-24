/*
 * Capa que hace creer al codigo del driver original (pensado para el kernel de
 * Linux) que sigue en casa. Aqui solo vive lo que ese codigo necesita: tipos,
 * registro de mensajes y las funciones que manda llamar.
 *
 * SPDX-License-Identifier: GPL-2.0-only
 */
#ifndef AIC_SHIM_RWNX_MAIN_H
#define AIC_SHIM_RWNX_MAIN_H

#include <linux/types.h>
#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>
#include <string.h>
#include <stdlib.h>
#include <errno.h>

/* Mismas opciones con las que se compila el driver para USB */
#define CONFIG_RWNX_FULLMAC 1
#define CONFIG_ROM_PATCH_EN 1
#define CONFIG_VRF_DCDC_MODE 1
#define CONFIG_DPD 1
#define CONFIG_FORCE_DPD_CALIB 1
#define CONFIG_USB_BT 1
#define AICWF_USB_SUPPORT 1
#define AICWF_RX_REORDER 1
#define AICWF_ARP_OFFLOAD 1
#define USE_5G 1

typedef uint8_t u8;
typedef int8_t s8;
typedef uint16_t u16;
typedef int16_t s16;
typedef uint32_t u32;
typedef int32_t s32;
typedef uint64_t u64;
typedef uint16_t __le16;
typedef uint32_t __le32;
typedef int gfp_t;

#ifndef __packed
#define __packed __attribute__((packed))
#endif
#ifndef BIT
#define BIT(n) (1UL << (n))
#endif
#define KERNEL_VERSION(a, b, c) (((a) << 16) + ((b) << 8) + (c))
#define LINUX_VERSION_CODE KERNEL_VERSION(6, 8, 0)
#ifndef __bitwise
#define __bitwise
#endif
#define ETH_ALEN 6
#define GFP_KERNEL 0
#define GFP_ATOMIC 0
#define KERN_CRIT ""
#define ARRAY_SIZE(a) (sizeof(a) / sizeof((a)[0]))
#define kzalloc(n, f) calloc(1, (n))
#define kfree(p) free(p)

/* Registro */
#include "../log.h"
#define AICWFDBG(level, ...) aic_log(level, __VA_ARGS__)
#define printk(...) aic_log(LOGINFO, __VA_ARGS__)
#define RWNX_DBG(...) do { } while (0)
#define RWNX_FN_ENTRY_STR ""
#define print_hex_dump_bytes(...) do { } while (0)

#include "lmac_types.h"
#include "lmac_mac.h"
#include "lmac_msg.h"
#include "../vendor/platform_types_extract.h"
#include "../vendor/ipc_extract.h"

enum { PRODUCT_ID_AIC8801 = 0, PRODUCT_ID_AIC8800DC, PRODUCT_ID_AIC8800DW, PRODUCT_ID_AIC8800DLN,
       PRODUCT_ID_AIC8800D80N, PRODUCT_ID_AIC8800D81, PRODUCT_ID_AIC8800D81X2, PRODUCT_ID_AIC8800D89X2 };

struct rwnx_usbdev { int chipid; };
struct rwnx_hw { struct rwnx_usbdev *usbdev; };

extern int testmode;
extern u8 chip_id, chip_sub_id, chip_mcu_id;
#define CHIP_ID_H_MASK 0xC0
#define IS_CHIP_ID_H() ((chip_id & CHIP_ID_H_MASK) == CHIP_ID_H_MASK)

/* Mensajes hacia el chip */
void *aic_msg_alloc(u16 id, u16 dest, u16 src, u16 param_len);
void aic_msg_free(const void *param);
int aic_msg_send(const void *param, int reqcfm, u16 cfm_id, void *cfm, size_t cfm_size);
#define rwnx_msg_zalloc(id, dest, src, len) aic_msg_alloc((id), (dest), (src), (u16)(len))
#define rwnx_msg_free(hw, p) aic_msg_free(p)
/* sizeof(*(cfm)) evita que una respuesta mas larga de lo esperado escriba de mas */
#define rwnx_send_msg(hw, p, req, id, cfm) \
    aic_msg_send((p), (req), (id), (cfm), _Generic((cfm), void *: (size_t)0, default: sizeof(*(cfm))))

/* Archivos del firmware (vienen dentro del APK) */
int rwnx_request_firmware_common(struct rwnx_hw *hw, u32 **buffer, const char *filename);
void rwnx_release_firmware_common(u32 **buffer);

int rwnx_send_reset(struct rwnx_hw *hw);
int rwnx_send_version_req(struct rwnx_hw *hw, struct mm_version_cfm *cfm);
int rwnx_send_key_add(struct rwnx_hw *hw, u8 vif_idx, u8 sta_idx, bool pairwise, u8 *key, u8 key_len,
                      u8 key_idx, u8 cipher_suite, struct mm_key_add_cfm *cfm);
int rwnx_send_key_del(struct rwnx_hw *hw, uint8_t hw_key_idx);
int rwnx_send_coex_req(struct rwnx_hw *hw, u8_l disable_coexnull, u8_l enable_nullcts);
int rwnx_send_rf_config_req(struct rwnx_hw *hw, u8_l ofst, u8_l sel, u8_l *tbl, u16_l len);
int rwnx_send_rf_calib_req(struct rwnx_hw *hw, struct mm_set_rf_calib_cfm *cfm);
int rwnx_send_get_macaddr_req(struct rwnx_hw *hw, struct mm_get_mac_addr_cfm *cfm);
int rwnx_send_set_stack_start_req(struct rwnx_hw *hw, u8_l on, u8_l efuse_valid, u8_l set_vendor_info,
                                  u8_l fwtrace_redir_en, struct mm_set_stack_start_cfm *cfm);
int rwnx_send_get_fw_version_req(struct rwnx_hw *hw, struct mm_get_fw_version_cfm *cfm);
int rwnx_send_txpwr_lvl_req(struct rwnx_hw *hw);
int rwnx_send_txpwr_ofst_req(struct rwnx_hw *hw);
int rwnx_send_me_set_control_port_req(struct rwnx_hw *hw, bool opened, u8 sta_idx);
int rwnx_send_dbg_mem_read_req(struct rwnx_hw *hw, u32 mem_addr, struct dbg_mem_read_cfm *cfm);
int rwnx_send_dbg_mem_write_req(struct rwnx_hw *hw, u32 mem_addr, u32 mem_data);
int rwnx_send_dbg_mem_mask_write_req(struct rwnx_hw *hw, u32 mem_addr, u32 mem_mask, u32 mem_data);
int rwnx_send_dbg_mem_block_write_req(struct rwnx_hw *hw, u32 mem_addr, u32 mem_size, u32 *mem_data);
int rwnx_send_dbg_start_app_req(struct rwnx_hw *hw, u32 boot_addr, u32 boot_type);
void get_userconfig_txpwr_lvl_v2_in_fdrv(txpwr_lvl_conf_v2_t *txpwr_lvl_v2);
void get_userconfig_txpwr_ofst_in_fdrv(txpwr_ofst_conf_t *txpwr_ofst);
void get_userconfig_txpwr_ofst(txpwr_ofst_conf_t *txpwr_ofst);
void get_userconfig_txpwr_loss(txpwr_loss_conf_t *txpwr_loss);
void get_userconfig_xtal_cap(xtal_cap_conf_t *xtal_cap);
void rwnx_plat_userconfig_parsing(char *buffer, int size);
int rwnx_plat_bin_fw_upload_2(struct rwnx_hw *hw, u32 fw_addr, char *filename);

#endif
