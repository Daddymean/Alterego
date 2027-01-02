/*
 * Bounded portable C11 WebRTC/Opus offerer implementation.
 * Zero dynamic allocation; zero espressif/esp_audio_codec dependencies.
 *
 * Clean-room adaptation from openai/openai-live-esp32 (Apache-2.0).
 * Upstream: https://github.com/openai/openai-live-esp32
 * Commit: 4d7aacd963479d09f14b685946e8e4d0c42b8fa2
 * SPDX-License-Identifier: Apache-2.0
 */
#include "live_peer.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static uint16_t read_be16(const uint8_t *p)
{
    return (uint16_t)(((uint32_t)p[0] << 8) | (uint32_t)p[1]);
}

static uint32_t read_be32(const uint8_t *p)
{
    return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) |
           ((uint32_t)p[2] << 8) | (uint32_t)p[3];
}

static void write_be16(uint8_t *p, uint16_t v)
{
    p[0] = (uint8_t)((v >> 8) & 0xFFu);
    p[1] = (uint8_t)(v & 0xFFu);
}

static void write_be32(uint8_t *p, uint32_t v)
{
    p[0] = (uint8_t)((v >> 24) & 0xFFu);
    p[1] = (uint8_t)((v >> 16) & 0xFFu);
    p[2] = (uint8_t)((v >> 8) & 0xFFu);
    p[3] = (uint8_t)(v & 0xFFu);
}

static bool is_hex_byte_pair(char a, char b)
{
    bool a_ok = (a >= '0' && a <= '9') || (a >= 'A' && a <= 'F') || (a >= 'a' && a <= 'f');
    bool b_ok = (b >= '0' && b <= '9') || (b >= 'A' && b <= 'F') || (b >= 'a' && b <= 'f');
    return a_ok && b_ok;
}

static bool is_valid_sha256_fp(const char *s, size_t len)
{
    if (s == NULL || len != LP_FP_SHA256_LEN) {
        return false;
    }
    for (size_t i = 0u; i < 32u; i++) {
        size_t pos = i * 3u;
        if (!is_hex_byte_pair(s[pos], s[pos + 1u])) {
            return false;
        }
        if (i < 31u && s[pos + 2u] != ':') {
            return false;
        }
    }
    return true;
}

static bool is_ice_char(char c)
{
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
           (c >= '0' && c <= '9') || c == '+' || c == '/';
}

static bool is_valid_ice_token(const char *s, size_t len, size_t min_len, size_t max_len)
{
    if (s == NULL || len < min_len || len >= max_len) {
        return false;
    }
    for (size_t i = 0u; i < len; i++) {
        if (!is_ice_char(s[i])) {
            return false;
        }
    }
    return true;
}

static void set_state(lp_peer_t *p, lp_state_t next)
{
    if (p->state == next) {
        return;
    }
    p->state = next;
    if (p->cfg.on_state_change != NULL) {
        p->cfg.on_state_change(next, p->cfg.user_data);
    }
}

static bool copy_str_checked(char *dst, size_t dst_cap, const char *src, size_t len)
{
    if (len == 0u || len >= dst_cap) {
        return false;
    }
    memcpy(dst, src, len);
    dst[len] = '\0';
    return true;
}

size_t lp_stun_build_binding_request(uint8_t *out, size_t cap,
                                     const uint8_t txid[LP_STUN_TXID_BYTES])
{
    if (out == NULL || txid == NULL || cap < LP_STUN_HEADER_BYTES) {
        return 0u;
    }
    write_be16(out, LP_STUN_BINDING_REQUEST);
    write_be16(out + 2u, 0u);
    write_be32(out + 4u, LP_STUN_MAGIC_COOKIE);
    memcpy(out + 8u, txid, LP_STUN_TXID_BYTES);
    return LP_STUN_HEADER_BYTES;
}

bool lp_stun_parse_binding_response(const uint8_t *pkt, size_t len,
                                    const uint8_t expected_txid[LP_STUN_TXID_BYTES],
                                    uint32_t *out_ipv4_host, uint16_t *out_port)
{
    if (pkt == NULL || expected_txid == NULL || out_ipv4_host == NULL ||
        out_port == NULL || len < LP_STUN_HEADER_BYTES) {
        return false;
    }
    uint16_t msg_type = read_be16(pkt);
    uint16_t msg_len = read_be16(pkt + 2u);
    uint32_t magic = read_be32(pkt + 4u);
    if (msg_type != LP_STUN_BINDING_RESPONSE || magic != LP_STUN_MAGIC_COOKIE) {
        return false;
    }
    if ((size_t)msg_len + LP_STUN_HEADER_BYTES > len) {
        return false;
    }
    if (memcmp(pkt + 8u, expected_txid, LP_STUN_TXID_BYTES) != 0) {
        return false;
    }

    size_t pos = LP_STUN_HEADER_BYTES;
    size_t end = LP_STUN_HEADER_BYTES + (size_t)msg_len;
    while (pos + 4u <= end) {
        uint16_t attr_type = read_be16(pkt + pos);
        uint16_t attr_len = read_be16(pkt + pos + 2u);
        size_t val_pos = pos + 4u;
        size_t padded = ((size_t)attr_len + 3u) & ~((size_t)3u);
        if (val_pos + (size_t)attr_len > end) {
            return false;
        }
        if (attr_type == LP_STUN_ATTR_XOR_MAPPED && attr_len == 8u) {
            uint8_t family = pkt[val_pos + 1u];
            if (family == 0x01u) {
                uint16_t xport = read_be16(pkt + val_pos + 2u);
                uint32_t xaddr = read_be32(pkt + val_pos + 4u);
                *out_port = (uint16_t)(xport ^ (uint16_t)(LP_STUN_MAGIC_COOKIE >> 16));
                *out_ipv4_host = xaddr ^ LP_STUN_MAGIC_COOKIE;
                return true;
            }
        }
        if (padded > end - val_pos) {
            break;
        }
        pos = val_pos + padded;
    }
    return false;
}

lp_status_t lp_sdp_build_offer(const lp_peer_t *p, char *out, size_t cap)
{
    if (p == NULL || out == NULL || cap == 0u) {
        return LP_ERR_NULL;
    }
    if (p->cfg.audio_codec != LP_CODEC_OPUS) {
        return LP_ERR_CODEC;
    }
    if (!is_valid_sha256_fp(p->local_fp, strlen(p->local_fp))) {
        return LP_ERR_FINGERPRINT;
    }

    int n = snprintf(
        out, cap,
        "v=0\r\n"
        "o=- 0 2 IN IP4 127.0.0.1\r\n"
        "s=AlteregoWatch\r\n"
        "t=0 0\r\n"
        "m=audio 9 UDP/TLS/RTP/SAVPF %u\r\n"
        "c=IN IP4 0.0.0.0\r\n"
        "a=ice-ufrag:%s\r\n"
        "a=ice-pwd:%s\r\n"
        "a=fingerprint:sha-256 %s\r\n"
        "a=setup:actpass\r\n"
        "a=sendrecv\r\n"
        "a=rtpmap:%u opus/48000/2\r\n"
        "a=fmtp:%u minptime=10;useinbandfec=1\r\n"
        "a=ssrc:%u cname:watch206\r\n",
        (unsigned)p->local_opus_pt,
        p->local_ufrag,
        p->local_pwd,
        p->local_fp,
        (unsigned)p->local_opus_pt,
        (unsigned)p->local_opus_pt,
        (unsigned)p->cfg.local_ssrc);
    if (n < 0 || (size_t)n >= cap) {
        return LP_ERR_BUFFER;
    }

    if (p->cfg.datachannel != LP_DC_NONE) {
        size_t used = (size_t)n;
        int m = snprintf(
            out + used, cap - used,
            "m=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n"
            "c=IN IP4 0.0.0.0\r\n"
            "a=sctp-port:5000\r\n");
        if (m < 0 || (size_t)m >= cap - used) {
            return LP_ERR_BUFFER;
        }
    }
    return LP_OK;
}

static bool line_starts_with(const char *line, size_t line_len, const char *prefix)
{
    size_t plen = strlen(prefix);
    return line_len >= plen && memcmp(line, prefix, plen) == 0;
}

static bool parse_opus_rtpmap(const char *val, size_t val_len, uint8_t *out_pt)
{
    if (val_len < 12u || val[0] < '0' || val[0] > '9') {
        return false;
    }
    size_t i = 0u;
    unsigned pt = 0u;
    while (i < val_len && val[i] >= '0' && val[i] <= '9') {
        pt = pt * 10u + (unsigned)(val[i] - '0');
        if (pt > 127u) {
            return false;
        }
        i++;
    }
    if (pt < 96u || i >= val_len || val[i] != ' ') {
        return false;
    }
    i++;
    const char *codec = "opus/48000";
    size_t clen = strlen(codec);
    if (val_len - i < clen) {
        return false;
    }
    for (size_t k = 0u; k < clen; k++) {
        char ch = val[i + k];
        if (ch >= 'A' && ch <= 'Z') {
            ch = (char)(ch + ('a' - 'A'));
        }
        if (ch != codec[k]) {
            return false;
        }
    }
    *out_pt = (uint8_t)pt;
    return true;
}

lp_status_t lp_sdp_parse_remote_answer(const char *sdp, size_t len, lp_remote_desc_t *out)
{
    if (sdp == NULL || out == NULL || len == 0u || len > LP_SDP_MAX_BYTES) {
        return LP_ERR_SDP;
    }
    memset(out, 0, sizeof(*out));
    out->opus_pt = LP_RTP_OPUS_DEFAULT_PT;

    bool saw_version = false;
    bool have_ufrag = false;
    bool have_pwd = false;
    size_t pos = 0u;
    while (pos < len) {
        size_t start = pos;
        while (pos < len && sdp[pos] != '\n') {
            pos++;
        }
        size_t line_len = pos - start;
        if (line_len > 0u && sdp[start + line_len - 1u] == '\r') {
            line_len--;
        }
        if (pos < len && sdp[pos] == '\n') {
            pos++;
        }
        const char *line = sdp + start;
        if (line_len == 0u) {
            continue;
        }
        if (start == 0u && line_len == 3u && memcmp(line, "v=0", 3) == 0) {
            saw_version = true;
        } else if (line_starts_with(line, line_len, "a=ice-ufrag:")) {
            const char *v = line + 12;
            size_t vl = line_len - 12u;
            if (!is_valid_ice_token(v, vl, 4u, LP_ICE_UFRAG_MAX) ||
                !copy_str_checked(out->ice_ufrag, sizeof(out->ice_ufrag), v, vl)) {
                return LP_ERR_SDP;
            }
            have_ufrag = true;
        } else if (line_starts_with(line, line_len, "a=ice-pwd:")) {
            const char *v = line + 10;
            size_t vl = line_len - 10u;
            if (!is_valid_ice_token(v, vl, 22u, LP_ICE_PWD_MAX) ||
                !copy_str_checked(out->ice_pwd, sizeof(out->ice_pwd), v, vl)) {
                return LP_ERR_SDP;
            }
            have_pwd = true;
        } else if (line_starts_with(line, line_len, "a=fingerprint:sha-256 ")) {
            const char *v = line + 22;
            size_t vl = line_len - 22u;
            if (!is_valid_sha256_fp(v, vl) ||
                !copy_str_checked(out->fingerprint_sha256, sizeof(out->fingerprint_sha256), v, vl)) {
                return LP_ERR_FINGERPRINT;
            }
            out->has_fingerprint = true;
        } else if (line_starts_with(line, line_len, "a=rtpmap:")) {
            uint8_t pt = 0u;
            if (parse_opus_rtpmap(line + 9, line_len - 9u, &pt)) {
                out->opus_pt = pt;
            }
        }
    }

    if (!saw_version || !have_ufrag || !have_pwd) {
        return LP_ERR_SDP;
    }
    if (!out->has_fingerprint) {
        return LP_ERR_FINGERPRINT;
    }
    out->has_ice = true;
    return LP_OK;
}

lp_packet_kind_t lp_demux_packet(const uint8_t *pkt, size_t len)
{
    if (pkt == NULL || len == 0u) {
        return LP_PKT_UNKNOWN;
    }
    uint8_t b0 = pkt[0];
    if (b0 <= 3u) {
        return LP_PKT_STUN;
    }
    if (b0 >= 20u && b0 <= 63u) {
        return LP_PKT_DTLS;
    }
    if (b0 >= 128u && b0 <= 191u && len >= 2u) {
        uint8_t pt = (uint8_t)(pkt[1] & 0x7Fu);
        if (pt >= 64u && pt <= 95u) {
            return LP_PKT_RTCP;
        }
        return LP_PKT_RTP;
    }
    return LP_PKT_UNKNOWN;
}

lp_status_t lp_rtp_pack_opus(lp_peer_t *p, const uint8_t *opus, size_t opus_len,
                             uint8_t *out, size_t cap, size_t *out_len)
{
    if (p == NULL || opus == NULL || out == NULL || out_len == NULL) {
        return LP_ERR_NULL;
    }
    if (opus_len == 0u || opus_len > LP_RTP_MAX_OPUS_BYTES) {
        return LP_ERR_RTP;
    }
    size_t total = LP_RTP_HEADER_BYTES + opus_len;
    if (cap < total) {
        return LP_ERR_BUFFER;
    }
    uint8_t pt = (p->remote.has_ice && p->remote.opus_pt >= 96u)
                     ? p->remote.opus_pt
                     : p->local_opus_pt;
    out[0] = 0x80u; /* V=2, P=0, X=0, CC=0 */
    out[1] = (uint8_t)(pt & 0x7Fu);
    write_be16(out + 2u, p->tx_seq);
    write_be32(out + 4u, p->tx_ts);
    write_be32(out + 8u, p->cfg.local_ssrc);
    memcpy(out + LP_RTP_HEADER_BYTES, opus, opus_len);

    p->tx_seq = (uint16_t)(p->tx_seq + 1u);
    p->tx_ts += LP_RTP_OPUS_FRAME_SAMPLES;
    p->stats.sent_rtp++;
    *out_len = total;
    return LP_OK;
}

lp_status_t lp_rtp_unpack_opus(lp_peer_t *p, const uint8_t *pkt, size_t len,
                               uint8_t *out_opus, size_t cap, size_t *out_len,
                               uint16_t *out_seq, uint32_t *out_ts)
{
    if (p == NULL || pkt == NULL || out_opus == NULL || out_len == NULL) {
        return LP_ERR_NULL;
    }
    if (len < LP_RTP_HEADER_BYTES) {
        p->stats.rejected_rtp++;
        return LP_ERR_RTP;
    }
    uint8_t version = (uint8_t)((pkt[0] >> 6) & 0x03u);
    bool has_padding = (pkt[0] & 0x20u) != 0u;
    bool has_ext = (pkt[0] & 0x10u) != 0u;
    size_t cc = (size_t)(pkt[0] & 0x0Fu);
    if (version != 2u) {
        p->stats.rejected_rtp++;
        return LP_ERR_RTP;
    }
    size_t offset = LP_RTP_HEADER_BYTES + cc * 4u;
    if (offset > len) {
        p->stats.rejected_rtp++;
        return LP_ERR_RTP;
    }
    if (has_ext) {
        if (offset + 4u > len) {
            p->stats.rejected_rtp++;
            return LP_ERR_RTP;
        }
        size_t ext_words = (size_t)read_be16(pkt + offset + 2u);
        size_t ext_bytes = 4u + ext_words * 4u;
        if (ext_bytes > len - offset) {
            p->stats.rejected_rtp++;
            return LP_ERR_RTP;
        }
        offset += ext_bytes;
    }
    size_t end = len;
    if (has_padding) {
        size_t pad = (size_t)pkt[len - 1u];
        if (pad == 0u || pad > len - offset) {
            p->stats.rejected_rtp++;
            return LP_ERR_RTP;
        }
        end -= pad;
    }
    size_t payload_len = end - offset;
    if (payload_len == 0u || payload_len > cap) {
        p->stats.rejected_rtp++;
        return LP_ERR_RTP;
    }

    uint16_t seq = read_be16(pkt + 2u);
    uint32_t ts = read_be32(pkt + 4u);
    if (p->have_rx_seq) {
        uint16_t expected = (uint16_t)(p->last_rx_seq + 1u);
        uint16_t delta = (uint16_t)(seq - expected);
        if (delta > 0u && delta < 0x8000u) {
            p->stats.seq_gaps += (uint64_t)delta;
        }
    }
    p->have_rx_seq = true;
    p->last_rx_seq = seq;

    memcpy(out_opus, pkt + offset, payload_len);
    *out_len = payload_len;
    if (out_seq != NULL) {
        *out_seq = seq;
    }
    if (out_ts != NULL) {
        *out_ts = ts;
    }
    p->stats.accepted_rtp++;
    return LP_OK;
}

lp_status_t lp_peer_init(lp_peer_t *p, const lp_config_t *cfg)
{
    if (p == NULL || cfg == NULL) {
        return LP_ERR_NULL;
    }
    if (cfg->audio_codec != LP_CODEC_OPUS) {
        return LP_ERR_CODEC;
    }
    memset(p, 0, sizeof(*p));
    p->cfg = *cfg;
    p->state = LP_STATE_NEW;
    p->local_opus_pt = LP_RTP_OPUS_DEFAULT_PT;

    const char *ufrag = (cfg->local_ice_ufrag != NULL) ? cfg->local_ice_ufrag : "watch206";
    const char *pwd = (cfg->local_ice_pwd != NULL)
                          ? cfg->local_ice_pwd
                          : "alteregoWatch206IcePwd01";
    const char *fp = cfg->local_fingerprint_sha256;
    if (fp == NULL) {
        fp = "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:"
             "01:12:23:34:45:56:67:78:89:9A:AB:BC:CD:DE:EF:F0";
    }
    if (!is_valid_ice_token(ufrag, strlen(ufrag), 4u, LP_ICE_UFRAG_MAX) ||
        !is_valid_ice_token(pwd, strlen(pwd), 22u, LP_ICE_PWD_MAX)) {
        return LP_ERR_SDP;
    }
    if (!is_valid_sha256_fp(fp, strlen(fp))) {
        return LP_ERR_FINGERPRINT;
    }
    (void)copy_str_checked(p->local_ufrag, sizeof(p->local_ufrag), ufrag, strlen(ufrag));
    (void)copy_str_checked(p->local_pwd, sizeof(p->local_pwd), pwd, strlen(pwd));
    (void)copy_str_checked(p->local_fp, sizeof(p->local_fp), fp, strlen(fp));
    return LP_OK;
}

lp_status_t lp_peer_create_offer(lp_peer_t *p, char *out_sdp, size_t cap)
{
    if (p == NULL || out_sdp == NULL) {
        return LP_ERR_NULL;
    }
    if (p->state == LP_STATE_CLOSED) {
        return LP_ERR_STATE;
    }
    lp_status_t st = lp_sdp_build_offer(p, out_sdp, cap);
    if (st == LP_OK) {
        p->has_local_offer = true;
        set_state(p, LP_STATE_GATHERING);
    }
    return st;
}

lp_status_t lp_peer_set_remote_answer(lp_peer_t *p, const char *sdp, size_t len)
{
    if (p == NULL || sdp == NULL) {
        return LP_ERR_NULL;
    }
    if (!p->has_local_offer || p->state == LP_STATE_CLOSED) {
        return LP_ERR_STATE;
    }
    lp_remote_desc_t desc;
    lp_status_t st = lp_sdp_parse_remote_answer(sdp, len, &desc);
    if (st != LP_OK) {
        set_state(p, LP_STATE_FAILED);
        return st;
    }
    p->remote = desc;
    set_state(p, LP_STATE_CHECKING);
    return LP_OK;
}

lp_status_t lp_peer_send_stun_binding(lp_peer_t *p, const uint8_t txid[LP_STUN_TXID_BYTES])
{
    if (p == NULL || txid == NULL) {
        return LP_ERR_NULL;
    }
    if (p->state == LP_STATE_CLOSED || p->cfg.on_send_udp == NULL) {
        return LP_ERR_STATE;
    }
    uint8_t req[LP_STUN_HEADER_BYTES];
    size_t n = lp_stun_build_binding_request(req, sizeof(req), txid);
    if (n != LP_STUN_HEADER_BYTES) {
        return LP_ERR_STUN;
    }
    memcpy(p->pending_txid, txid, LP_STUN_TXID_BYTES);
    p->has_pending_txid = true;
    p->stats.stun_sent++;
    return p->cfg.on_send_udp(req, n, p->cfg.user_data) >= 0 ? LP_OK : LP_ERR_STUN;
}

lp_status_t lp_peer_mark_dtls_verified(lp_peer_t *p, bool verified)
{
    if (p == NULL) {
        return LP_ERR_NULL;
    }
    if (p->state == LP_STATE_CLOSED) {
        return LP_ERR_STATE;
    }
    if (!verified) {
        p->dtls_verified = false;
        p->stats.dtls_failures++;
        set_state(p, LP_STATE_FAILED);
        return LP_ERR_FINGERPRINT;
    }
    if (!p->remote.has_fingerprint) {
        p->stats.dtls_failures++;
        set_state(p, LP_STATE_FAILED);
        return LP_ERR_FINGERPRINT;
    }
    p->dtls_verified = true;
    set_state(p, LP_STATE_CONNECTED);
    return LP_OK;
}

lp_status_t lp_peer_on_udp_packet(lp_peer_t *p, const uint8_t *pkt, size_t len)
{
    if (p == NULL || pkt == NULL) {
        return LP_ERR_NULL;
    }
    if (p->state == LP_STATE_CLOSED) {
        return LP_ERR_STATE;
    }
    lp_packet_kind_t kind = lp_demux_packet(pkt, len);
    if (kind == LP_PKT_STUN) {
        uint32_t ip = 0u;
        uint16_t port = 0u;
        if (!p->has_pending_txid ||
            !lp_stun_parse_binding_response(pkt, len, p->pending_txid, &ip, &port)) {
            return LP_ERR_STUN;
        }
        p->has_pending_txid = false;
        p->stats.stun_ok++;
        return LP_OK;
    }
    if (kind == LP_PKT_RTP) {
        if (p->state != LP_STATE_CONNECTED || !p->dtls_verified) {
            p->stats.rejected_rtp++;
            return LP_ERR_STATE;
        }
        uint8_t opus[LP_RTP_MAX_OPUS_BYTES];
        size_t opus_len = 0u;
        uint16_t seq = 0u;
        uint32_t ts = 0u;
        lp_status_t st = lp_rtp_unpack_opus(p, pkt, len, opus, sizeof(opus),
                                            &opus_len, &seq, &ts);
        if (st == LP_OK && p->cfg.on_audio_packet != NULL) {
            p->cfg.on_audio_packet(opus, opus_len, seq, ts, p->cfg.user_data);
        }
        return st;
    }
    return LP_OK;
}

lp_status_t lp_peer_send_opus_frame(lp_peer_t *p, const uint8_t *opus, size_t opus_len)
{
    if (p == NULL || opus == NULL) {
        return LP_ERR_NULL;
    }
    if (p->state != LP_STATE_CONNECTED || !p->dtls_verified || p->cfg.on_send_udp == NULL) {
        return LP_ERR_STATE;
    }
    uint8_t rtp[LP_RTP_HEADER_BYTES + LP_RTP_MAX_OPUS_BYTES];
    size_t rtp_len = 0u;
    lp_status_t st = lp_rtp_pack_opus(p, opus, opus_len, rtp, sizeof(rtp), &rtp_len);
    if (st != LP_OK) {
        return st;
    }
    return p->cfg.on_send_udp(rtp, rtp_len, p->cfg.user_data) >= 0 ? LP_OK : LP_ERR_RTP;
}

static void on_206_pcm_frame(const int16_t pcm[BUZZ_AUDIO_FRAME_SAMPLES], void *ctx)
{
    lp_peer_t *p = (lp_peer_t *)ctx;
    if (p == NULL || p->state != LP_STATE_CONNECTED || !p->dtls_verified ||
        p->cfg.on_encode_opus == NULL) {
        return;
    }
    uint8_t opus[LP_RTP_MAX_OPUS_BYTES];
    int enc_len = p->cfg.on_encode_opus(pcm, opus, sizeof(opus), p->cfg.user_data);
    if (enc_len > 0 && (size_t)enc_len <= sizeof(opus)) {
        (void)lp_peer_send_opus_frame(p, opus, (size_t)enc_len);
    }
}

size_t lp_peer_feed_pcm_206(lp_peer_t *p, buzz_audio_fsm_t *audio,
                            const int16_t *pcm, size_t count)
{
    if (p == NULL || audio == NULL || pcm == NULL || count == 0u) {
        return 0u;
    }
    return buzz_audio_push_pcm(audio, pcm, count, on_206_pcm_frame, p);
}

void lp_peer_close(lp_peer_t *p)
{
    if (p == NULL) {
        return;
    }
    p->dtls_verified = false;
    p->has_pending_txid = false;
    set_state(p, LP_STATE_CLOSED);
}
