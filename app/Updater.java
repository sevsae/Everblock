package io.github.sevsae.everblock;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Scanner;

/** Updates the app from its GitHub releases. Android only accepts one signed with the same key. */
final class Updater {
    static final String RESULT = "io.github.sevsae.everblock.UPDATE_RESULT";
    private static final String RELEASE = "https://github.com/sevsae/Everblock/releases/latest/download/";

    /** From the service: only when nobody is playing, and only if Android won't ask anything. */
    static void automatic(Context c) {
        try {
            if (c.getPackageManager().canRequestPackageInstalls() && Build.VERSION.SDK_INT >= 31
                    && Horizon.players(Horizon.status(c)) == 0) {
                update(c, false);
            }
        } catch (Exception e) {
            Log.w("Everblock", "update check", e);
        }
    }

    /** Returns what to tell the owner, or null when an update is being installed. */
    static String update(Context c, boolean owner) throws Exception {
        String[] latest;
        try (InputStream in = open(RELEASE + "latest.txt");
                Scanner words = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
            latest = words.next().trim().split("\\s+");
        }
        long installed = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        if (Long.parseLong(latest[0]) <= installed) {
            return "You have the newest version.";
        }
        String minecraft = Versions.current(c);
        if (!Arrays.asList(latest).subList(1, latest.length).contains(minecraft)) {
            String why = "The newest Everblock no longer runs Minecraft " + minecraft
                    + ". Switch to another version first.";
            if (!owner) {
                c.getSystemService(NotificationManager.class).notify(2, Server.notification(c, why));
            }
            return why;
        }
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = open(RELEASE + "Everblock.apk"); OutputStream out = session.openWrite("apk", 0, -1)) {
                Horizon.copy(in, out, n -> { });
                session.fsync(out);
            }
            // Installing ends the app and everything it runs, so the world is saved and closed first.
            if (Server.isOn(c)) {
                Horizon.run(c, "backup");
            }
            Server.pause(c);
            Intent result = new Intent(RESULT).setClass(c, Events.class).putExtra("owner", owner);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(c, id, result, flags).getIntentSender());
            return null;
        } catch (Exception e) {
            installer.abandonSession(id);
            Server.resume();
            throw e;
        }
    }

    static void onResult(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && intent.getBooleanExtra("owner", false)) {
            Intent ask = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            c.getPackageManager().getPackageInstaller()
                    .abandonSession(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0));
            c.getSystemService(NotificationManager.class).notify(2,
                    Server.notification(c, "An update is ready. Open Everblock and tap Check for updates."));
        }
        // Not installed: on success the app is replaced and Events starts the server again.
        Server.resume();
    }

    static InputStream open(String link) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(link).openConnection();
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        if (connection.getResponseCode() != 200) {
            throw new IOException(connection.getURL().getHost() + " answered " + connection.getResponseCode() + ".");
        }
        return connection.getInputStream();
    }
}
