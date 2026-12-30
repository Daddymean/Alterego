set(srcs "live_peer_esp.c")
if(CONFIG_COMPANION_WEBRTC_LIVE_PEER)
    list(APPEND srcs "live_peer.c")
endif()
idf_component_register(
    SRCS ${srcs}
    INCLUDE_DIRS "include"
    REQUIRES buzzlink_audio watch_power
)
