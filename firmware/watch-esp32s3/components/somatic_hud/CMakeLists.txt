# Shared 410x502 somatic HUD renderer and touch hit-tester. Pure C11.
idf_component_register(SRCS "somatic_hud.c"
                       INCLUDE_DIRS "include"
                       REQUIRES companion_protocol)
