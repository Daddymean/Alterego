/*
 * Portable C11 animated companion eye/face engine adapted from
 * summer-exe/deskbot (Apache-2.0) for 410x502 Waveshare 2.06" AMOLED.
 *
 * Upstream: https://github.com/summer-exe/deskbot
 * Commit: 1e1a80a3e0bfbbed5069594fa4bf2205e9b39421
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include "deskbot_face.h"

#include <math.h>
#include <string.h>

#define DB_PI         3.14159265358979323846f
#define DB_LENS_R     184.0f
#define DB_LENS_RM    (1.38f * DB_LENS_R)
#define DB_GAZE_MAX_X 42.0f
#define DB_GAZE_MAX_Y 34.0f
#define DB_TILT_MAX   26.0f

typedef struct {
    const char *name;
    float rx_l;
    float ry_l;
    float rx_r;
    float ry_r;
    float top_arch_l;   /* negative squints upper lid, positive arches happy */
    float top_arch_r;
    float bot_smile_l;  /* positive lifts lower lid into crescent smile */
    float bot_smile_r;
    float cant_deg_l;   /* brow tilt angle */
    float cant_deg_r;
    float offset_y;
} db_pose_spec_t;

static const db_pose_spec_t k_poses[DB_POSE_COUNT] = {
    /* IDLE */
    { "IDLE",        42.0f, 56.0f, 42.0f, 56.0f,  0.0f,  0.0f,  0.0f,  0.0f,   0.0f,   0.0f,  0.0f },
    /* LISTENING: wider attentive eyes */
    { "LISTENING",   46.0f, 64.0f, 46.0f, 64.0f,  4.0f,  4.0f,  0.0f,  0.0f,  -3.0f,   3.0f, -4.0f },
    /* HAPPY: crescent lower-lid smile */
    { "HAPPY",       45.0f, 48.0f, 45.0f, 48.0f,  6.0f,  6.0f, 22.0f, 22.0f,  -4.0f,   4.0f, -2.0f },
    /* THINKING: asymmetric upward glance */
    { "THINKING",    40.0f, 44.0f, 44.0f, 58.0f, -8.0f,  3.0f,  4.0f,  0.0f,   6.0f,  -5.0f, -6.0f },
    /* SPEAKING: lively rounded eyes */
    { "SPEAKING",    44.0f, 58.0f, 44.0f, 58.0f,  3.0f,  3.0f,  6.0f,  6.0f,   0.0f,   0.0f,  0.0f },
    /* SLEEPY: heavy upper lids */
    { "SLEEPY",      44.0f, 22.0f, 44.0f, 22.0f, -9.0f, -9.0f,  2.0f,  2.0f,   4.0f,  -4.0f, 10.0f },
    /* GUARD_ALERT: focused protective cant */
    { "GUARD_ALERT", 43.0f, 50.0f, 43.0f, 50.0f, -7.0f, -7.0f,  0.0f,  0.0f,  12.0f, -12.0f,  0.0f },
    /* WINK: left open, right closed smile */
    { "WINK",        44.0f, 56.0f, 45.0f,  8.0f,  4.0f,  2.0f,  6.0f, 10.0f,  -3.0f,   6.0f,  0.0f },
};

static float clampf(float v, float lo, float hi)
{
    return v < lo ? lo : (v > hi ? hi : v);
}

static int16_t clamp_coord(float v, int16_t lo, int16_t hi)
{
    long r = lroundf(v);
    if (r < (long)lo) return lo;
    if (r > (long)hi) return hi;
    return (int16_t)r;
}

/* Smooth cubic Hermite (3u^2 - 2u^3) */
static float smooth01(float u)
{
    u = clampf(u, 0.0f, 1.0f);
    return u * u * (3.0f - 2.0f * u);
}

/* easeOutBack (c = 1.7) capped at 1.08 so thin shapes never invert */
static float ease_out_back(float u)
{
    u = clampf(u, 0.0f, 1.0f);
    const float c = 1.7f;
    float t = u - 1.0f;
    return clampf(1.0f + (c + 1.0f) * t * t * t + c * t * t, 0.0f, 1.08f);
}

static float next_rand01(db_face_anim_t *anim)
{
    anim->rng_state = anim->rng_state * 1664525u + 1013904223u;
    return (float)(anim->rng_state >> 8u) * (1.0f / 16777216.0f);
}

/* Spherical lens distortion adapted from deskbot face::lens */
static void apply_spherical_lens(float *x, float *y)
{
    float vx = *x;
    float vy = *y;
    float r = sqrtf(vx * vx + vy * vy);
    if (r < 1e-5f) return;
    float clamped = r < DB_LENS_RM ? r : DB_LENS_RM;
    float rr = DB_LENS_R * sinf(clamped * DB_PI / (2.0f * DB_LENS_RM));
    float scale = rr / r;
    *x = vx * scale;
    *y = vy * scale;
}

static void sample_eye_local(const db_pose_spec_t *spec,
                             bool is_right,
                             float speech_boost,
                             float out_pts[DB_EYE_PTS][2])
{
    float rx = is_right ? spec->rx_r : spec->rx_l;
    float ry = (is_right ? spec->ry_r : spec->ry_l) * (1.0f + speech_boost * 0.12f);
    float top_arch = is_right ? spec->top_arch_r : spec->top_arch_l;
    float bot_smile = is_right ? spec->bot_smile_r : spec->bot_smile_l;
    float cant_rad = (is_right ? spec->cant_deg_r : spec->cant_deg_l) * (DB_PI / 180.0f);
    float ca = cosf(cant_rad);
    float sa = sinf(cant_rad);

    for (uint32_t i = 0u; i < DB_EYE_PTS; i++) {
        float theta = (2.0f * DB_PI * (float)i) / (float)DB_EYE_PTS;
        float ct = cosf(theta);
        float st = sinf(theta); /* st < 0 top half, st > 0 bottom half */
        float px = rx * ct;
        float py = ry * st;

        if (st < 0.0f) {
            py -= top_arch * (-st);
        } else if (bot_smile > 0.0f) {
            py -= bot_smile * st * (1.0f - 0.35f * ct * ct);
        }

        float rx_p = px * ca - py * sa;
        float ry_p = px * sa + py * ca + spec->offset_y;
        out_pts[i][0] = rx_p;
        out_pts[i][1] = ry_p;
    }
}

void db_face_init(db_face_anim_t *anim, uint32_t seed, uint32_t now_ms)
{
    if (!anim) return;
    memset(anim, 0, sizeof(*anim));
    anim->current_pose = DB_POSE_IDLE;
    anim->target_pose = DB_POSE_IDLE;
    anim->rng_state = seed != 0u ? seed : 0x414C5445u;
    anim->next_blink_ms = now_ms + 2100u;
    anim->next_saccade_ms = now_ms + 1200u;
    anim->gaze_dur_ms = 420u;
}

void db_face_set_pose(db_face_anim_t *anim, db_pose_id_t pose, uint32_t now_ms)
{
    if (!anim) return;
    if ((int)pose < 0 || pose >= DB_POSE_COUNT) return;
    if (anim->morphing) {
        anim->current_pose = anim->target_pose;
    }
    if (pose == anim->current_pose) {
        anim->morphing = false;
        return;
    }
    anim->target_pose = pose;
    anim->morph_start_ms = now_ms;
    anim->morphing = true;
}

void db_face_trigger_blink(db_face_anim_t *anim, uint32_t now_ms)
{
    if (!anim) return;
    anim->blinking = true;
    anim->blink_start_ms = now_ms;
    anim->next_blink_ms = now_ms + 2400u + (uint32_t)(next_rand01(anim) * 1800.0f);
}

void db_face_set_speech_level(db_face_anim_t *anim, float level_0_to_1)
{
    if (!anim) return;
    anim->speech_level = clampf(level_0_to_1, 0.0f, 1.0f);
}

void db_face_apply_imu_tilt(db_face_anim_t *anim, float ax_g, float ay_g, uint32_t dt_ms)
{
    if (!anim) return;
    float target_x = clampf(ax_g * 22.0f, -DB_TILT_MAX, DB_TILT_MAX);
    float target_y = clampf(ay_g * 22.0f, -DB_TILT_MAX, DB_TILT_MAX);
    float alpha = clampf((float)dt_ms / 180.0f, 0.05f, 1.0f);
    anim->tilt_x += (target_x - anim->tilt_x) * alpha;
    anim->tilt_y += (target_y - anim->tilt_y) * alpha;
}

const char *db_face_pose_name(db_pose_id_t pose)
{
    if ((int)pose < 0 || pose >= DB_POSE_COUNT) return "IDLE";
    return k_poses[pose].name;
}

void db_face_step(db_face_anim_t *anim, uint32_t now_ms, db_face_frame_t *out_frame)
{
    if (!anim || !out_frame) return;
    memset(out_frame, 0, sizeof(*out_frame));

    /* 1. Morph state */
    float morph_w = 0.0f;
    if (anim->morphing) {
        uint32_t elapsed = now_ms >= anim->morph_start_ms ? (now_ms - anim->morph_start_ms) : 0u;
        if (elapsed >= DB_MORPH_MS) {
            anim->current_pose = anim->target_pose;
            anim->morphing = false;
            morph_w = 0.0f;
        } else {
            morph_w = ease_out_back((float)elapsed / (float)DB_MORPH_MS);
        }
    }

    /* 2. Blink envelope */
    if (!anim->blinking && now_ms >= anim->next_blink_ms) {
        db_face_trigger_blink(anim, now_ms);
    }
    float blink = 0.0f;
    if (anim->blinking) {
        uint32_t bel = now_ms >= anim->blink_start_ms ? (now_ms - anim->blink_start_ms) : 0u;
        if (bel >= DB_BLINK_MS) {
            anim->blinking = false;
        } else {
            float half = (float)DB_BLINK_MS * 0.5f;
            float u = (float)bel < half ? ((float)bel / half) : ((float)(DB_BLINK_MS - bel) / half);
            blink = smooth01(u);
        }
    }

    /* 3. Gaze saccades */
    if (now_ms >= anim->next_saccade_ms) {
        anim->gaze_from_x = anim->gaze_x;
        anim->gaze_from_y = anim->gaze_y;
        float drift = anim->current_pose == DB_POSE_SLEEPY ? 0.25f : 1.0f;
        anim->gaze_to_x = (next_rand01(anim) * 2.0f - 1.0f) * DB_GAZE_MAX_X * drift;
        anim->gaze_to_y = (next_rand01(anim) * 2.0f - 1.0f) * DB_GAZE_MAX_Y * drift;
        anim->gaze_start_ms = now_ms;
        anim->gaze_dur_ms = 320u + (uint32_t)(next_rand01(anim) * 240.0f);
        anim->next_saccade_ms = now_ms + 1100u + (uint32_t)(next_rand01(anim) * 1600.0f);
    }
    if (anim->gaze_dur_ms > 0u && now_ms >= anim->gaze_start_ms) {
        float gu = smooth01((float)(now_ms - anim->gaze_start_ms) / (float)anim->gaze_dur_ms);
        anim->gaze_x = anim->gaze_from_x + (anim->gaze_to_x - anim->gaze_from_x) * gu;
        anim->gaze_y = anim->gaze_from_y + (anim->gaze_to_y - anim->gaze_from_y) * gu;
    }

    /* 4. Sample and blend poses */
    float speech = (anim->current_pose == DB_POSE_SPEAKING || anim->target_pose == DB_POSE_SPEAKING)
                       ? anim->speech_level
                       : 0.0f;
    float cur_l[DB_EYE_PTS][2];
    float cur_r[DB_EYE_PTS][2];
    sample_eye_local(&k_poses[anim->current_pose], false, speech, cur_l);
    sample_eye_local(&k_poses[anim->current_pose], true, speech, cur_r);

    if (anim->morphing) {
        float nxt_l[DB_EYE_PTS][2];
        float nxt_r[DB_EYE_PTS][2];
        sample_eye_local(&k_poses[anim->target_pose], false, speech, nxt_l);
        sample_eye_local(&k_poses[anim->target_pose], true, speech, nxt_r);
        for (uint32_t i = 0u; i < DB_EYE_PTS; i++) {
            cur_l[i][0] += (nxt_l[i][0] - cur_l[i][0]) * morph_w;
            cur_l[i][1] += (nxt_l[i][1] - cur_l[i][1]) * morph_w;
            cur_r[i][0] += (nxt_r[i][0] - cur_r[i][0]) * morph_w;
            cur_r[i][1] += (nxt_r[i][1] - cur_r[i][1]) * morph_w;
        }
    }

    /* 5. Apply blink vertical squash, gaze + IMU float + spherical lens onto 410x502 */
    const float base_sep_x = 76.0f;
    float shift_x = anim->gaze_x + anim->tilt_x;
    float shift_y = anim->gaze_y + anim->tilt_y;
    float open_scale = 1.0f - 0.90f * blink;

    int16_t min_ly = WATCH_LCD_H, max_ly = 0;
    int16_t min_ry = WATCH_LCD_H, max_ry = 0;
    int32_t sum_lx = 0, sum_ly = 0, sum_rx = 0, sum_ry = 0;

    for (uint32_t i = 0u; i < DB_EYE_PTS; i++) {
        float lx = -base_sep_x + cur_l[i][0] + shift_x;
        float ly = cur_l[i][1] * open_scale + shift_y;
        apply_spherical_lens(&lx, &ly);
        int16_t sx_l = clamp_coord((float)DB_FACE_CENTER_X + lx, 0, (int16_t)(WATCH_LCD_W - 1));
        int16_t sy_l = clamp_coord((float)DB_FACE_CENTER_Y + ly, 0, (int16_t)(WATCH_LCD_H - 1));
        out_frame->left_eye[i].x = sx_l;
        out_frame->left_eye[i].y = sy_l;
        if (sy_l < min_ly) min_ly = sy_l;
        if (sy_l > max_ly) max_ly = sy_l;
        sum_lx += sx_l;
        sum_ly += sy_l;

        float rx = base_sep_x + cur_r[i][0] + shift_x;
        float ry = cur_r[i][1] * open_scale + shift_y;
        apply_spherical_lens(&rx, &ry);
        int16_t sx_r = clamp_coord((float)DB_FACE_CENTER_X + rx, 0, (int16_t)(WATCH_LCD_W - 1));
        int16_t sy_r = clamp_coord((float)DB_FACE_CENTER_Y + ry, 0, (int16_t)(WATCH_LCD_H - 1));
        out_frame->right_eye[i].x = sx_r;
        out_frame->right_eye[i].y = sy_r;
        if (sy_r < min_ry) min_ry = sy_r;
        if (sy_r > max_ry) max_ry = sy_r;
        sum_rx += sx_r;
        sum_ry += sy_r;
    }

    out_frame->left_center.x = (int16_t)(sum_lx / (int32_t)DB_EYE_PTS);
    out_frame->left_center.y = (int16_t)(sum_ly / (int32_t)DB_EYE_PTS);
    out_frame->right_center.x = (int16_t)(sum_rx / (int32_t)DB_EYE_PTS);
    out_frame->right_center.y = (int16_t)(sum_ry / (int32_t)DB_EYE_PTS);
    out_frame->left_bbox_h = (int16_t)(max_ly - min_ly);
    out_frame->right_bbox_h = (int16_t)(max_ry - min_ry);
    out_frame->blink_closed = blink;
    out_frame->morph_progress = anim->morphing ? clampf(morph_w, 0.0f, 1.0f) : 1.0f;
    out_frame->pose = anim->morphing ? anim->target_pose : anim->current_pose;
}
