# Companion Protocol Phase 2 watch firmware scaffold (Waveshare ESP32-S3-Touch-AMOLED-2.06).
cmake_minimum_required(VERSION 3.16)

include($ENV{IDF_PATH}/tools/cmake/project.cmake)
project(companion_watch)

# Upstream libopus SILK NLSF2A.c triggers a known GCC 12+ -Werror=maybe-uninitialized false positive;
# scope suppression strictly to esphome__micro-opus while keeping -Werror on Alterego code.
idf_component_get_property(micro_opus_lib esphome__micro-opus COMPONENT_LIB)
target_compile_options(${micro_opus_lib} PRIVATE -Wno-error=maybe-uninitialized)
