#ifndef BLE_SM_H
#define BLE_SM_H
#include <stdint.h>
#define BLE_SM_IOACT_NUMCMP 4
#define BLE_SM_PAIR_KEY_DIST_ENC 1u
#define BLE_SM_PAIR_KEY_DIST_ID 2u
struct ble_sm_io {
    uint8_t action;
    uint8_t numcmp_accept;
};
int ble_sm_inject_io(uint16_t conn_handle, struct ble_sm_io *pkey);
#endif
