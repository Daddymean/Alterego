#ifndef BLE_STORE_H
#define BLE_STORE_H
#define BLE_STORE_OBJ_TYPE_OUR_SEC 1
#define BLE_STORE_OBJ_TYPE_PEER_SEC 2
#define BLE_STORE_EVENT_OVERFLOW 1
#define BLE_STORE_EVENT_FULL 2
struct ble_store_status_event {
    int event_code;
    union {
        struct { int obj_type; } overflow;
        struct { int obj_type; } full;
    };
};
int ble_store_util_count(int type, int *out_count);
int ble_store_clear(void);
#endif
