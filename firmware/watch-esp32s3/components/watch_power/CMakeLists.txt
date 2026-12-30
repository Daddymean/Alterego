idf_component_register(
    SRCS "watch_power.c" "watch_hw_esp.c"
    INCLUDE_DIRS "include"
    REQUIRES esp_driver_i2c esp_driver_gpio esp_timer
)
