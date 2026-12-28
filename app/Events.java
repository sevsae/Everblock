package io.github.sevsae.everblock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the server after the tablet restarts or the app is updated, and hears how an update went. */
public final class Events extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (Updater.RESULT.equals(intent.getAction())) {
            Updater.onResult(c, intent);
        } else if (Server.isOn(c)) {
            Server.turnOn(c);
        }
    }
}
