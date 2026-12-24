#ifndef BLE_GAP_H
#define BLE_GAP_H
#include <stdint.h>
#include "host/ble_hs.h"
#include "host/ble_uuid.h"
#define BLE_GAP_EVENT_CONNECT 0
#define BLE_GAP_EVENT_DISCONNECT 1
#define BLE_GAP_EVENT_ENC_CHANGE 2
#define BLE_GAP_EVENT_SUBSCRIBE 3
#define BLE_GAP_EVENT_REPEAT_PAIRING 4
#define BLE_GAP_EVENT_PARING_COMPLETE 5
#define BLE_GAP_EVENT_MTU 6
#define BLE_GAP_EVENT_ADV_COMPLETE 7
#define BLE_GAP_EVENT_PASSKEY_ACTION 8
#define BLE_GAP_REPEAT_PAIRING_IGNORE 2
#define BLE_HS_ADV_F_DISC_GEN 0x02u
#define BLE_HS_ADV_F_BREDR_UNSUP 0x04u
#define BLE_GAP_CONN_MODE_UND 2
#define BLE_GAP_DISC_MODE_GEN 2
struct ble_gap_sec_state { unsigned encrypted:1; unsigned bonded:1; };
struct ble_gap_conn_desc { struct ble_gap_sec_state sec_state; };
struct ble_gap_passkey_params { uint8_t action; uint32_t numcmp; };
struct ble_gap_event {
    uint8_t type;
    union {
        struct { int status; uint16_t conn_handle; } connect;
        struct { int status; uint16_t conn_handle; } enc_change;
        struct { uint16_t conn_handle; uint16_t attr_handle; uint8_t cur_notify; } subscribe;
        struct { uint16_t conn_handle; struct ble_gap_passkey_params params; } passkey;
        struct { int status; } pairing_complete;
        struct { uint16_t value; } mtu;
    };
};
struct ble_hs_adv_fields {
    uint8_t flags;
    const uint8_t *name;
    uint8_t name_len;
    unsigned name_is_complete:1;
    ble_uuid128_t *uuids128;
    uint8_t num_uuids128;
    unsigned uuids128_is_complete:1;
};
struct ble_gap_adv_params { uint8_t conn_mode; uint8_t disc_mode; };
typedef int (*ble_gap_event_fn)(struct ble_gap_event *, void *);
int ble_gap_conn_find(uint16_t handle, struct ble_gap_conn_desc *out);
int ble_gap_terminate(uint16_t handle, uint8_t reason);
int ble_gap_security_initiate(uint16_t handle);
int ble_gap_adv_set_fields(const struct ble_hs_adv_fields *f);
int ble_gap_adv_rsp_set_fields(const struct ble_hs_adv_fields *f);
int ble_gap_adv_start(uint8_t addr_type, const void *dir, int32_t dur, const struct ble_gap_adv_params *p, ble_gap_event_fn cb, void *arg);
#endif
