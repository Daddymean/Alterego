/*
 * Portable C11 animated companion eye/face engine (8 poses, easeOutBack
 * morphing, cubic smooth blink, spherical lens projection, and QMI8658 IMU
 * tilt float) adapted to Waveshare ESP32-S3-Touch-AMOLED-2.06 (410x502).
 *
 * Clean-room C11 adaptation from summer-exe/deskbot (Apache-2.0).
 * Upstream: https://github.com/summer-exe/deskbot
 * Commit: 1e1a80a3e0bfbbed5069594fa4bf2205e9b39421
 *
 * Hardware & license boundaries:
 * - Uses verified Waveshare 2.06 dimensions from watch_board_pins.h (410x502);
 *   zero round-AMOLED/servo pins, zero Arduino glue, zero narrowfont.h copied.
 * - Zero Grok Voice, Wi-Fi, WebSocket, ntfy, or OTA cloud paths.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef DESKBOT_FACE_H
#define DESKBOT_FACE_H

#include "watch_board_pins.h"

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define DB_EYE_PTS       16u
#define DB_MORPH_MS      260u
#define DB_BLINK_MS      180u
#define DB_FACE_CENTER_X (WATCH_LCD_W / 2)       /* 205 */
#define DB_FACE_CENTER_Y (WATCH_LCD_H / 2 - 12)  /* 239 */

typedef enum {
    DB_POSE_IDLE = 0,
    DB_POSE_LISTENING = 1,
    DB_POSE_HAPPY = 2,
    DB_POSE_THINKING = 3,
    DB_POSE_SPEAKING = 4,
    DB_POSE_SLEEPY = 5,
    DB_POSE_GUARD_ALERT = 6,
    DB_POSE_WINK = 7,
    DB_POSE_COUNT = 8
} db_pose_id_t;

typedef struct {
    int16_t x;
    int16_t y;
} db_point_i16_t;

typedef struct {
    db_point_i16_t left_eye[DB_EYE_PTS];
    db_point_i16_t right_eye[DB_EYE_PTS];
    db_point_i16_t left_center;
    db_point_i16_t right_center;
    int16_t left_bbox_h;
    int16_t right_bbox_h;
    float blink_closed;   /* 0.0 = open, 1.0 = closed */
    float morph_progress; /* 0.0 .. 1.0 */
    db_pose_id_t pose;
} db_face_frame_t;

typedef struct {
    db_pose_id_t current_pose;
    db_pose_id_t target_pose;
    bool morphing;
    uint32_t morph_start_ms;

    bool blinking;
    uint32_t blink_start_ms;
    uint32_t next_blink_ms;

    float gaze_x;
    float gaze_y;
    float gaze_from_x;
    float gaze_from_y;
    float gaze_to_x;
    float gaze_to_y;
    uint32_t gaze_start_ms;
    uint32_t gaze_dur_ms;
    uint32_t next_saccade_ms;

    float tilt_x;
    float tilt_y;
    float speech_level; /* 0..1 speaking mouth/eye pulse */
    uint32_t rng_state;
} db_face_anim_t;

void db_face_init(db_face_anim_t *anim, uint32_t seed, uint32_t now_ms);
void db_face_set_pose(db_face_anim_t *anim, db_pose_id_t pose, uint32_t now_ms);
void db_face_trigger_blink(db_face_anim_t *anim, uint32_t now_ms);
void db_face_set_speech_level(db_face_anim_t *anim, float level_0_to_1);
void db_face_apply_imu_tilt(db_face_anim_t *anim, float ax_g, float ay_g, uint32_t dt_ms);
void db_face_step(db_face_anim_t *anim, uint32_t now_ms, db_face_frame_t *out_frame);
const char *db_face_pose_name(db_pose_id_t pose);

#ifdef __cplusplus
}
#endif

#endif /* DESKBOT_FACE_H */
