#include <assert.h>
#include <stdio.h>
#include "swap.h"
static int v[2][KEY_MAX];
static void rec(void *c, int t, int code, int val) { (void)c; v[t == EV_KEY][code] = val; }
int main(void) {
    for (int hat = 0; hat < 2; hat++) {
        struct swap s = { .on = 1, .strength = 100, .dpad_is_hat = hat,
                          .x = { .minimum = -32768, .maximum = 32767 }, .y = { .minimum = -32768, .maximum = 32767 } };
        #define DX (hat ? v[0][ABS_HAT0X] : v[1][BTN_DPAD_RIGHT] - v[1][BTN_DPAD_LEFT])
        #define DY (hat ? v[0][ABS_HAT0Y] : v[1][BTN_DPAD_DOWN] - v[1][BTN_DPAD_UP])
        /* dpad -> stick */
        swap_take(&s, hat ? EV_ABS : EV_KEY, hat ? ABS_HAT0X : BTN_DPAD_LEFT, hat ? -1 : 1);
        swap_flush(&s, rec, 0);
        assert(v[0][ABS_X] == -32768 && v[0][ABS_Y] == 0 && DX == 0 && DY == 0);
        swap_take(&s, hat ? EV_ABS : EV_KEY, hat ? ABS_HAT0X : BTN_DPAD_LEFT, 0);
        /* stick -> dpad, with hysteresis */
        swap_take(&s, EV_ABS, ABS_Y, 20000); swap_flush(&s, rec, 0);
        assert(DY == 1 && v[0][ABS_Y] == 0 && v[0][ABS_X] == 0);
        swap_take(&s, EV_ABS, ABS_Y, 13000); swap_flush(&s, rec, 0); assert(DY == 1);
        swap_take(&s, EV_ABS, ABS_Y, 5000); swap_flush(&s, rec, 0); assert(DY == 0);
        /* passthrough */
        s.on = 0;
        swap_take(&s, EV_ABS, ABS_X, 1234); swap_flush(&s, rec, 0);
        assert(v[0][ABS_X] == 1234 && DX == 0);
        s.strength = 50; s.on = 1;
        swap_take(&s, hat ? EV_ABS : EV_KEY, hat ? ABS_HAT0Y : BTN_DPAD_DOWN, 1); swap_flush(&s, rec, 0);
        assert(v[0][ABS_Y] == 16383);
        swap_take(&s, hat ? EV_ABS : EV_KEY, hat ? ABS_HAT0X : BTN_DPAD_RIGHT, 1); swap_flush(&s, rec, 0);
        assert(v[0][ABS_X] == v[0][ABS_Y] && v[0][ABS_X] > 11000 && v[0][ABS_X] < 12000); /* diagonal */
        for (int i = 0; i < KEY_MAX; i++) v[0][i] = v[1][i] = 0;
    }
    /* L2 as L3, digital and analog */
    struct swap r = { .on = 1, .strength = 100, .dpad_is_hat = 1, .l3_from = BTN_TL2, .trig = {ABS_BRAKE, ABS_GAS},
                      .ta = {{ .maximum = 1023 }, { .maximum = 1023 }},
                      .x = { .minimum = -32768, .maximum = 32767 }, .y = { .minimum = -32768, .maximum = 32767 } };
    swap_take(&r, EV_KEY, BTN_TL2, 1); swap_flush(&r, rec, 0);
    assert(v[1][BTN_THUMBL] == 1 && v[1][BTN_TL2] == 0);
    swap_take(&r, EV_KEY, BTN_TL2, 0); swap_take(&r, EV_ABS, ABS_BRAKE, 900); swap_flush(&r, rec, 0);
    assert(v[1][BTN_THUMBL] == 1 && v[0][ABS_BRAKE] == 0);
    r.on = 0; swap_flush(&r, rec, 0);
    assert(v[1][BTN_THUMBL] == 0 && v[0][ABS_BRAKE] == 900);
    r.on = 1; swap_take(&r, EV_ABS, ABS_BRAKE, 0); swap_take(&r, EV_KEY, BTN_THUMBL, 1); swap_flush(&r, rec, 0);
    assert(v[1][BTN_THUMBL] == 1); /* real L3 still works */
    swap_take(&r, EV_KEY, BTN_THUMBL, 0); swap_take(&r, EV_ABS, ABS_GAS, 1023); swap_flush(&r, rec, 0);
    assert(v[1][BTN_THUMBL] == 0 && v[0][ABS_GAS] == 1023); /* R2 untouched */
    int face[] = {BTN_SOUTH, BTN_EAST, BTN_X, BTN_Y};
    for (int i = 0; i < 4; i++) {
        r.l3_from = face[i];
        swap_take(&r, EV_KEY, face[i], 1); swap_flush(&r, rec, 0);
        assert(v[1][BTN_THUMBL] == 1 && v[1][face[i]] == 0);
        swap_take(&r, EV_KEY, face[i], 0); swap_flush(&r, rec, 0);
        assert(v[1][BTN_THUMBL] == 0);
    }
    puts("all tests passed");
}
