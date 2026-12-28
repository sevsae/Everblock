package io.github.sevsae.everblock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Keeps the server running: Android leaves the app alone while this service shows its notification. */
public final class Server extends Service {
    interface Task {
        void run() throws Exception;
    }

    private static final String CHANNEL = "server";
    private static final int LOG_LINES = 200;
    private static final ArrayDeque<String> log = new ArrayDeque<>();
    private static final Object starting = new Object();
    private static volatile Process process;
    private static volatile boolean paused;

    private volatile boolean wanted;
    private Thread keeper;
    private PowerManager.WakeLock cpu;
    private WifiManager.WifiLock wifi;
    private ScheduledExecutorService updates;

    static boolean isOn(Context c) {
        return c.getSharedPreferences("everblock", MODE_PRIVATE).getBoolean("on", false);
    }

    static void turnOn(Context c) {
        c.getSharedPreferences("everblock", MODE_PRIVATE).edit().putBoolean("on", true).commit();
        paused = false;
        c.startForegroundService(new Intent(c, Server.class));
    }

    static void turnOff(Context c) throws Exception {
        c.getSharedPreferences("everblock", MODE_PRIVATE).edit().putBoolean("on", false).commit();
        pause(c);
        c.stopService(new Intent(c, Server.class));
    }

    /** Does something the running server would get in the way of, then lets it start again. */
    static void whileStopped(Context c, Task task) throws Exception {
        pause(c);
        try {
            task.run();
        } finally {
            resume();
        }
    }

    /** Stops the server cleanly and keeps it down until {@link #resume}. */
    static void pause(Context c) throws Exception {
        paused = true;
        Process running;
        synchronized (starting) {
            running = process;
        }
        for (int i = 0; running != null && running.isAlive(); i++) {
            if (i == 60) {
                running.destroy();
            } else if (i == 90) {
                running.destroyForcibly();
            }
            try {
                Horizon.run(c, "stop");
            } catch (java.io.IOException e) {
                // Still starting up, so it can't be told to stop yet.
            }
            running.waitFor(1, TimeUnit.SECONDS);
        }
    }

    static void resume() {
        paused = false;
    }

    static String log() {
        synchronized (log) {
            return String.join("\n", log);
        }
    }

    private static void say(String line) {
        synchronized (log) {
            log.add(line);
            if (log.size() > LOG_LINES) {
                log.remove();
            }
        }
    }

    @Override
    public void onCreate() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(
                new NotificationChannel(CHANNEL, "Server", NotificationManager.IMPORTANCE_LOW));
        Notification notification = notification(this, "Your Minecraft server is on");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, notification);
        }
        cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "everblock:server");
        cpu.acquire();
        wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "everblock");
        wifi.acquire();
        updates = Executors.newSingleThreadScheduledExecutor();
        updates.scheduleWithFixedDelay(() -> Updater.automatic(this), 1, 12, TimeUnit.HOURS);
    }

    static Notification notification(Context c, String text) {
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, Main.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.icon).setContentTitle("Everblock")
                .setContentText(text).setContentIntent(open).setAutoCancel(true).build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        if (keeper == null) {
            wanted = true;
            keeper = new Thread(this::keep, "keeper");
            keeper.start();
        }
        return START_STICKY;
    }

    private void keep() {
        long wait = 5;
        while (wanted) {
            long started = System.nanoTime();
            try {
                if (!paused) {
                    runOnce();
                    say("Everblock: the server ended.");
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                say("Everblock: " + e.getMessage());
            }
            // A server that keeps failing is tried less and less often, up to every five minutes.
            boolean ranWell = TimeUnit.NANOSECONDS.toMinutes(System.nanoTime() - started) >= 5;
            wait = paused || ranWell ? 5 : Math.min(wait * 2, 300);
            try {
                long left = wait;
                do {
                    Thread.sleep(1000);
                } while (wanted && !paused && --left > 0);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void runOnce() throws Exception {
        if (!"stopped".equals(Horizon.status(this).optString("phase"))) {
            say("Everblock: stopping a server left over from before.");
            Horizon.run(this, "stop");
        }
        Features.apply(this);
        Horizon.locate(this);
        Process started;
        synchronized (starting) {
            if (paused || !wanted) {
                return;
            }
            started = Horizon.start(this, "run");
            process = started;
        }
        try (BufferedReader out = new BufferedReader(
                new InputStreamReader(started.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = out.readLine()) != null; ) {
                say(line);
                if (line.startsWith("Failed to load datapacks")) {
                    withoutBroken(started);
                }
            }
        }
        started.waitFor();
    }

    /** One bad feature keeps the whole server from starting, and its program then waits instead of ending. */
    private void withoutBroken(Process started) throws Exception {
        String problem = Features.undo(this);
        if (problem != null) {
            say("Everblock: " + problem);
            getSystemService(NotificationManager.class).notify(2, notification(this, problem));
            started.destroy();
        }
    }

    @Override
    public void onDestroy() {
        wanted = false;
        if (keeper != null) {
            keeper.interrupt();
        }
        updates.shutdownNow();
        wifi.release();
        cpu.release();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
