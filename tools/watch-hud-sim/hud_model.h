/*
 * Somatic HUD model for the Waveshare ESP32-S3-Touch-AMOLED-2.06 (410x502 CO5300).
 *
 * Desktop simulator only. Portable C11, no LVGL/SDL dependency, so the model and
 * the phone-to-watch preview parser can be unit tested on the host.
 *
 * The phone-to-watch messages follow docs/COMPANION_PROTOCOL.md section 15 as
 * specified in Alterego PR #40:
 *   state     {"state":"idle"|"thinking"|"ready"}
 *   reply     {"turn":u32,"text":string of at most 280 Unicode code points,"final":bool}
 *   supersede {"turn":u32}
 *
 * SPDX-License-Identifier: MIT
 */
#ifndef HUD_MODEL_H
#define HUD_MODEL_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define HUD_REPLY_MAX_CP 280
#define HUD_REPLY_MAX_BYTES (HUD_REPLY_MAX_CP * 4)
#define HUD_ENVELOPE_MAX_BYTES 512

typedef enum {
    HUD_IDLE = 0,      /* wire state "idle"                                     */
    HUD_LISTENING,     /* local: wake word / push-to-talk capture on the watch  */
    HUD_THINKING,      /* wire state "thinking"                                 */
    HUD_REPLYING,      /* local: a reply is on screen                           */
    HUD_READY,         /* wire state "ready"                                    */
    HUD_STATE_COUNT
} hud_state_t;

typedef enum {
    HUD_MSG_NONE = 0,
    HUD_MSG_STATE,
    HUD_MSG_REPLY,
    HUD_MSG_SUPERSEDE
} hud_msg_kind_t;

typedef struct {
    hud_msg_kind_t kind;
    int wire_state;                     /* HUD_MSG_STATE: HUD_IDLE / HUD_THINKING / HUD_READY */
    uint32_t turn;                      /* HUD_MSG_REPLY / HUD_MSG_SUPERSEDE */
    bool final;                         /* HUD_MSG_REPLY */
    char text[HUD_REPLY_MAX_BYTES + 1]; /* HUD_MSG_REPLY, UTF-8 */
    size_t text_len;
} hud_msg_t;

typedef enum {
    HUD_PARSE_OK = 0,
    HUD_PARSE_ERR_JSON,       /* malformed JSON, trailing garbage, bad UTF-8, \u0000 */
    HUD_PARSE_ERR_SCHEMA,     /* unknown/duplicate/missing key, wrong type */
    HUD_PARSE_ERR_VALUE,      /* bad state name, text > 280 code points, turn > u32 */
    HUD_PARSE_ERR_TOO_LARGE   /* envelope longer than 512 bytes */
} hud_parse_result_t;

typedef enum {
    HUD_APPLIED = 0,
    HUD_IGNORED_STALE_TURN,   /* reply older than the shown turn */
    HUD_IGNORED_SUPERSEDED    /* reply turn already superseded */
} hud_apply_result_t;

typedef struct {
    hud_state_t state;         /* rendered somatic state */
    hud_state_t phone_state;   /* last wire state (idle/thinking/ready) */
    bool reply_visible;
    uint32_t reply_turn;
    bool reply_final;
    char reply_text[HUD_REPLY_MAX_BYTES + 1];
    bool have_shown_turn;
    uint32_t last_shown_turn;
    bool have_superseded;
    uint32_t superseded_through;
    bool haptic;               /* set when a reply{final:true} is shown */
    uint32_t haptic_count;
} hud_model_t;

void hud_model_init(hud_model_t * m);
void hud_model_set_listening(hud_model_t * m);
hud_apply_result_t hud_model_apply(hud_model_t * m, const hud_msg_t * msg);
/* Disconnect / new pairing / bond clear / host reset: clear screen and ordering state. */
void hud_model_reset_link(hud_model_t * m);

/* Parse one phone-to-watch JSON message: either the full section 15 envelope
 * {"v":1,...,"type":"reply","body":{...}} or a bare {"type":...,"body":{...}}. */
hud_parse_result_t hud_parse_message(const char * json, size_t len, hud_msg_t * out);
const char * hud_parse_result_str(hud_parse_result_t r);
const char * hud_state_name(hud_state_t s);

#ifdef __cplusplus
}
#endif
#endif
