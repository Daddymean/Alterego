idf_component_register(SRCS "main.c" "ble_gatt_server.c" "wake_word_engine.c" "board_waveshare_206.c"
                       INCLUDE_DIRS "."
                       REQUIRES companion_protocol somatic_hud bt nvs_flash esp_timer esp_driver_gpio esp_driver_spi esp_driver_i2c)
