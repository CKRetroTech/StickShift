package app.stickshift;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/** On-screen messages, and the notification with its swap on/off button. */
public class Events extends BroadcastReceiver {
    private static final String TOGGLE = "app.stickshift.TOGGLE";
    private static final String CHANNEL = "swap";
    private static final int ID = 1;
    static final String PREFS = "events", SHADE = "shade";
    private static final int IMMUTABLE = 0x04000000; /* PendingIntent.FLAG_IMMUTABLE */

    @Override
    public void onReceive(Context context, Intent intent) {
        if (TOGGLE.equals(intent.getAction())) {
            final PendingResult done = goAsync();
            new Thread(new Runnable() {
                public void run() {
                    try { Main.root("kill -ALRM $(pidof stickshift)", true); }
                    catch (Exception ignored) { }
                    done.finish();
                }
            }).start();
            return;
        }
        String state = intent.getStringExtra("state");
        if (state != null) update(context, state);
        String msg = intent.getStringExtra("msg");
        if (msg != null) Toast.makeText(context.getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
    }

    /** state: "swapped", "normal", or anything else to remove the notification. */
    static void update(Context context, String state) {
        if (android.os.Build.VERSION.SDK_INT >= 24)
            android.service.quicksettings.TileService.requestListeningState(context,
                    new android.content.ComponentName(context, SwapTile.class));
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean swapped = state.equals("swapped");
        boolean wanted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SHADE, true);
        if (!wanted || (!swapped && !state.equals("normal"))) { nm.cancel(ID); return; }
        try {
            Notification.Builder b = new Notification.Builder(context);
            /* channels are API 26, newer than the jar this is compiled against */
            Class<?> channel = Class.forName("android.app.NotificationChannel");
            Object c = channel.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL, "Swap control", 2 /* low: no sound */);
            NotificationManager.class.getMethod("createNotificationChannel", channel).invoke(nm, c);
            Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL);

            PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, Main.class), IMMUTABLE);
            PendingIntent flip = PendingIntent.getBroadcast(context, 1,
                    new Intent(context, Events.class).setAction(TOGGLE), IMMUTABLE);
            b.setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(swapped ? "Swap is ON" : "Swap is OFF")
                    .setContentText(swapped ? "DPad & Left Stick are swapped" : "DPad & Left Stick are normal")
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .addAction(R.drawable.ic_stat, swapped ? "Turn swap off" : "Turn swap on", flip);
            nm.notify(ID, b.build());
        } catch (Exception e) {
            android.util.Log.w("StickShift", "notification failed", e);
        }
    }
}
