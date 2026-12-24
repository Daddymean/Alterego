#ifndef BLE_HS_H
#define BLE_HS_H
#include <stdint.h>
#define BLE_HS_CONN_HANDLE_NONE 0xFFFFu
#define BLE_HS_FOREVER 0x7FFFFFFF
#define BLE_HS_EUNKNOWN 1
#define BLE_HS_ESTORE_CAP 2
#define BLE_HS_IO_DISPLAY_YESNO 1
#define BLE_HS_IO_NO_INPUT_OUTPUT 3
#define BLE_ATT_ERR_READ_NOT_PERMITTED 0x02
#define BLE_ATT_ERR_INSUFFICIENT_AUTHEN 0x05
#define BLE_ATT_ERR_INVALID_ATTR_VALUE_LEN 0x0d
#define BLE_ATT_ERR_UNLIKELY 0x0e
#define BLE_ERR_REM_USER_CONN_TERM 0x13
struct os_mbuf { uint8_t dummy; };
struct ble_store_status_event;
typedef int (*ble_store_status_fn)(struct ble_store_status_event *event, void *arg);
struct ble_hs_cfg_s {
    void (*reset_cb)(int reason);
    void (*sync_cb)(void);
    ble_store_status_fn store_status_cb;
    uint8_t sm_io_cap;
    unsigned sm_bonding:1;
    unsigned sm_mitm:1;
    unsigned sm_sc:1;
    uint8_t sm_our_key_dist;
    uint8_t sm_their_key_dist;
};
extern struct ble_hs_cfg_s ble_hs_cfg;
int ble_hs_mbuf_to_flat(const struct os_mbuf *om, void *flat, uint16_t max_len, uint16_t *out_copy_len);
struct os_mbuf *ble_hs_mbuf_from_flat(const void *buf, uint16_t len);
int ble_hs_id_infer_auto(int privacy, uint8_t *out_addr_type);
int ble_att_set_preferred_mtu(uint16_t mtu);
uint16_t ble_att_mtu(uint16_t conn_handle);
#endif
