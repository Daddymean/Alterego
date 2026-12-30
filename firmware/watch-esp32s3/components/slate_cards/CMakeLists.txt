idf_component_register(
    SRCS "slate_config.c" "slate_state.c" "slate_layout.c" "slate_ble_transport.c"
    INCLUDE_DIRS "include"
    REQUIRES watch_power
)
