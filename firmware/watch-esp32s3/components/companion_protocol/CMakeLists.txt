# Portable Companion Protocol v1 core. No ESP-IDF dependencies.
idf_component_register(SRCS "companion_protocol.c" "companion_downlink.c" "companion_runtime.c"
                       INCLUDE_DIRS "include")
