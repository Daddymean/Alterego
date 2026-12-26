// SPDX-License-Identifier: Apache-2.0
#include "lab_model.h"
#include <assert.h>
#include <stdio.h>
#include <stdint.h>
int main(void) {
    lab_model_t model = {0};
    assert(!lab_touch(&model, true, true, 200, 350)); // must see release first
    assert(!lab_touch(&model, true, false, 0, 0));
    assert(lab_touch(&model, true, true, 200, 350));
    assert(model.count == 1);
    assert(!lab_touch(&model, true, true, 200, 350));
    assert(!lab_touch(&model, false, false, 0, 0)); // read error isn't release
    assert(!lab_touch(&model, true, true, 200, 350));
    assert(!lab_touch(&model, true, false, 0, 0));
    assert(!lab_touch(&model, true, true, 500, 350)); // out of bounds doesn't arm
    assert(!lab_touch(&model, true, true, 200, 350));
    assert(!lab_touch(&model, true, false, 0, 0));
    assert(lab_touch(&model, true, true, 200, 350));
    assert(model.count == 2);
    assert(lab_pixel(10, 10, 0) == 0);
    assert(lab_pixel(50, 80, 0) == 0xf800);
    assert(lab_pixel(180, 80, 0) == 0x07e0);
    assert(lab_pixel(310, 80, 0) == 0x001f);
    assert(lab_pixel(70, 310, 0) != lab_pixel(70, 310, 1));
    uint16_t buf[410*2+2] = {0}; buf[0]=0xdead;buf[821]=0xbeef;
    assert(lab_render_rows(buf+1, 820, 500, 2, model.count));
    assert(buf[0]==0xdead && buf[821]==0xbeef);
    assert(!lab_render_rows(buf+1, 819, 500, 2, model.count));
    assert(!lab_render_rows(buf+1, 820, 501, 2, model.count));
    assert(!lab_render_rows(buf+1, 820, 0, 0, model.count));
    puts("PASSED: 23 board model assertions");
}
