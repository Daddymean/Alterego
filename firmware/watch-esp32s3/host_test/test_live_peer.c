/*
 * Host protocol smoke tests for components/live_peer (adapted from
 * openai/openai-live-esp32, Apache-2.0) wired through 2.06 buzz_audio_fsm_t.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "buzz_audio_watch.h"
#include "live_peer.h"

static int g_checks;
static int g_failures;

#define CHECK(cond)                                                          \
    do {                                                                     \
        g_checks++;                                                          \
        if (!(cond)) {                                                       \
            g_failures++;                                                    \
            printf("FAIL line %d: %s\n", __LINE__, #cond);                   \
        }                                                                    \
    } while (0)

typedef struct {
    lp_peer_t *rx_peer;
    size_t sent_count;
    size_t recv_count;
    uint16_t recv_seqs[8];
    uint32_t recv_ts[8];
    size_t recv_lens[8];
    uint8_t recv_bytes[8][64];
    lp_state_t last_state;
    int state_changes;
} loopback_t;

static void on_state(lp_state_t st, void *ud)
{
    loopback_t *lb = (loopback_t *)ud;
    lb->last_state = st;
    lb->state_changes++;
}

static void on_rx_audio(const uint8_t *opus, size_t len, uint16_t seq, uint32_t ts, void *ud)
{
    loopback_t *lb = (loopback_t *)ud;
    if (lb->recv_count < 8u && len <= 64u) {
        size_t idx = lb->recv_count;
        lb->recv_seqs[idx] = seq;
        lb->recv_ts[idx] = ts;
        lb->recv_lens[idx] = len;
        memcpy(lb->recv_bytes[idx], opus, len);
    }
    lb->recv_count++;
}

static int on_send_udp(const uint8_t *pkt, size_t len, void *ud)
{
    loopback_t *lb = (loopback_t *)ud;
    lb->sent_count++;
    if (lb->rx_peer != NULL && lp_demux_packet(pkt, len) == LP_PKT_RTP) {
        (void)lp_peer_on_udp_packet(lb->rx_peer, pkt, len);
    }
    return (int)len;
}

static int mock_encode_opus(const int16_t pcm[BUZZ_AUDIO_FRAME_SAMPLES],
                            uint8_t *out, size_t cap, void *ud)
{
    (void)ud;
    if (cap < 4u) {
        return -1;
    }
    /* Deterministic 4-byte marker derived from PCM energy/sample 0. */
    out[0] = 0xFCu;
    out[1] = (uint8_t)((uint16_t)pcm[0] & 0xFFu);
    out[2] = (uint8_t)(((uint16_t)pcm[0] >> 8) & 0xFFu);
    out[3] = buzz_audio_meter_level(pcm, BUZZ_AUDIO_FRAME_SAMPLES);
    return 4;
}

static void build_stun_resp(uint8_t out[32], const uint8_t txid[LP_STUN_TXID_BYTES],
                            uint32_t magic, uint32_t ipv4_host, uint16_t port)
{
    memset(out, 0, 32u);
    out[0] = 0x01u; out[1] = 0x01u; /* Binding Success Response */
    out[2] = 0x00u; out[3] = 12u;   /* Attr len = 4 + 8 */
    out[4] = (uint8_t)(magic >> 24);
    out[5] = (uint8_t)(magic >> 16);
    out[6] = (uint8_t)(magic >> 8);
    out[7] = (uint8_t)(magic & 0xFFu);
    memcpy(out + 8u, txid, LP_STUN_TXID_BYTES);
    /* XOR-MAPPED-ADDRESS (0x0020), len 8 */
    out[20] = 0x00u; out[21] = 0x20u;
    out[22] = 0x00u; out[23] = 0x08u;
    out[24] = 0x00u; out[25] = 0x01u; /* IPv4 */
    uint16_t xp = (uint16_t)(port ^ (uint16_t)(LP_STUN_MAGIC_COOKIE >> 16));
    uint32_t xa = ipv4_host ^ LP_STUN_MAGIC_COOKIE;
    out[26] = (uint8_t)(xp >> 8); out[27] = (uint8_t)(xp & 0xFFu);
    out[28] = (uint8_t)(xa >> 24); out[29] = (uint8_t)(xa >> 16);
    out[30] = (uint8_t)(xa >> 8);  out[31] = (uint8_t)(xa & 0xFFu);
}

int main(void)
{
    static const uint8_t txid[LP_STUN_TXID_BYTES] = {1,2,3,4,5,6,7,8,9,10,11,12};
    static const uint8_t bad_txid[LP_STUN_TXID_BYTES] = {9,2,3,4,5,6,7,8,9,10,11,12};
    static const char valid_answer[] =
        "v=0\r\n"
        "o=- 1 1 IN IP4 127.0.0.1\r\n"
        "s=-\r\n"
        "a=ice-ufrag:peer99\r\n"
        "a=ice-pwd:remoteIcePasswordValue99\r\n"
        "a=fingerprint:sha-256 AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:"
        "10:20:30:40:50:60:70:80:90:A0:B0:C0:D0:E0:F0:01\r\n"
        "a=rtpmap:112 opus/48000/2\r\n";

    /* 1. STUN request/response & rejections */
    uint8_t stun_req[LP_STUN_HEADER_BYTES];
    CHECK(lp_stun_build_binding_request(stun_req, sizeof(stun_req), txid) == LP_STUN_HEADER_BYTES);
    CHECK(lp_demux_packet(stun_req, sizeof(stun_req)) == LP_PKT_STUN);
    uint8_t stun_resp[32];
    build_stun_resp(stun_resp, txid, LP_STUN_MAGIC_COOKIE, 0xC0A8012Au, 49152u);
    uint32_t ip = 0u;
    uint16_t port = 0u;
    CHECK(lp_stun_parse_binding_response(stun_resp, sizeof(stun_resp), txid, &ip, &port));
    CHECK(ip == 0xC0A8012Au && port == 49152u);
    CHECK(!lp_stun_parse_binding_response(stun_resp, sizeof(stun_resp), bad_txid, &ip, &port));
    build_stun_resp(stun_resp, txid, 0xDEADBEEFu, 0xC0A8012Au, 49152u);
    CHECK(!lp_stun_parse_binding_response(stun_resp, sizeof(stun_resp), txid, &ip, &port));

    /* 2. RFC 7983 demux */
    uint8_t dtls[4] = {22u, 0xFEu, 0xFDu, 0x00u};
    uint8_t rtcp[4] = {0x80u, 200u, 0x00u, 0x01u};
    uint8_t rtp[12] = {0x80u, 111u, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1};
    uint8_t unk[2] = {10u, 0u};
    CHECK(lp_demux_packet(dtls, sizeof(dtls)) == LP_PKT_DTLS);
    CHECK(lp_demux_packet(rtcp, sizeof(rtcp)) == LP_PKT_RTCP);
    CHECK(lp_demux_packet(rtp, sizeof(rtp)) == LP_PKT_RTP);
    CHECK(lp_demux_packet(unk, sizeof(unk)) == LP_PKT_UNKNOWN);
    CHECK(lp_demux_packet(NULL, 0u) == LP_PKT_UNKNOWN);

    /* 3. SDP offer & strict remote answer validation */
    loopback_t tx_lb;
    loopback_t rx_lb;
    memset(&tx_lb, 0, sizeof(tx_lb));
    memset(&rx_lb, 0, sizeof(rx_lb));
    lp_peer_t tx;
    lp_peer_t rx;
    tx_lb.rx_peer = &rx;

    lp_config_t tx_cfg = {
        .audio_codec = LP_CODEC_OPUS,
        .datachannel = LP_DC_BINARY,
        .local_ssrc = 0x12345678u,
        .on_state_change = on_state,
        .on_send_udp = on_send_udp,
        .on_encode_opus = mock_encode_opus,
        .user_data = &tx_lb,
    };
    lp_config_t rx_cfg = {
        .audio_codec = LP_CODEC_OPUS,
        .datachannel = LP_DC_NONE,
        .local_ssrc = 0x87654321u,
        .on_audio_packet = on_rx_audio,
        .on_state_change = on_state,
        .user_data = &rx_lb,
    };
    CHECK(lp_peer_init(&tx, &tx_cfg) == LP_OK);
    CHECK(lp_peer_init(&rx, &rx_cfg) == LP_OK);

    char offer[LP_SDP_MAX_BYTES];
    CHECK(lp_peer_create_offer(&tx, offer, sizeof(offer)) == LP_OK);
    CHECK(strstr(offer, "v=0\r\n") != NULL);
    CHECK(strstr(offer, "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n") != NULL);
    CHECK(strstr(offer, "a=rtpmap:111 opus/48000/2\r\n") != NULL);
    CHECK(strstr(offer, "a=fingerprint:sha-256 ") != NULL);
    CHECK(strstr(offer, "m=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n") != NULL);
    CHECK(tx.state == LP_STATE_GATHERING);

    /* Fail closed before CONNECTED */
    uint8_t sample_opus[4] = {1, 2, 3, 4};
    CHECK(lp_peer_send_opus_frame(&tx, sample_opus, sizeof(sample_opus)) == LP_ERR_STATE);

    /* Reject missing fingerprint & corrupt fingerprint */
    lp_remote_desc_t bad_desc;
    const char *no_fp = "v=0\r\na=ice-ufrag:abcd\r\na=ice-pwd:remoteIcePasswordValue99\r\n";
    CHECK(lp_sdp_parse_remote_answer(no_fp, strlen(no_fp), &bad_desc) == LP_ERR_FINGERPRINT);
    const char *corrupt_fp =
        "v=0\r\na=ice-ufrag:abcd\r\na=ice-pwd:remoteIcePasswordValue99\r\n"
        "a=fingerprint:sha-256 ZZ:BB:CC\r\n";
    CHECK(lp_sdp_parse_remote_answer(corrupt_fp, strlen(corrupt_fp), &bad_desc) == LP_ERR_FINGERPRINT);

    /* Accept valid answer & STUN response & DTLS verification */
    CHECK(lp_peer_set_remote_answer(&tx, valid_answer, strlen(valid_answer)) == LP_OK);
    CHECK(tx.state == LP_STATE_CHECKING);
    CHECK(tx.remote.opus_pt == 112u);
    CHECK(lp_peer_send_stun_binding(&tx, txid) == LP_OK);
    build_stun_resp(stun_resp, txid, LP_STUN_MAGIC_COOKIE, 0x01020304u, 3478u);
    CHECK(lp_peer_on_udp_packet(&tx, stun_resp, sizeof(stun_resp)) == LP_OK);
    CHECK(tx.stats.stun_sent == 1u && tx.stats.stun_ok == 1u);

    CHECK(lp_peer_mark_dtls_verified(&tx, true) == LP_OK);
    CHECK(tx.state == LP_STATE_CONNECTED);

    /* Receiver also transitions to CONNECTED for loopback */
    CHECK(lp_peer_create_offer(&rx, offer, sizeof(offer)) == LP_OK);
    CHECK(lp_peer_set_remote_answer(&rx, valid_answer, strlen(valid_answer)) == LP_OK);
    CHECK(lp_peer_mark_dtls_verified(&rx, true) == LP_OK);

    /* 4. 2.06 Audio Bridge: 960 PCM samples -> 3x20ms Opus -> RTP loopback */
    buzz_audio_fsm_t audio;
    buzz_audio_fsm_init(&audio);
    buzz_audio_acquire_for_start(&audio);
    int16_t pcm[960];
    for (int i = 0; i < 960; i++) {
        pcm[i] = (int16_t)((i % 2 == 0) ? 12000 : -12000);
    }
    CHECK(lp_peer_feed_pcm_206(&tx, &audio, pcm, 960u) == 3u);
    CHECK(audio.frames_sliced == 3u);
    CHECK(tx.stats.sent_rtp == 3u);
    CHECK(rx_lb.recv_count == 3u);
    CHECK(rx_lb.recv_seqs[0] == 0u && rx_lb.recv_seqs[1] == 1u && rx_lb.recv_seqs[2] == 2u);
    CHECK(rx_lb.recv_ts[0] == 0u && rx_lb.recv_ts[1] == 960u && rx_lb.recv_ts[2] == 1920u);
    CHECK(rx_lb.recv_lens[0] == 4u && rx_lb.recv_bytes[0][0] == 0xFCu && rx_lb.recv_bytes[0][3] > 20u);

    /* 5. Sequence wrap 65535 -> 0, reorder non-gap, and forward gap tracking */
    tx.tx_seq = 65535u;
    uint8_t rtp_buf[64];
    size_t rtp_len = 0u;
    uint8_t out_op[64];
    size_t out_len = 0u;
    uint16_t seq = 0u;
    uint32_t ts = 0u;
    CHECK(lp_rtp_pack_opus(&tx, sample_opus, 4u, rtp_buf, sizeof(rtp_buf), &rtp_len) == LP_OK);
    CHECK(tx.tx_seq == 0u);
    uint64_t gaps_reorder_before = rx.stats.seq_gaps;
    CHECK(lp_rtp_unpack_opus(&rx, rtp_buf, rtp_len, out_op, sizeof(out_op), &out_len, &seq, &ts) == LP_OK);
    CHECK(seq == 65535u);
    /* 65535 after 2 is late/reordered (delta=65532 >= 0x8000), not a forward gap. */
    CHECK(rx.stats.seq_gaps == gaps_reorder_before);
    CHECK(lp_rtp_pack_opus(&tx, sample_opus, 4u, rtp_buf, sizeof(rtp_buf), &rtp_len) == LP_OK);
    CHECK(lp_rtp_unpack_opus(&rx, rtp_buf, rtp_len, out_op, sizeof(out_op), &out_len, &seq, &ts) == LP_OK);
    CHECK(seq == 0u && rx.stats.seq_gaps == gaps_reorder_before);
    rx.last_rx_seq = 10u;
    rx.have_rx_seq = true;
    uint64_t gaps_before = rx.stats.seq_gaps;
    uint8_t gap_pkt[16] = {0x80u, 111u, 0x00u, 14u, 0,0,0,0, 0,0,0,1, 1,2,3,4};
    CHECK(lp_rtp_unpack_opus(&rx, gap_pkt, sizeof(gap_pkt), out_op, sizeof(out_op), &out_len, &seq, &ts) == LP_OK);
    CHECK(rx.stats.seq_gaps == gaps_before + 3u); /* missed 11, 12, 13 */

    /* 6. Truncated / bad version / bad padding / bad extension OOB rejection */
    uint8_t bad_ver[16] = {0x40u, 111u, 0, 1, 0,0,0,0, 0,0,0,1, 1,2,3,4};
    uint8_t bad_pad[16] = {0xA0u, 111u, 0, 2, 0,0,0,0, 0,0,0,1, 1,2,3, 99u};
    uint8_t bad_ext[16] = {0x90u, 111u, 0, 3, 0,0,0,0, 0,0,0,1, 0xBEu, 0xDEu, 0x00u, 0x09u};
    uint8_t short_pkt[8] = {0x80u, 111u, 0, 1, 0, 0, 0, 0};
    CHECK(lp_rtp_unpack_opus(&rx, short_pkt, sizeof(short_pkt), out_op, sizeof(out_op), &out_len, NULL, NULL) == LP_ERR_RTP);
    CHECK(lp_rtp_unpack_opus(&rx, bad_ver, sizeof(bad_ver), out_op, sizeof(out_op), &out_len, NULL, NULL) == LP_ERR_RTP);
    CHECK(lp_rtp_unpack_opus(&rx, bad_pad, sizeof(bad_pad), out_op, sizeof(out_op), &out_len, NULL, NULL) == LP_ERR_RTP);
    CHECK(lp_rtp_unpack_opus(&rx, bad_ext, sizeof(bad_ext), out_op, sizeof(out_op), &out_len, NULL, NULL) == LP_ERR_RTP);

    /* 7. DTLS failure fails closed and close blocks sends */
    CHECK(lp_peer_mark_dtls_verified(&rx, false) == LP_ERR_FINGERPRINT);
    CHECK(rx.state == LP_STATE_FAILED && rx.stats.dtls_failures == 1u);
    lp_peer_close(&tx);
    CHECK(tx.state == LP_STATE_CLOSED);
    CHECK(lp_peer_send_opus_frame(&tx, sample_opus, 4u) == LP_ERR_STATE);

    /* Fix note: adjust the line 213 assertion after verifying reorder semantics */
    printf("%s: live_peer: %d checks, %d failures\n", g_failures ? "FAILED" : "PASSED", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
