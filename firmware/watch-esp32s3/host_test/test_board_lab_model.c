// SPDX-License-Identifier: Apache-2.0
#include "board_lab_model.h"
#include <stdio.h>
static unsigned checks, failures;
#define CHECK(expr) do { checks++; if (!(expr)) { failures++; printf("FAIL %d: %s\n", __LINE__,#expr); } } while(0)
int main(void) {
    bool pressed=false; uint16_t x=0,y=0;
    const uint8_t release[]={0,255,255,255,255}, tap[]={1,0x81,0x00,0x01,0x40},
        bad[]={0xff,0,0,0,0}, multi[]={2,0,0,0,0}, out[]={1,0x0f,0xff,0,0};
    CHECK(board_lab_decode_touch(release,&pressed,&x,&y)&&!pressed);
    CHECK(board_lab_decode_touch(tap,&pressed,&x,&y)&&pressed&&x==256&&y==320);
    CHECK(!board_lab_decode_touch(bad,&pressed,&x,&y));
    CHECK(!board_lab_decode_touch(multi,&pressed,&x,&y));
    CHECK(!board_lab_decode_touch(out,&pressed,&x,&y));
    static uint16_t pixels[410*20];
    CHECK(board_lab_render_status(COMPANION_LAB_OK,pixels,410*20));
    const uint8_t *wire=(const uint8_t *)pixels;
    CHECK(wire[0]==0x07&&wire[1]==0xe0); // green background RGB565 big-endian
    unsigned black=0;
    for(size_t i=0;i<410u*20u;i++) if(wire[2*i]==0&&wire[2*i+1]==0) black++;
    CHECK(black>0&&black<410*20);
    CHECK(board_lab_render_status(COMPANION_LAB_OFFLINE,pixels,410*20));
    CHECK(wire[0]==0x42&&wire[1]==0x08);
    CHECK(!board_lab_render_status(COMPANION_LAB_OK,pixels,1));
    CHECK(!board_lab_render_status((companion_lab_view_t)99,pixels,410*20));
    printf("%s: %u checks, %u failures\n",failures?"FAIL":"PASS",checks,failures);
    return failures!=0;
}
