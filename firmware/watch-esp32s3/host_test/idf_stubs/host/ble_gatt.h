#ifndef BLE_GATT_H
#define BLE_GATT_H
#include <stdint.h>
#include "host/ble_hs.h"
#include "host/ble_uuid.h"
#define BLE_GATT_SVC_TYPE_PRIMARY 1
#define BLE_GATT_ACCESS_OP_WRITE_CHR 2
#define BLE_GATT_CHR_F_WRITE 0x0008u
#define BLE_GATT_CHR_F_NOTIFY 0x0010u
#define BLE_GATT_CHR_F_NOTIFY_INDICATE_ENC 0x0200u
#define BLE_GATT_CHR_F_WRITE_ENC 0x0400u
struct ble_gatt_access_ctxt { int op; struct os_mbuf *om; };
typedef int (*ble_gatt_access_fn)(uint16_t, uint16_t, struct ble_gatt_access_ctxt *, void *);
struct ble_gatt_chr_def {
    const ble_uuid_t *uuid;
    ble_gatt_access_fn access_cb;
    uint16_t flags;
    uint16_t *val_handle;
};
struct ble_gatt_svc_def {
    uint8_t type;
    const ble_uuid_t *uuid;
    const struct ble_gatt_chr_def *characteristics;
};
int ble_gatts_count_cfg(const struct ble_gatt_svc_def *svcs);
int ble_gatts_add_svcs(const struct ble_gatt_svc_def *svcs);
int ble_gatts_notify_custom(uint16_t conn_handle, uint16_t attr_handle, struct os_mbuf *om);
#endif
