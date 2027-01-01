package app.stickshift;

import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings button: flips the swap, like Select + R3. */
public class SwapTile extends TileService {
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() { run(false); }

    @Override
    public void onClick() { run(true); }

    private void run(final boolean tapped) {
        new Thread(new Runnable() {
            public void run() {
                String state = state();
                if (tapped) {
                    try {
                        if (state.equals("swapped") || state.equals("normal")) Main.root("kill -ALRM $(pidof stickshift)", true);
                        else if (state.equals("off")) Main.root("kill -USR1 $(pidof stickshift)", true);
                        else { openApp(); return; }
                        Thread.sleep(900);
                    } catch (Exception e) {
                        openApp();
                        return;
                    }
                    state = state();
                }
                show(state);
            }
        }).start();
    }

    /** "swapped", "normal", "off", or "stopped" if this version's background process is not running. */
    private String state() {
        try {
            String bin = getApplicationInfo().nativeLibraryDir + "/libstickshift.so";
            if (!Main.root("pidof stickshift >/dev/null && cmp -s '" + bin + "' /data/local/tmp/stickshift && echo yes", true).equals("yes"))
                return "stopped";
            String last = Main.root("grep -E '^(state |quit)' /data/local/tmp/stickshift.log | tail -n 1", true);
            return last.startsWith("state ") ? last.substring(6) : "off";
        } catch (Exception e) {
            return "stopped";
        }
    }

    private void openApp() {
        ui.post(new Runnable() {
            public void run() {
                startActivityAndCollapse(new Intent(SwapTile.this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        });
    }

    private void show(final String state) {
        ui.post(new Runnable() {
            public void run() {
                Tile t = getQsTile();
                if (t == null) return;
                String sub = state.equals("swapped") ? "Swapped" : state.equals("normal") ? "Normal"
                        : state.equals("off") ? "Off" : "Tap to open";
                t.setLabel("D-pad swap");
                if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(sub);
                t.setState(state.equals("swapped") ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
                t.updateTile();
            }
        });
    }
}
