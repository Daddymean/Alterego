idf_component_register(
    SRCS "buzz_crc16.c" "buzz_proto.c" "buzz_audio_watch.c" "buzz_opus_enc.c" "buzz_audio_esp.c"
    INCLUDE_DIRS "include"
    REQUIRES watch_power esp_driver_i2s esp_driver_i2c esp_driver_gpio esp_timer esphome__micro-opus
)
