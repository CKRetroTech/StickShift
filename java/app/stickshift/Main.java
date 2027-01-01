package app.stickshift;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.Window;
import android.widget.Toast;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Starts and stops the native swapper through Retroid's PServerBinder root service. */
public class Main extends Activity {
    private static final String BIN = "/data/local/tmp/stickshift";
    private static final String LOG = "/data/local/tmp/stickshift.log";
    private static final int BG = 0xFF0B0D10, CARD = 0xFF15181E, LINE = 0xFF272C35,
            TEXT = 0xFFF2F4F7, MUTED = 0xFF8B93A1, ACCENT = 0xFF2EE6A6, AMBER = 0xFFFFB020, RED = 0xFFFF5D6C;

    /* one thread: the root service does not cope with overlapping calls */
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView l3Choice, state, hint, primary, strengthValue, readout, details, detailsToggle;
    private View dot;
    private String shown = "";
    private boolean running, active, busy, visible;
    private String error;
    private int strength;

    private final Runnable poll = new Runnable() {
        public void run() {
            if (!visible) return;
            if (!busy) submit(null);
            ui.postDelayed(this, 2000);
        }
    };

    /** Runs a command as root. With wait=true returns its output. */
    static String root(String cmd, boolean wait) throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "PServerBinder");
        if (b == null) throw new Exception("Retroid's root service was not found on this firmware.");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeStringArray(new String[]{cmd, wait ? "1" : "0"});
            if (!b.transact(0, data, reply, 0)) throw new Exception("The root service refused the command.");
            if (!wait) return "";
            byte[] out = reply.createByteArray();
            return out == null ? "" : new String(out, "UTF-8").trim();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static final String STRENGTH = "/data/local/tmp/stickshift.strength";

    private void start() throws Exception {
        root("echo " + strength + " > " + STRENGTH, true);
        root("echo " + L3_CODES[l3Index()] + " > " + L3, true);
        /* the listener from this version logs "state" lines: just wake it */
        if (root("pidof stickshift >/dev/null && cmp -s '" + getApplicationInfo().nativeLibraryDir + "/libstickshift.so' " + BIN
                + " && echo yes", true).equals("yes")) {
            root("kill -USR1 $(pidof stickshift)", true);
            Thread.sleep(1500);
            return;
        }
        String script = "pkill -x duoswap\n"
                + "pkill -x stickshift\n"
                + "sleep 1\n"
                + "cp '" + getApplicationInfo().nativeLibraryDir + "/libstickshift.so' " + BIN + "\n"
                + "chmod 755 " + BIN + "\n"
                + "{ id; " + BIN + " --list; } > " + LOG + " 2>&1\n"
                + "exec " + BIN + " --strength " + strength + " >> " + LOG + " 2>&1\n";
        FileOutputStream f = openFileOutput("start.sh", MODE_PRIVATE);
        f.write(script.getBytes("UTF-8"));
        f.close();
        root("sh '" + getFilesDir() + "/start.sh' >/dev/null 2>&1 &", false);
        Thread.sleep(3000);
    }

    /** action: "start", "stop" or null to just read the state. */
    private void submit(final String action) {
        if (action != null) {
            busy = true;
            error = null;
            show(AMBER, action.equals("start") ? "Starting" : "Stopping", "One moment");
        }
        worker.execute(new Runnable() {
            public void run() {
                String failure = null, pid = "", last = "", log = "";
                try {
                    if ("start".equals(action)) start();
                    if ("stop".equals(action)) { root("kill -USR2 $(pidof stickshift)", true); Thread.sleep(700); }
                    if ("quit".equals(action)) { root("pkill -x stickshift", true); Thread.sleep(700); }
                    pid = root("pidof stickshift", true);
                    last = root("grep -E '^(state |quit)' " + LOG + " 2>/dev/null | tail -n 1", true);
                    log = root("cat " + LOG + " 2>/dev/null | tr '\\n' '|'", true).replace('|', '\n');
                } catch (Exception e) {
                    failure = e.getMessage();
                }
                final String f = failure, l = last, text = log;
                final boolean up = pid.length() > 0;
                ui.post(new Runnable() {
                    public void run() { result(action, f, up, l, text); }
                });
            }
        });
    }

    private void result(String action, String failure, boolean up, String last, String log) {
        if (action != null) busy = false;
        else if (busy) return;
        running = up;
        String shade = up && last.startsWith("state ") ? last.substring(6) : "off";
        if (!shade.equals(shown)) { shown = shade; Events.update(this, shade); }
        active = up && (last.equals("state swapped") || last.equals("state normal"));
        if (failure != null) error = failure;
        else if ("start".equals(action) && !(up && last.startsWith("state ") && !last.equals("state off"))) error = "The swapper did not stay running. Check diagnostics.";
        details.setText(log.length() > 0 ? log : "Nothing logged yet.");
        if (error != null && !active) show(RED, "Not running", error);
        else if (!up) show(MUTED, "Off", "Controls are normal");
        else if (!active) show(MUTED, "Off", "Controls are normal. Select + L3 turns it on.");
        else if (last.equals("state normal")) show(AMBER, "Paused", "On, but not swapping");
        else show(ACCENT, "Swapped", "D-pad and left stick have traded places");
    }

    private void show(int color, String title, String sub) {
        ((GradientDrawable) dot.getBackground()).setColor(color);
        state.setText(title);
        hint.setText(sub);
        primary.setText(active ? "Stop" : "Start");
        primary.setTextColor(active ? TEXT : BG);
        primary.setBackground(button(active ? LINE : ACCENT));
        primary.setAlpha(busy ? 0.5f : 1f);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int fill, int stroke, int strokeDp, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    /* visible focus ring so the app can be driven from the controller */
    private Drawable button(int fill) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, box(fill, TEXT, 3, 14));
        s.addState(new int[]{}, box(fill, fill, 0, 14));
        return s;
    }

    private TextView text(LinearLayout parent, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        parent.addView(t);
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = column();
        c.setPadding(dp(20), dp(18), dp(20), dp(18));
        c.setBackground(box(CARD, LINE, 1, 18));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.bottomMargin = dp(12);
        parent.addView(c, p);
        return c;
    }

    private void shortcut(LinearLayout parent, String keys, String what) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        TextView k = text(row, keys, 13, TEXT, true);
        k.setPadding(dp(10), dp(5), dp(10), dp(5));
        k.setBackground(box(LINE, LINE, 0, 8));
        TextView w = text(row, what, 13, MUTED, false);
        w.setPadding(dp(12), 0, 0, 0);
        parent.addView(row);
    }

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        strength = getPreferences(MODE_PRIVATE).getInt("strength", 100);

        LinearLayout page = column();
        page.setPadding(dp(24), dp(20), dp(24), dp(20));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        scroll.addView(page);
        setContentView(scroll);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(16));
        ImageView icon = new ImageView(this);
        icon.setImageResource(getApplicationInfo().icon);
        header.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView name = text(header, "StickShift", 22, TEXT, true);
        name.setPadding(dp(12), 0, 0, 0);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        TextView about = text(header, "About", 13, TEXT, true);
        about.setPadding(dp(16), dp(8), dp(16), dp(8));
        about.setFocusable(true);
        about.setClickable(true);
        about.setBackground(button(LINE));
        about.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showAbout(); }
        });
        page.addView(header);

        boolean wide = getResources().getConfiguration().screenWidthDp >= 560;
        LinearLayout first = row(page, wide);
        LinearLayout hero = card(first);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(this);
        dot.setBackground(box(MUTED, MUTED, 0, 6));
        line.addView(dot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        state = text(line, "Checking", 30, TEXT, true);
        state.setPadding(dp(12), 0, 0, 0);
        hero.addView(line);
        hint = text(hero, "One moment", 14, MUTED, false);
        hint.setPadding(0, dp(4), 0, dp(20));
        primary = text(hero, "Start", 17, BG, true);
        primary.setGravity(Gravity.CENTER);
        primary.setPadding(0, dp(15), 0, dp(15));
        primary.setFocusable(true);
        primary.setClickable(true);
        primary.setBackground(button(ACCENT));
        primary.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (!busy) submit(active ? "stop" : "start"); }
        });
        primary.requestFocus();
        allowPopups();

        LinearLayout keys = card(first);
        text(keys, "Shortcuts", 15, TEXT, true);
        shortcut(keys, "Select + L3", "Hold 1 s, release: on/off");
        shortcut(keys, "Select + R3", "Hold 1 s: swap on/off");
        notificationSwitch(first.getChildAt(first.getChildCount() - 1));
        pair(first, wide);
        LinearLayout second = row(page, wide);
        LinearLayout remap = card(second);
        text(remap, "L3 while swapped", 15, TEXT, true);
        text(remap, "Pick a button to act as L3. It stops doing its normal job until you turn the swap off.", 12, MUTED, false)
                .setPadding(0, dp(4), 0, dp(12));
        l3Choice = text(remap, l3Label(), 15, TEXT, true);
        l3Choice.setPadding(dp(16), dp(12), dp(16), dp(12));
        l3Choice.setFocusable(true);
        l3Choice.setClickable(true);
        l3Choice.setBackground(button(LINE));
        l3Choice.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chooseL3(); }
        });

        LinearLayout tune = card(second);
        LinearLayout top = new LinearLayout(this);
        TextView label = text(top, "Stick strength", 15, TEXT, true);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        strengthValue = text(top, strength + "%", 15, ACCENT, true);
        tune.addView(top);
        SeekBar bar = new SeekBar(this);
        bar.setMax(16);
        bar.setProgress((strength - 20) / 5);
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        bar.setPadding(dp(10), dp(14), dp(10), dp(8));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int v, boolean user) {
                strength = 20 + v * 5;
                strengthValue.setText(strength + "%");
                getPreferences(MODE_PRIVATE).edit().putInt("strength", strength).apply();
            }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) { saveStrength(); }
        });
        bar.setOnKeyListener(new View.OnKeyListener() {
            public boolean onKey(View v, int code, android.view.KeyEvent e) {
                if (e.getAction() == android.view.KeyEvent.ACTION_UP) saveStrength();
                return false;
            }
        });
        tune.addView(bar);
        text(tune, "Applies instantly.", 12, MUTED, false);
        readout = text(tune, "Stick output now: 0%", 13, TEXT, true);
        readout.setPadding(0, dp(10), 0, 0);
        text(tune, "Hold the D-pad here to test.", 12, MUTED, false);
        pair(second, wide);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(actions);
        detailsToggle = action(actions, "Show diagnostics", CARD, TEXT);
        TextView copy = action(actions, "Copy diagnostics", CARD, TEXT);
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 0, wide ? 1 : 0));
        TextView quit = action(actions, "Quit completely", BG, MUTED);
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyDiagnostics(); }
        });
        quit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (!busy) submit("quit"); }
        });
        details = text(page, "", 11, MUTED, false);
        details.setTypeface(Typeface.MONOSPACE);
        details.setTextIsSelectable(true);
        details.setVisibility(View.GONE);
        detailsToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean open = details.getVisibility() != View.VISIBLE;
                details.setVisibility(open ? View.VISIBLE : View.GONE);
                detailsToggle.setText(open ? "Hide diagnostics" : "Show diagnostics");
            }
        });
    }

    /* last row of the Shortcuts card: the "Swap is ON/OFF" notification in the shade */
    private void notificationSwitch(View card) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        final TextView chip = text(row, "", 13, TEXT, true);
        chip.setPadding(dp(10), dp(5), dp(10), dp(5));
        chip.setFocusable(true);
        chip.setClickable(true);
        chip.setBackground(button(LINE));
        final TextView what = text(row, "", 13, MUTED, false);
        what.setPadding(dp(12), 0, 0, 0);
        final SharedPreferences prefs = getSharedPreferences(Events.PREFS, MODE_PRIVATE);
        final Runnable label = new Runnable() {
            public void run() {
                boolean on = prefs.getBoolean(Events.SHADE, true);
                chip.setText(on ? "Notification: On" : "Notification: Off");
                what.setText(on ? "Tap to hide" : "Tap to show");
            }
        };
        label.run();
        chip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                prefs.edit().putBoolean(Events.SHADE, !prefs.getBoolean(Events.SHADE, true)).apply();
                label.run();
                Events.update(Main.this, shown); /* apply straight away */
            }
        });
        ((LinearLayout) card).addView(row);
    }

    private LinearLayout row(LinearLayout parent, boolean wide) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        parent.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /* two cards side by side, same width and height */
    private void pair(LinearLayout r, boolean wide) {
        if (!wide) return;
        for (int i = 0; i < r.getChildCount(); i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
            p.bottomMargin = dp(12);
            if (i == 0) p.rightMargin = dp(12);
            r.getChildAt(i).setLayoutParams(p);
        }
    }

    private TextView action(LinearLayout parent, String label, int fill, int color) {
        TextView t = text(parent, label, 13, color, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(11), dp(16), dp(11));
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(button(fill));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = dp(10);
        p.bottomMargin = dp(8);
        t.setLayoutParams(p);
        return t;
    }

    private void copyDiagnostics() {
        worker.execute(new Runnable() {
            public void run() {
                String version = "?";
                try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
                catch (PackageManager.NameNotFoundException ignored) { }
                String log;
                try {
                    log = root("cat " + LOG + " 2>/dev/null | tr '\\n' '|'", true).replace('|', '\n');
                } catch (Exception e) {
                    log = "Could not read the log: " + e.getMessage();
                }
                final String report = "StickShift " + version + "\n" + Build.MODEL + ", Android " + Build.VERSION.RELEASE
                        + "\nL3 button: " + L3_NAMES[l3Index()] + ", strength: " + strength + "%"
                        + (error == null ? "" : "\nError: " + error)
                        + "\n\n" + (log.length() > 0 ? log : "Nothing logged yet.");
                ui.post(new Runnable() {
                    public void run() {
                        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                                .setPrimaryClip(ClipData.newPlainText("StickShift diagnostics", report));
                        Toast.makeText(Main.this, "Diagnostics copied", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private static final String CHANNEL = "youtube.com/@ckretrotech";

    private void showAbout() {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout panel = column();
        panel.setPadding(dp(22), dp(28), dp(18), dp(16));
        panel.setBackground(box(0xFF181B28, 0, 0, 28));

        ImageView icon = new ImageView(this);
        icon.setImageResource(getApplicationInfo().icon);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(48), dp(48));
        ip.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(icon, ip);

        TextView title = text(panel, "StickShift", 22, TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, 0);
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) { }
        text(panel, "Version " + version, 13, 0xFF9CA1B5, false).setGravity(Gravity.CENTER);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(10), dp(18), dp(10));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(button(0xFF262B3D));

        TextView play = text(row, "\u25B6", 11, 0xFFFFFFFF, false);
        play.setGravity(Gravity.CENTER);
        play.setBackground(box(0xFFE53935, 0, 0, 14));
        play.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout names = column();
        names.setPadding(dp(16), 0, dp(8), 0);
        text(names, "CyberKewl\u2019s Retro Tech", 15, TEXT, true);
        text(names, CHANNEL, 13, 0xFF9CA1B5, false);
        row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        text(row, "\u203A", 24, 0xFF9CA1B5, false);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + CHANNEL))); }
                catch (ActivityNotFoundException e) { Toast.makeText(Main.this, "No app can open the link", Toast.LENGTH_SHORT).show(); }
            }
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(16);
        rp.rightMargin = dp(4);
        panel.addView(row, rp);

        TextView close = text(panel, "Close", 14, 0xFF10142A, true);
        close.setPadding(dp(20), dp(12), dp(20), dp(12));
        close.setFocusable(true);
        close.setClickable(true);
        close.setBackground(button(0xFF8EA2FF));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.gravity = Gravity.END;
        cp.topMargin = dp(16);
        close.setLayoutParams(cp);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        d.setContentView(scroll);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        d.show();
        int max = getResources().getDisplayMetrics().widthPixels - dp(32);
        d.getWindow().setLayout(Math.min(dp(390), max), -2);
        close.requestFocus();
    }

    private static final String L3 = "/data/local/tmp/stickshift.l3";
    private static final String[] L3_NAMES = {"Off", "L2", "L1", "R1", "R2", "R3", "Start", "A", "B", "X", "Y"};
    /* Linux key codes matching L3_NAMES */
    private static final int[] L3_CODES = {0, 312, 310, 311, 313, 318, 315, 304, 305, 307, 308};

    private int l3Index() {
        int code = getPreferences(MODE_PRIVATE).getInt("l3From", 0);
        for (int i = 0; i < L3_CODES.length; i++) if (L3_CODES[i] == code) return i;
        return 0;
    }

    private String l3Label() { return "Button: " + L3_NAMES[l3Index()] + "  \u25BE"; }

    private void chooseL3() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Button that acts as L3")
                .setSingleChoiceItems(L3_NAMES, l3Index(), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final int code = L3_CODES[which];
                        getPreferences(MODE_PRIVATE).edit().putInt("l3From", code).apply();
                        l3Choice.setText(l3Label());
                        worker.execute(new Runnable() {
                            public void run() {
                                try { root("echo " + code + " > " + L3, true); } catch (Exception ignored) { }
                            }
                        });
                        d.dismiss();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static final String NOTIFY = "android.permission.POST_NOTIFICATIONS";

    /* Android drops toasts from a background app unless it may post notifications. */
    private void allowPopups() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(NOTIFY) == PackageManager.PERMISSION_GRANTED) return;
        worker.execute(new Runnable() {
            public void run() {
                try { root("pm grant " + getPackageName() + " " + NOTIFY, true); } catch (Exception ignored) { }
                ui.post(new Runnable() {
                    public void run() {
                        if (checkSelfPermission(NOTIFY) != PackageManager.PERMISSION_GRANTED)
                            requestPermissions(new String[]{NOTIFY}, 1);
                    }
                });
            }
        });
    }

    private void saveStrength() {
        final int v = strength;
        worker.execute(new Runnable() {
            public void run() {
                try { root("echo " + v + " > " + STRENGTH, true); } catch (Exception ignored) { }
            }
        });
    }

    /* live readout of the left stick as apps receive it */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            double m = Math.hypot(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y));
            readout.setText("Stick output now: " + Math.min(100, Math.round(m * 100)) + "%");
            /* swallow pure stick movement so testing does not move the focus around */
            if (e.getAxisValue(MotionEvent.AXIS_HAT_X) == 0 && e.getAxisValue(MotionEvent.AXIS_HAT_Y) == 0) return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        ui.post(poll);
    }

    @Override
    protected void onPause() {
        visible = false;
        ui.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
