idf_component_register(SRCS "main.c" "ble_gatt_server.c" "wake_word_engine.c" "companion_downlink_app.c"
                       INCLUDE_DIRS "."
                       REQUIRES companion_protocol bt nvs_flash esp_timer esp_driver_gpio)
