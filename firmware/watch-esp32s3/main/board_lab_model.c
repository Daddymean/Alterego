// SPDX-License-Identifier: Apache-2.0
#include "board_lab_model.h"
#include <string.h>

bool board_lab_decode_touch(const uint8_t raw[5], bool *pressed, uint16_t *x, uint16_t *y)
{
    if (!raw || !pressed || !x || !y || raw[0] > 1) return false;
    if (raw[0] == 0) { *pressed=false; *x=*y=0; return true; }
    uint16_t px=(uint16_t)(((raw[1]&15u)<<8)|raw[2]);
    uint16_t py=(uint16_t)(((raw[3]&15u)<<8)|raw[4]);
    if (px>=410 || py>=502) return false;
    *x=px; *y=py; *pressed=true; return true;
}
/* Tiny fixed 5x7 glyphs: no chat content or arbitrary strings reach the HUD. */
static const uint8_t glyphs[][7] = {
    {0,0,0,0,0,0,0}, // space
    {14,17,17,31,17,17,17}, // A
    {30,17,17,30,17,17,30}, // B
    {31,16,16,30,16,16,31}, // E
    {31,16,16,30,16,16,16}, // F
    {4,4,4,4,4,4,4}, // I
    {17,18,20,24,20,18,17}, // K
    {16,16,16,16,16,16,31}, // L
    {17,25,21,19,17,17,17}, // N
    {14,17,17,17,17,17,14}, // O
    {30,17,17,30,16,16,16}, // P
    {31,4,4,4,4,4,4}, // T
    {17,17,17,21,21,21,10}, // W
};
bool board_lab_render_status(companion_lab_view_t view, uint16_t *buffer, size_t capacity)
{
    static const char alphabet[]=" ABEFIKLNOPTW";
    static const char *const labels[]={"OFFLINE","TAP","WAIT","LAB OK"};
    static const uint16_t colors[]={0x4208,0x03ff,0xffe0,0x07e0};
    if (!buffer||capacity<410u*BOARD_LAB_STATUS_ROWS||
        (unsigned)view>=sizeof(colors)/sizeof(colors[0])) return false;
    uint8_t *wire=(uint8_t *)buffer;
    const char *label=labels[view]; size_t len=strlen(label);
    unsigned left=(410u-(unsigned)len*12u)/2u;
    for (unsigned y=0;y<BOARD_LAB_STATUS_ROWS;y++) for(unsigned x=0;x<410;x++){
        uint16_t color=colors[view];
        if (y>=3&&y<17&&x>=left&&x<left+len*12u) {
            unsigned index=(x-left)/12u, col=((x-left)%12u)/2u;
            const char *letter=strchr(alphabet,label[index]);
            if(letter&&col<5&&((glyphs[letter-alphabet][(y-3)/2]>>(4-col))&1u)) color=0;
        }
        size_t pos=2u*((size_t)y*410u+x);
        wire[pos]=(uint8_t)(color>>8); wire[pos+1]=(uint8_t)color;
    }
    return true;
}
