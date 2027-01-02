/*
 * Bounded portable C11 WebRTC/Opus offerer transport for Waveshare
 * ESP32-S3-Touch-AMOLED-2.06 (opt-in behind CONFIG_COMPANION_WEBRTC_LIVE_PEER=n).
 *
 * Clean-room adaptation from openai/openai-live-esp32 (packages/peer +
 * components/live_peer, Apache-2.0). Never links espressif/esp_audio_codec and
 * never copies 1.8"/1.75" board examples; audio routes through buzzlink_audio
 * and Apache-2.0 esphome/micro-opus.
 *
 * Upstream: https://github.com/openai/openai-live-esp32
 * Commit: 4d7aacd963479d09f14b685946e8e4d0c42b8fa2
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef LIVE_PEER_H
#define LIVE_PEER_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "buzz_audio_watch.h"

#ifdef __cplusplus
extern "C" {
#endif

#define LP_STUN_HEADER_BYTES      20u
#define LP_STUN_MAGIC_COOKIE      0x2112A442u
#define LP_STUN_BINDING_REQUEST   0x0001u
#define LP_STUN_BINDING_RESPONSE  0x0101u
#define LP_STUN_ATTR_XOR_MAPPED   0x0020u
#define LP_STUN_TXID_BYTES        12u

#define LP_RTP_HEADER_BYTES       12u
#define LP_RTP_OPUS_DEFAULT_PT    111u
#define LP_RTP_OPUS_CLOCK_HZ      48000u
#define LP_RTP_OPUS_FRAME_SAMPLES 960u  /* 20 ms at 48 kHz RTP clock */
#define LP_RTP_MAX_OPUS_BYTES     1188u /* MTU-safe bounded Opus payload */

#define LP_ICE_UFRAG_MAX          33u
#define LP_ICE_PWD_MAX            65u
#define LP_FP_SHA256_LEN          95u   /* 32 hex bytes separated by 31 colons */
#define LP_FP_SHA256_BUF          (LP_FP_SHA256_LEN + 1u)
#define LP_SDP_MAX_BYTES          1024u

typedef enum {
    LP_SDP_OFFER = 0,
    LP_SDP_ANSWER = 1,
} lp_sdp_type_t;

typedef enum {
    LP_STATE_NEW = 0,
    LP_STATE_GATHERING,
    LP_STATE_CHECKING,
    LP_STATE_CONNECTED,
    LP_STATE_DISCONNECTED,
    LP_STATE_FAILED,
    LP_STATE_CLOSED,
} lp_state_t;

typedef enum {
    LP_CODEC_NONE = 0,
    LP_CODEC_OPUS = 1, /* 20 ms pre-encoded frames, 48 kHz RTP clock */
} lp_media_codec_t;

typedef enum {
    LP_DC_NONE = 0,
    LP_DC_STRING,
    LP_DC_BINARY,
} lp_datachannel_type_t;

typedef enum {
    LP_PKT_UNKNOWN = 0,
    LP_PKT_STUN,
    LP_PKT_DTLS,
    LP_PKT_RTP,
    LP_PKT_RTCP,
} lp_packet_kind_t;

typedef enum {
    LP_OK = 0,
    LP_ERR_NULL,
    LP_ERR_STATE,
    LP_ERR_BUFFER,
    LP_ERR_CODEC,
    LP_ERR_SDP,
    LP_ERR_FINGERPRINT,
    LP_ERR_STUN,
    LP_ERR_RTP,
    LP_ERR_ENCODE,
} lp_status_t;

typedef struct {
    lp_media_codec_t audio_codec;
    lp_datachannel_type_t datachannel;
    uint32_t local_ssrc;
    const char *local_ice_ufrag;
    const char *local_ice_pwd;
    const char *local_fingerprint_sha256;
    void (*on_audio_packet)(const uint8_t *opus, size_t len, uint16_t seq, uint32_t ts, void *user_data);
    void (*on_state_change)(lp_state_t state, void *user_data);
    int (*on_send_udp)(const uint8_t *pkt, size_t len, void *user_data);
    int (*on_encode_opus)(const int16_t pcm[BUZZ_AUDIO_FRAME_SAMPLES],
                          uint8_t *out, size_t cap, void *user_data);
    void *user_data;
} lp_config_t;

typedef struct {
    uint64_t accepted_rtp;
    uint64_t rejected_rtp;
    uint64_t sent_rtp;
    uint64_t stun_sent;
    uint64_t stun_ok;
    uint64_t seq_gaps;
    uint64_t dtls_failures;
} lp_stats_t;

typedef struct {
    char ice_ufrag[LP_ICE_UFRAG_MAX];
    char ice_pwd[LP_ICE_PWD_MAX];
    char fingerprint_sha256[LP_FP_SHA256_BUF];
    uint8_t opus_pt;
    bool has_fingerprint;
    bool has_ice;
} lp_remote_desc_t;

typedef struct {
    lp_config_t cfg;
    lp_state_t state;
    lp_stats_t stats;
    lp_remote_desc_t remote;
    char local_ufrag[LP_ICE_UFRAG_MAX];
    char local_pwd[LP_ICE_PWD_MAX];
    char local_fp[LP_FP_SHA256_BUF];
    uint8_t local_opus_pt;
    bool has_local_offer;
    bool dtls_verified;
    uint8_t pending_txid[LP_STUN_TXID_BYTES];
    bool has_pending_txid;
    uint16_t tx_seq;
    uint32_t tx_ts;
    bool have_rx_seq;
    uint16_t last_rx_seq;
} lp_peer_t;

/* RFC 5389 STUN */
size_t lp_stun_build_binding_request(uint8_t *out, size_t cap,
                                     const uint8_t txid[LP_STUN_TXID_BYTES]);
bool lp_stun_parse_binding_response(const uint8_t *pkt, size_t len,
                                    const uint8_t expected_txid[LP_STUN_TXID_BYTES],
                                    uint32_t *out_ipv4_host, uint16_t *out_port);

/* SDP Offer / Answer */
lp_status_t lp_sdp_build_offer(const lp_peer_t *p, char *out, size_t cap);
lp_status_t lp_sdp_parse_remote_answer(const char *sdp, size_t len, lp_remote_desc_t *out);

/* RFC 7983 Demultiplexing */
lp_packet_kind_t lp_demux_packet(const uint8_t *pkt, size_t len);

/* RFC 3550 RTP/Opus */
lp_status_t lp_rtp_pack_opus(lp_peer_t *p, const uint8_t *opus, size_t opus_len,
                             uint8_t *out, size_t cap, size_t *out_len);
lp_status_t lp_rtp_unpack_opus(lp_peer_t *p, const uint8_t *pkt, size_t len,
                               uint8_t *out_opus, size_t cap, size_t *out_len,
                               uint16_t *out_seq, uint32_t *out_ts);

/* Peer Lifecycle & Waveshare 2.06 Audio Bridge */
lp_status_t lp_peer_init(lp_peer_t *p, const lp_config_t *cfg);
lp_status_t lp_peer_create_offer(lp_peer_t *p, char *out_sdp, size_t cap);
lp_status_t lp_peer_set_remote_answer(lp_peer_t *p, const char *sdp, size_t len);
lp_status_t lp_peer_send_stun_binding(lp_peer_t *p, const uint8_t txid[LP_STUN_TXID_BYTES]);
lp_status_t lp_peer_mark_dtls_verified(lp_peer_t *p, bool verified);
lp_status_t lp_peer_on_udp_packet(lp_peer_t *p, const uint8_t *pkt, size_t len);
lp_status_t lp_peer_send_opus_frame(lp_peer_t *p, const uint8_t *opus, size_t opus_len);
size_t lp_peer_feed_pcm_206(lp_peer_t *p, buzz_audio_fsm_t *audio,
                            const int16_t *pcm, size_t count);
void lp_peer_close(lp_peer_t *p);

/* Returns true iff CONFIG_COMPANION_WEBRTC_LIVE_PEER is enabled in ESP-IDF. */
bool lp_esp_is_enabled(void);

#ifdef __cplusplus
}
#endif

#endif /* LIVE_PEER_H */
