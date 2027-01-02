# Desktop-only 410x502 LVGL 9 + SDL2 simulator for the Waveshare 2.06" watch somatic HUD.
# This project is never referenced by firmware/watch-esp32s3 (the ESP-IDF watch build).
cmake_minimum_required(VERSION 3.16)
project(watch_hud_sim C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

# Pinned LVGL 9.5.0 (MIT). Fetched at configure time; nothing is vendored into git.
set(LVGL_VERSION "v9.5.0")
set(LVGL_COMMIT "85aa60d18b3d5e5588d7b247abf90198f07c8a63")
include(FetchContent)
FetchContent_Declare(lvgl
  GIT_REPOSITORY https://github.com/lvgl/lvgl.git
  GIT_TAG ${LVGL_COMMIT}
  GIT_SHALLOW FALSE)
set(LV_CONF_INCLUDE_SIMPLE ON CACHE BOOL "" FORCE)
set(CONFIG_LV_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(CONFIG_LV_BUILD_DEMOS OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(lvgl)

find_package(SDL2 REQUIRED)

add_executable(watch_hud_sim main.c hud_view.c hud_model.c)
target_include_directories(watch_hud_sim PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(watch_hud_sim PRIVATE -Wall -Wextra -Werror)
if(TARGET SDL2::SDL2)
  target_link_libraries(watch_hud_sim PRIVATE lvgl SDL2::SDL2)
else()
  target_include_directories(watch_hud_sim PRIVATE ${SDL2_INCLUDE_DIRS})
  target_link_libraries(watch_hud_sim PRIVATE lvgl ${SDL2_LIBRARIES})
endif()

# Virtual-device CI simulator linking real portable C11 watch firmware components.
set(FW_COMP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../firmware/watch-esp32s3/components")
add_executable(virtual_watch_sim
  virtual_watch_sim.c
  "${FW_COMP_DIR}/watch_power/watch_power.c"
  "${FW_COMP_DIR}/gadgetbridge_ble/gadgetbridge_ble.c"
  "${FW_COMP_DIR}/buzzlink_audio/buzz_crc16.c"
  "${FW_COMP_DIR}/buzzlink_audio/buzz_proto.c"
  "${FW_COMP_DIR}/buzzlink_audio/buzz_audio_watch.c"
  "${FW_COMP_DIR}/slate_cards/slate_config.c"
  "${FW_COMP_DIR}/slate_cards/slate_state.c"
  "${FW_COMP_DIR}/slate_cards/slate_layout.c"
  "${FW_COMP_DIR}/slate_cards/slate_ble_transport.c"
  "${FW_COMP_DIR}/slate_cards/slate_ui_lvgl.c"
  "${FW_COMP_DIR}/voice_dial/voice_dial.c"
  "${FW_COMP_DIR}/voice_dial/voice_dial_ui_lvgl.c"
  "${FW_COMP_DIR}/deskbot_face/deskbot_face.c"
  "${FW_COMP_DIR}/deskbot_face/deskbot_face_ui_lvgl.c")
target_include_directories(virtual_watch_sim PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}
  "${FW_COMP_DIR}/watch_power/include"
  "${FW_COMP_DIR}/gadgetbridge_ble/include"
  "${FW_COMP_DIR}/buzzlink_audio/include"
  "${FW_COMP_DIR}/slate_cards/include"
  "${FW_COMP_DIR}/voice_dial/include"
  "${FW_COMP_DIR}/deskbot_face/include")
target_compile_options(virtual_watch_sim PRIVATE -Wall -Wextra -Werror)
target_link_libraries(virtual_watch_sim PRIVATE lvgl m)

# Model + parser unit tests (no LVGL needed).
add_executable(test_hud_model test_hud_model.c hud_model.c)
target_compile_options(test_hud_model PRIVATE -Wall -Wextra -Werror)

enable_testing()
add_test(NAME hud_model COMMAND test_hud_model)
