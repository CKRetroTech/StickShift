/* stickshift: swap D-pad and left stick by grabbing the pad and re-emitting it via uinput. Needs root. */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <time.h>
#include <unistd.h>
#include <linux/uinput.h>
#include "swap.h"

#define LBITS (8 * sizeof(long))
#define NLONG(n) ((n) / LBITS + 1)
#define HAS(a, b) ((a[(b) / LBITS] >> ((b) % LBITS)) & 1)

static volatile sig_atomic_t quit, request; /* request: 1 = turn on, -1 = turn off */
static volatile sig_atomic_t toggle;       /* notification button: swap on/off */
static void on_signal(int sig) {
    if (sig == SIGALRM) toggle = 1;
    else if (sig == SIGUSR1) request = 1;
    else if (sig == SIGUSR2) request = -1;
    else quit = 1;
}

static long long now_ms(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000LL + t.tv_nsec / 1000000;
}

/* Score an event node: 0 = not a gamepad. Prefer names containing "Retroid". */
static int score(int fd, const char *want, char *name, int len) {
    unsigned long key[NLONG(KEY_MAX)] = {0}, abs[NLONG(ABS_MAX)] = {0};
    name[0] = 0;
    ioctl(fd, EVIOCGNAME(len), name);
    ioctl(fd, EVIOCGBIT(EV_KEY, sizeof key), key);
    ioctl(fd, EVIOCGBIT(EV_ABS, sizeof abs), abs);
    if (!HAS(key, BTN_SOUTH) || !HAS(abs, ABS_X) || !HAS(abs, ABS_Y)) return 0;
    if (want) return strstr(name, want) ? 3 : 0;
    return strstr(name, "Retroid") ? 2 : 1;
}

static int find_pad(const char *want, int list) {
    DIR *d = opendir("/dev/input");
    if (!d) { printf("cannot open /dev/input: %s\n", strerror(errno)); return -1; }
    struct dirent *e; int best = -1, top = 0;
    while ((e = readdir(d))) {
        if (strncmp(e->d_name, "event", 5)) continue;
        char path[300], name[128];
        snprintf(path, sizeof path, "/dev/input/%s", e->d_name);
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) { if (list) printf("%s: %s\n", path, strerror(errno)); continue; }
        int s = score(fd, want, name, sizeof name);
        if (list) printf("%s: \"%s\"%s\n", path, name, s ? "  [gamepad]" : "");
        if (s > top) { if (best >= 0) close(best); best = fd; top = s; } else close(fd);
    }
    closedir(d);
    return best;
}

/* Build a virtual pad with the same name, ids and capabilities, so mappings carry over. */
static int make_clone(int in, struct swap *s) {
    unsigned long ev[NLONG(EV_MAX)] = {0}, key[NLONG(KEY_MAX)] = {0}, abs[NLONG(ABS_MAX)] = {0};
    unsigned long msc[NLONG(MSC_MAX)] = {0}, prop[NLONG(INPUT_PROP_MAX)] = {0};
    ioctl(in, EVIOCGBIT(0, sizeof ev), ev);
    ioctl(in, EVIOCGBIT(EV_KEY, sizeof key), key);
    ioctl(in, EVIOCGBIT(EV_ABS, sizeof abs), abs);
    ioctl(in, EVIOCGBIT(EV_MSC, sizeof msc), msc);
    ioctl(in, EVIOCGPROP(sizeof prop), prop);
    s->dpad_is_hat = HAS(abs, ABS_HAT0X) && HAS(abs, ABS_HAT0Y);
    if (!s->dpad_is_hat && !HAS(key, BTN_DPAD_UP)) {
        printf("no D-pad found on this device\n"); return -1;
    }
    int out = open("/dev/uinput", O_WRONLY | O_CLOEXEC);
    if (out < 0) { printf("open /dev/uinput: %s\n", strerror(errno)); return -1; }
    int bad = ioctl(out, UI_SET_EVBIT, EV_KEY) | ioctl(out, UI_SET_EVBIT, EV_ABS);
    for (int i = 0; i < KEY_MAX; i++) if (HAS(key, i)) bad |= ioctl(out, UI_SET_KEYBIT, i);
    if (HAS(ev, EV_MSC)) {
        ioctl(out, UI_SET_EVBIT, EV_MSC);
        for (int i = 0; i < MSC_MAX; i++) if (HAS(msc, i)) ioctl(out, UI_SET_MSCBIT, i);
    }
    for (int i = 0; i < INPUT_PROP_MAX; i++) if (HAS(prop, i)) ioctl(out, UI_SET_PROPBIT, i);
    for (int i = 0; i < ABS_MAX; i++) {
        if (!HAS(abs, i)) continue;
        struct uinput_abs_setup a = { .code = i };
        if (ioctl(in, EVIOCGABS(i), &a.absinfo)) { bad = -1; break; }
        bad |= ioctl(out, UI_SET_ABSBIT, i) | ioctl(out, UI_ABS_SETUP, &a);
        if (i == ABS_X) { s->x = a.absinfo; s->sx = a.absinfo.value; }
        if (i == ABS_Y) { s->y = a.absinfo; s->sy = a.absinfo.value; }
    }
    /* which axes are L2/R2 differs between pad layouts */
    int l = 0, r = 0;
    if (HAS(abs, ABS_BRAKE) && HAS(abs, ABS_GAS)) { l = ABS_BRAKE; r = ABS_GAS; }
    else if (HAS(abs, ABS_HAT2X) && HAS(abs, ABS_HAT2Y)) { l = ABS_HAT2Y; r = ABS_HAT2X; }
    else if (HAS(abs, ABS_RX) && HAS(abs, ABS_Z) && HAS(abs, ABS_RZ)) { l = ABS_Z; r = ABS_RZ; }
    s->trig[0] = l; s->trig[1] = r;
    for (int t = 0; t < 2; t++)
        if (s->trig[t] && !ioctl(in, EVIOCGABS(s->trig[t]), &s->ta[t])) s->tv[t] = s->ta[t].value;
    printf("trigger axes: L2=%d R2=%d\n", l, r);
    struct uinput_setup u = {0};
    ioctl(in, EVIOCGID, &u.id);
    ioctl(in, EVIOCGNAME(sizeof u.name - 1), u.name);
    bad |= ioctl(out, UI_DEV_SETUP, &u);
    if (bad || ioctl(out, UI_DEV_CREATE)) {
        printf("uinput setup failed: %s\n", strerror(errno)); close(out); return -1;
    }
    return out;
}

static void emit(void *ctx, int type, int code, int value) {
    struct input_event e = { .type = type, .code = code, .value = value };
    if (write(*(int *)ctx, &e, sizeof e) != sizeof e) quit = 1;
}

#define STRENGTH_FILE "/data/local/tmp/stickshift.strength"

/* Ask the app to show a toast. */
static void notify(const char *state, const char *msg) {
    if (fork() == 0) {
        signal(SIGCHLD, SIG_DFL);
        int null = open("/dev/null", O_RDWR);
        dup2(null, 0); dup2(null, 1); dup2(null, 2);
        execl("/system/bin/cmd", "cmd", "activity", "broadcast", "--user", "0",
              "--receiver-foreground", "-n", "app.stickshift/.Events", "--es", "state", state, "--es", "msg", msg, (char *)NULL);
        _exit(127);
    }
}

#define L3_FILE "/data/local/tmp/stickshift.l3"

static int read_l3(int fallback) {
    FILE *f = fopen(L3_FILE, "r");
    int v = fallback;
    if (!f) return fallback;
    if (fscanf(f, "%d", &v) != 1) v = fallback;
    fclose(f);
    return v;
}

static int clamp(int v) { return v < 20 ? 20 : v > 100 ? 100 : v; }

static int read_strength(int fallback) {
    FILE *f = fopen(STRENGTH_FILE, "r");
    int v = fallback;
    if (!f) return fallback;
    if (fscanf(f, "%d", &v) != 1) v = fallback;
    fclose(f);
    return clamp(v);
}

/* Grabbing or releasing with a button held would leave it stuck, so wait for this. */
static int all_released(int fd) {
    unsigned long key[NLONG(KEY_MAX)] = {0};
    if (ioctl(fd, EVIOCGKEY(sizeof key), key) < 0) return 1;
    for (size_t i = 0; i < NLONG(KEY_MAX); i++) if (key[i]) return 0;
    return 1;
}

static void sync_out(struct swap *s, int *out) {
    swap_flush(s, emit, out);
    emit(out, EV_SYN, SYN_REPORT, 0);
}

static int activate(int in, int *out, struct swap *s) {
    int strength = s->strength, l3_from = s->l3_from;
    memset(s, 0, sizeof *s);
    s->on = 1;
    s->strength = strength;
    s->l3_from = l3_from;
    *out = make_clone(in, s);
    if (*out < 0) return -1;
    usleep(500000); /* let Android register the new pad */
    if (ioctl(in, EVIOCGRAB, 1)) {
        printf("grab failed: %s (another remapper running?)\n", strerror(errno));
        close(*out); *out = -1;
        return -1;
    }
    sync_out(s, out);
    printf("state swapped\n");
    return 0;
}

static void deactivate(int in, int *out) {
    if (*out < 0) return;
    if (in >= 0) ioctl(in, EVIOCGRAB, 0);
    ioctl(*out, UI_DEV_DESTROY);
    close(*out);
    *out = -1;
    printf("state off\n");
}

int main(int argc, char **argv) {
    const char *want = NULL;
    struct swap s = { .strength = 100 };
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--list")) { int fd = find_pad(NULL, 1); if (fd >= 0) close(fd); return 0; }
        else if (!strcmp(argv[i], "--device") && i + 1 < argc) want = argv[++i];
        else if (!strcmp(argv[i], "--strength") && i + 1 < argc) s.strength = clamp(atoi(argv[++i]));
    }
    setvbuf(stdout, NULL, _IOLBF, 0);
    signal(SIGTERM, on_signal); signal(SIGINT, on_signal); signal(SIGHUP, SIG_IGN);
    signal(SIGUSR1, on_signal); signal(SIGUSR2, on_signal); signal(SIGCHLD, SIG_IGN);
    signal(SIGALRM, on_signal);

    int in = find_pad(want, 0), out = -1;
    if (in < 0) { printf("no gamepad found\n"); return 2; }
    request = 1;
    s.l3_from = read_l3(0);

    /* pending: what to do once every button is up. 1 = on, -1 = off */
    int pending = 0, select = 0, l3 = 0, r3 = 0;
    long long power_at = 0, swap_at = 0, check_at = 0;
    while (!quit) {
        if (in < 0) { /* controller vanished, e.g. across sleep */
            sleep(2);
            in = find_pad(want, 0);
            continue;
        }
        if (request) { pending = request; request = 0; }
        if (pending && all_released(in)) {
            if (pending > 0 && out < 0) {
                if (activate(in, &out, &s)) notify("off", "StickShift could not start");
                else notify("swapped", "StickShift on: DPad & Left Stick are swapped");
            }
            else if (pending < 0 && out >= 0) { deactivate(in, &out); notify("off", "StickShift off"); }
            pending = 0;
        }
        struct pollfd p = { .fd = in, .events = POLLIN };
        int n = poll(&p, 1, 100);
        if (n < 0 && errno != EINTR) break;
        if (n > 0) {
            struct input_event e;
            if (read(in, &e, sizeof e) != sizeof e) {
                if (errno == EINTR) continue;
                printf("controller lost: %s\n", strerror(errno));
                if (out >= 0) { deactivate(-1, &out); notify("off", "StickShift off: controller lost"); }
                close(in); in = -1;
                select = l3 = r3 = pending = 0;
                continue;
            }
            if (e.type == EV_KEY) {
                if (e.code == BTN_SELECT) select = !!e.value;
                if (e.code == BTN_THUMBL) l3 = !!e.value;
                if (e.code == BTN_THUMBR) r3 = !!e.value;
            }
            if (out >= 0 && !swap_take(&s, e.type, e.code, e.value)) {
                if (e.type == EV_SYN) swap_flush(&s, emit, &out);
                emit(&out, e.type, e.code, e.value);
            }
        }
        long long t = now_ms();
        /* hold Select+L3 1s: StickShift on/off */
        if (!(select && l3)) power_at = 0;
        else if (!power_at) power_at = t + 1000;
        else if (power_at > 0 && t >= power_at) { pending = out < 0 ? 1 : -1; power_at = -1; }
        /* hold Select+R3 1s: swap on/off */
        if (!(select && r3) || out < 0) swap_at = 0;
        else if (!swap_at) swap_at = t + 1000;
        else if (swap_at > 0 && t >= swap_at) {
            swap_at = -1;
            toggle = 1;
        }
        if (toggle) {
            toggle = 0;
            if (out >= 0) {
                s.on = !s.on;
                sync_out(&s, &out);
                printf("state %s\n", s.on ? "swapped" : "normal");
                notify(s.on ? "swapped" : "normal",
                       s.on ? "DPad & Left Stick are swapped (ON)" : "DPad & Left Stick functionality are restored (OFF)");
            }
        }
        if (t >= check_at) { /* strength slider applies live */
            check_at = t + 300;
            int b = read_l3(s.l3_from);
            if (b != s.l3_from) {
                s.l3_from = b;
                if (out >= 0) sync_out(&s, &out);
                printf("l3 from %d\n", b);
            }
            int v = read_strength(s.strength);
            if (v != s.strength) {
                s.strength = v;
                if (out >= 0) sync_out(&s, &out);
                printf("strength %d%%\n", v);
            }
        }
    }
    if (out >= 0) { deactivate(in, &out); notify("off", "StickShift off"); }
    printf("quit\n");
    return 0;
}
