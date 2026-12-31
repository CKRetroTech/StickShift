/* Pure D-pad <-> left stick translation, no I/O, so it can be tested on a PC. */
#include <linux/input.h>

/* buttons that can be told to act as L3 while swapped */
#define NREMAP 10
static const int remap_keys[NREMAP] = {BTN_TL, BTN_TR, BTN_TL2, BTN_TR2, BTN_THUMBR, BTN_START,
                                       BTN_SOUTH, BTN_EAST, BTN_X, BTN_Y};

struct swap {
    int on;                     /* 1 = swapped, 0 = passthrough */
    int strength;               /* 20..100, output stick deflection */
    struct input_absinfo x, y;  /* left stick calibration */
    int dpad_is_hat;            /* 1 = HAT0X/Y, 0 = BTN_DPAD_* */
    int sx, sy;                 /* physical stick, raw */
    int hx, hy;                 /* physical hat, -1/0/1 */
    int up, down, left, right;  /* physical dpad buttons */
    int ox, oy;                 /* stick-as-dpad direction, -1/0/1 */
    int l3_from;                /* key code acting as L3, 0 = none */
    int key[NREMAP], thumbl;    /* physical button states */
    int trig[2];                /* L2/R2 analog axis code, 0 = none */
    struct input_absinfo ta[2];
    int tv[2], tp[2];           /* trigger raw value, pressed */
};

typedef void (*emit_fn)(void *ctx, int type, int code, int value);

static int centre(const struct input_absinfo *a) { return a->minimum + (a->maximum - a->minimum + 1) / 2; }

/* press at 50% of travel, release below 35%, so it does not chatter */
static int digital(int raw, const struct input_absinfo *a, int prev) {
    int c = centre(a), half = (a->maximum - a->minimum) / 2, d = raw - c;
    int on = half / 2, off = half * 35 / 100;
    if (d > on) return 1;
    if (d < -on) return -1;
    if (prev == 1 && d > off) return 1;
    if (prev == -1 && d < -off) return -1;
    return 0;
}

static int analog(int dir, const struct input_absinfo *a, int strength) {
    int c = centre(a);
    if (dir > 0) return c + (a->maximum - c) * strength / 100;
    if (dir < 0) return c - (c - a->minimum) * strength / 100;
    return c;
}

/* Apply the L3 remap: the chosen button reads as released and presses L3 instead. */
static void flush_l3(struct swap *s, emit_fn emit, void *ctx) {
    int from = s->on ? s->l3_from : 0, l3 = s->thumbl;
    for (int t = 0; t < 2; t++) {
        if (!s->trig[t]) continue;
        const struct input_absinfo *a = &s->ta[t];
        int travel = s->tv[t] - a->minimum, range = a->maximum - a->minimum;
        s->tp[t] = travel > range / 2 || (s->tp[t] && travel > range * 35 / 100);
        int mine = from == (t ? BTN_TR2 : BTN_TL2);
        if (mine && s->tp[t]) l3 = 1;
        emit(ctx, EV_ABS, s->trig[t], mine ? a->minimum : s->tv[t]);
    }
    for (int i = 0; i < NREMAP; i++) {
        int mine = from == remap_keys[i];
        if (mine && s->key[i]) l3 = 1;
        emit(ctx, EV_KEY, remap_keys[i], mine ? 0 : s->key[i]);
    }
    emit(ctx, EV_KEY, BTN_THUMBL, l3);
}

/* Write the full left stick + dpad state. The kernel drops unchanged values. */
static void swap_flush(struct swap *s, emit_fn emit, void *ctx) {
    int px = s->dpad_is_hat ? s->hx : s->right - s->left;
    int py = s->dpad_is_hat ? s->hy : s->down - s->up;
    int ax = s->sx, ay = s->sy, dx = px, dy = py;
    s->ox = digital(s->sx, &s->x, s->ox);
    s->oy = digital(s->sy, &s->y, s->oy);
    if (s->on) {
        int k = px && py ? s->strength * 707 / 1000 : s->strength;
        ax = analog(px, &s->x, k);
        ay = analog(py, &s->y, k);
        dx = s->ox;
        dy = s->oy;
    }
    flush_l3(s, emit, ctx);
    emit(ctx, EV_ABS, ABS_X, ax);
    emit(ctx, EV_ABS, ABS_Y, ay);
    if (s->dpad_is_hat) {
        emit(ctx, EV_ABS, ABS_HAT0X, dx);
        emit(ctx, EV_ABS, ABS_HAT0Y, dy);
    } else {
        emit(ctx, EV_KEY, BTN_DPAD_LEFT, dx < 0);
        emit(ctx, EV_KEY, BTN_DPAD_RIGHT, dx > 0);
        emit(ctx, EV_KEY, BTN_DPAD_UP, dy < 0);
        emit(ctx, EV_KEY, BTN_DPAD_DOWN, dy > 0);
    }
}

/* Returns 1 if the event belongs to the stick or dpad and was absorbed. */
static int swap_take(struct swap *s, int type, int code, int value) {
    if (type == EV_KEY) {
        if (code == BTN_THUMBL) { s->thumbl = !!value; return 1; }
        for (int i = 0; i < NREMAP; i++)
            if (code == remap_keys[i]) { s->key[i] = !!value; return 1; }
    }
    if (type == EV_ABS)
        for (int t = 0; t < 2; t++)
            if (s->trig[t] && code == s->trig[t]) { s->tv[t] = value; return 1; }
    if (type == EV_ABS) {
        if (code == ABS_X) { s->sx = value; return 1; }
        if (code == ABS_Y) { s->sy = value; return 1; }
        if (s->dpad_is_hat && code == ABS_HAT0X) { s->hx = value; return 1; }
        if (s->dpad_is_hat && code == ABS_HAT0Y) { s->hy = value; return 1; }
    } else if (type == EV_KEY && !s->dpad_is_hat) {
        if (code == BTN_DPAD_UP) { s->up = !!value; return 1; }
        if (code == BTN_DPAD_DOWN) { s->down = !!value; return 1; }
        if (code == BTN_DPAD_LEFT) { s->left = !!value; return 1; }
        if (code == BTN_DPAD_RIGHT) { s->right = !!value; return 1; }
    }
    return 0;
}
