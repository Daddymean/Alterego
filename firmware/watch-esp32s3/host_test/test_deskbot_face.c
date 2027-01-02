/*
 * Host unit tests for components/deskbot_face (pose morphing, easeOutBack,
 * smooth cubic blink, IMU tilt float, and 410x502 screen bounds).
 * SPDX-License-Identifier: Apache-2.0
 */
#include "deskbot_face.h"

#include <stdio.h>

static int s_tests = 0;
static int s_failed = 0;

static void expect_true(bool cond, const char *msg)
{
    s_tests++;
    if (!cond) {
        fprintf(stderr, "FAIL: %s\n", msg);
        s_failed++;
    }
}

static void assert_bounds_410x502(const db_face_frame_t *f)
{
    bool in_bounds = true;
    for (uint32_t i = 0u; i < DB_EYE_PTS; i++) {
        if (f->left_eye[i].x < 0 || f->left_eye[i].x >= WATCH_LCD_W ||
            f->left_eye[i].y < 0 || f->left_eye[i].y >= WATCH_LCD_H ||
            f->right_eye[i].x < 0 || f->right_eye[i].x >= WATCH_LCD_W ||
            f->right_eye[i].y < 0 || f->right_eye[i].y >= WATCH_LCD_H) {
            in_bounds = false;
        }
    }
    expect_true(in_bounds, "all 32 eye contour vertices stay strictly within 410x502");
}

int main(void)
{
    db_face_anim_t anim;
    db_face_init(&anim, 0x12345678u, 0u);

    db_face_frame_t idle_f;
    db_face_step(&anim, 0u, &idle_f);
    assert_bounds_410x502(&idle_f);
    expect_true(idle_f.pose == DB_POSE_IDLE, "initial pose is IDLE");
    expect_true(idle_f.left_center.x < DB_FACE_CENTER_X && idle_f.right_center.x > DB_FACE_CENTER_X,
                "left and right eyes bracket 410px horizontal center");
    expect_true(idle_f.left_bbox_h > 60 && idle_f.right_bbox_h > 60,
                "idle eyes open vertically (>60 px)");

    /* Blink squashes vertical height near midpoint (90 ms of 180 ms) and reopens after 180 ms */
    db_face_trigger_blink(&anim, 100u);
    db_face_frame_t mid_blink;
    db_face_step(&anim, 190u, &mid_blink);
    assert_bounds_410x502(&mid_blink);
    expect_true(mid_blink.blink_closed > 0.95f && mid_blink.left_bbox_h < 20,
                "midpoint of 180ms blink closes eyes (<20 px)");

    db_face_frame_t post_blink;
    db_face_step(&anim, 300u, &post_blink);
    expect_true(post_blink.blink_closed == 0.0f && post_blink.left_bbox_h > 60,
                "eyes reopen cleanly after blink completes");

    /* Pose morph IDLE -> WINK over 260 ms leaves left eye open and right eye winked */
    db_face_set_pose(&anim, DB_POSE_WINK, 400u);
    db_face_frame_t mid_morph;
    db_face_step(&anim, 530u, &mid_morph);
    assert_bounds_410x502(&mid_morph);
    expect_true(anim.morphing && mid_morph.morph_progress > 0.3f,
                "50% elapsed morph is in-flight");

    db_face_frame_t end_morph;
    db_face_step(&anim, 700u, &end_morph);
    assert_bounds_410x502(&end_morph);
    expect_true(!anim.morphing && end_morph.pose == DB_POSE_WINK,
                "morph settles on WINK after 260ms");
    expect_true(end_morph.left_bbox_h > end_morph.right_bbox_h + 40,
                "WINK keeps left eye tall and right eye closed");

    /* Extreme QMI8658 IMU tilt shifts eye centers smoothly without leaving 410x502 */
    db_face_set_pose(&anim, DB_POSE_HAPPY, 800u);
    db_face_apply_imu_tilt(&anim, 1.8f, -1.8f, 200u);
    db_face_frame_t tilted;
    db_face_step(&anim, 1100u, &tilted);
    assert_bounds_410x502(&tilted);
    expect_true(tilted.left_center.x > idle_f.left_center.x,
                "positive X accelerometer tilt shifts gaze rightward");

    /* Sweep every pose across 5 seconds to catch any UBSan or bounds edge case */
    for (int p = 0; p < (int)DB_POSE_COUNT; p++) {
        uint32_t t = 1200u + (uint32_t)p * 500u;
        db_face_set_pose(&anim, (db_pose_id_t)p, t);
        db_face_set_speech_level(&anim, 0.75f);
        for (uint32_t dt = 0u; dt <= 300u; dt += 60u) {
            db_face_frame_t f;
            db_face_step(&anim, t + dt, &f);
            assert_bounds_410x502(&f);
        }
    }

    printf("test_deskbot_face: %d/%d passed\n", s_tests - s_failed, s_tests);
    return s_failed == 0 ? 0 : 1;
}
