// SPDX-License-Identifier: Apache-2.0
#include "lab_model.h"
#include <limits.h>
bool lab_touch(lab_model_t *state, bool valid, bool pressed, uint16_t x, uint16_t y) {
    if (!state || !valid) return false;
    if (!pressed) { state->armed=true; return false; }
    bool armed=state->armed; state->armed=false;
    if (!armed || x < 45 || x >= 365 || y < 280 || y >= 420 || state->count == UINT32_MAX) return false;
    state->count++; return true;
}
uint16_t lab_pixel(unsigned x, unsigned y, uint32_t count) {
    if (x >= LAB_WIDTH || y >= LAB_HEIGHT) return 0;
    if (y >= 50 && y < 150) {
        if (x >= 35 && x < 135) return 0xf800;
        if (x >= 155 && x < 255) return 0x07e0;
        if (x >= 275 && x < 375) return 0x001f;
    }
    if (x>=45 && x<365 && y>=280 && y<420) {
        if (x<50 || x>=360 || y<285 || y>=415) return 0xffff;
        return (count & 1u) ? 0x07e0 : 0x001f;
    }
    /* Eight visible binary count lamps, least significant on the left. */
    if (y>=190 && y<230 && x>=45 && x<365) {
        unsigned i=(x-45)/40;
        if ((x-45)%40<30) return (count & (1u<<i)) ? 0xffff : 0x4208;
    }
    return 0;
}
bool lab_render_rows(uint16_t *buffer, size_t capacity, unsigned y, unsigned rows, uint32_t count) {
    if (!buffer || y>=LAB_HEIGHT || !rows || rows>LAB_HEIGHT-y || (y&1u) || (rows&1u)
        || capacity < (size_t)LAB_WIDTH*rows) return false;
    uint8_t *wire=(uint8_t *)buffer;
    for (unsigned r=0;r<rows;r++) for(unsigned x=0;x<LAB_WIDTH;x++){
        uint16_t p=lab_pixel(x,y+r,count);size_t off=2*((size_t)r*LAB_WIDTH+x);
        wire[off]=(uint8_t)(p>>8);wire[off+1]=(uint8_t)p;
    }
    return true;
}
