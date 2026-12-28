package io.github.sevsae.everblock;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** The app's one screen: first the two setup steps, then the server's controls. */
public final class Main extends Activity {
    private static final int BACKGROUND = Color.rgb(20, 24, 22);
    private static final int TEXT = Color.rgb(232, 238, 233);
    private static final int QUIET = Color.rgb(158, 171, 162);
    private static final int GREEN = Color.rgb(127, 208, 105);
    private static final int GREY = Color.rgb(48, 57, 52);
    private static final int CHOOSE_GAME_FILES = 1;
    private static final int SAVE_BACKUP = 2;
    private static final int CHOOSE_BACKUP = 3;

    /** One at a time, also when the screen is opened again: these commands change the same server. */
    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private static volatile boolean busy;

    private final Handler screen = new Handler(Looper.getMainLooper());
    private final ExecutorService watching = Executors.newSingleThreadExecutor();
    private LinearLayout page;
    private TextView status;
    private TextView address;
    private TextView log;
    private boolean visible;
    /** What was typed during setup, kept when the page is drawn again. */
    private EditText names;
    private Switch offline;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFitsSystemWindows(true);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(24), dp(24), dp(24), dp(40));
        scroll.addView(page);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 0);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        if (!busy) {
            show();
        }
        watch();
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        screen.removeCallbacksAndMessages(null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        watching.shutdownNow();
    }

    private void show() {
        page.removeAllViews();
        text("Everblock", 30, TEXT).setTypeface(Typeface.DEFAULT_BOLD);
        status = text("", 18, GREEN);
        address = null;
        log = null;
        if (Horizon.isSetUp(this)) {
            showControls();
        } else {
            showSetup();
        }
    }

    private void showSetup() {
        status.setText("Two steps and your server is ready.");
        boolean ready = Horizon.hasGameFiles(this);
        heading("1. Game files");
        text(ready ? "Game files are in place."
                : "Choose the everblock-game-files file you made on your PC.", 16, QUIET);
        button(ready ? "Choose another file" : "Choose the file", !ready, v -> pick(CHOOSE_GAME_FILES, "*/*"));

        heading("2. Your server");
        String typed = names == null ? "" : names.getText().toString();
        boolean letOffline = offline == null || offline.isChecked();
        names = field("Minecraft names that may join, yours first");
        names.setText(typed);
        offline = newSwitch("Allow offline players", letOffline);
        page.addView(offline);
        text("Lets people join without a Minecraft account. Nobody's name is checked then, so only share the "
                + "server with people you trust.", 14, QUIET);
        CheckBox eula = new CheckBox(this);
        eula.setText("I agree to the Minecraft EULA");
        eula.setTextColor(TEXT);
        eula.setTextSize(16);
        eula.setMinHeight(dp(52));
        eula.setButtonTintList(ColorStateList.valueOf(GREEN));
        page.addView(eula);
        button("Read the EULA", false, v -> open("https://aka.ms/MinecraftEULA"));
        button("Create server", true, v -> {
            List<String> players = new ArrayList<>();
            for (String name : names.getText().toString().split("[,\\s]+")) {
                if (!name.isEmpty()) {
                    players.add(name);
                }
            }
            boolean withOffline = offline.isChecked();
            if (!Horizon.hasGameFiles(this)) {
                tell("Choose the game files first.");
            } else if (players.isEmpty() || !players.stream().allMatch(Main::isName)) {
                tell("Type at least your own Minecraft name. Names have 3 to 16 letters, digits or _.");
            } else if (!eula.isChecked()) {
                tell("A server can only run if you agree to the Minecraft EULA.");
            } else {
                run("Creating the server…", () -> {
                    Horizon.setUp(this, players, withOffline);
                    Server.turnOn(this);
                    return null;
                });
            }
        });
    }

    private void showControls() {
        address = text("", 16, QUIET);
        address.setTextIsSelectable(true);
        boolean on = Server.isOn(this);
        button(on ? "Stop server" : "Start server", !on, v -> run(on ? "Stopping…" : "Starting…", () -> {
            if (on) {
                Server.turnOff(this);
            } else {
                Server.turnOn(this);
            }
            return null;
        }));
        button("Open control panel", false, v -> run("Opening the panel…", () -> {
            Matcher link = Pattern.compile("http://\\S+").matcher(Horizon.run(this, "panel"));
            if (!link.find()) {
                return "The panel isn't ready yet. Try again when the server is running.";
            }
            runOnUiThread(() -> open(link.group()));
            return null;
        }));
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) {
            text("Android may stop the server to save battery.", 16, QUIET);
            button("Let it run all the time", true, v -> startActivity(new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        }

        heading("Players");
        EditText name = field("Minecraft name");
        button("Let this player join", false, v -> {
            String player = name.getText().toString().trim();
            if (isName(player)) {
                run("Adding " + player + "…", () -> Horizon.run(this, "whitelist", "add", player));
            } else {
                tell("Names have 3 to 16 letters, digits or _.");
            }
        });
        LinearLayout switches = new LinearLayout(this);
        switches.setOrientation(LinearLayout.VERTICAL);
        page.addView(switches);
        loadSwitches(switches);

        heading("Backups and updates");
        text("The world is backed up inside the app. Save a copy elsewhere now and then.", 14, QUIET);
        button("Save a backup", false, v -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE,
                        "everblock-" + new SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(new Date()) + ".zip"),
                SAVE_BACKUP));
        button("Go back to a backup", false, v -> pick(CHOOSE_BACKUP, "application/zip"));
        button("Check for updates", false, v -> {
            if (getPackageManager().canRequestPackageInstalls()) {
                run("Checking for updates…", () -> Updater.update(this, true));
            } else {
                ask("Allow Everblock to update itself? Android opens the setting for it. Come back here afterwards.",
                        () -> startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()))));
            }
        });
        button("Replace the game files", false, v -> pick(CHOOSE_GAME_FILES, "*/*"));

        heading("Server log");
        log = text("", 12, QUIET);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
    }

    private void loadSwitches(LinearLayout into) {
        watching.execute(() -> {
            try {
                boolean offlineNow = !Horizon.setting(this, "server", "online_mode");
                boolean listedNow = Horizon.setting(this, "server", "whitelist");
                runOnUiThread(() -> {
                    into.addView(offlineSwitch(offlineNow));
                    into.addView(listedSwitch(listedNow, offlineNow));
                });
            } catch (Exception e) {
                runOnUiThread(() -> tell(e.getMessage()));
            }
        });
    }

    private Switch offlineSwitch(boolean now) {
        Switch view = newSwitch("Allow offline players", now);
        view.setOnClickListener(v -> {
            view.setChecked(now);
            ask((now ? "Only players with a Minecraft account can join then."
                    : "Players you added can then join without a Minecraft account. Names aren't checked.")
                    + "\n\nMinecraft sees everyone as a new player after this change, so they start with an empty "
                    + "inventory. Changing it back brings the old ones back. The server restarts.",
                    () -> run("Changing who can join…", () -> {
                        List<String> refused = new ArrayList<>();
                        Server.whileStopped(this, () -> refused.addAll(Horizon.setOffline(this, !now)));
                        return refused.isEmpty() ? null
                                : "These players couldn't be added again: " + String.join(", ", refused);
                    }));
        });
        return view;
    }

    private Switch listedSwitch(boolean now, boolean offlineNow) {
        Switch view = newSwitch("Only players I added", now);
        view.setOnClickListener(v -> {
            view.setChecked(now);
            Runnable change = () -> run("Changing who can join…", () -> {
                Horizon.run(this, "whitelist", now ? "off" : "on");
                return null;
            });
            if (now) {
                ask("Anyone who can reach the server can then join"
                        + (offlineNow ? ", under any name, also yours with your operator rights." : "."), change);
            } else {
                change.run();
            }
        });
        return view;
    }

    /** Shows the server's state while the screen is open. */
    private void watch() {
        if (!visible) {
            return;
        }
        if (address != null && !busy) {
            watching.execute(() -> {
                String state;
                try {
                    state = describe(Horizon.status(this));
                } catch (Exception e) {
                    state = "Starting…";
                }
                String line = state;
                String join = addresses();
                String output = Server.log();
                runOnUiThread(() -> {
                    if (address != null && !busy) {
                        status.setText(line);
                        address.setText(join);
                        if (!log.hasSelection()) {
                            log.setText(output);
                        }
                    }
                });
            });
        }
        screen.postDelayed(this::watch, 4000);
    }

    private String describe(JSONObject status) {
        if ("running".equals(status.optString("phase"))) {
            int players = Horizon.players(status);
            return "Running, " + (players == 1 ? "1 player" : players + " players") + " online";
        }
        return Server.isOn(this) ? "Starting…" : "Stopped";
    }

    private static String addresses() {
        String tailscale = null;
        String home = null;
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress ip : Collections.list(network.getInetAddresses())) {
                    byte[] b = ip.getAddress();
                    // Tailscale's own range is 100.64.0.0/10.
                    if (ip instanceof Inet4Address && b[0] == 100 && (b[1] & 0xC0) == 64) {
                        tailscale = ip.getHostAddress();
                    } else if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) {
                        home = ip.getHostAddress();
                    }
                }
            }
        } catch (java.net.SocketException e) {
            // No network: both stay unknown.
        }
        return (tailscale == null ? "Tailscale is off. Open the Tailscale app and connect."
                : "Join from anywhere: " + tailscale) + (home == null ? "" : "\nJoin on this Wi-Fi: " + home);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri file = data.getData();
        if (request == CHOOSE_GAME_FILES) {
            run("Unpacking the game files…", () -> {
                Server.whileStopped(this, () -> {
                    try (InputStream in = getContentResolver().openInputStream(file)) {
                        long[] shown = {0};
                        Horizon.importGameFiles(this, in, bytes -> {
                            long megabytes = bytes >> 20;
                            if (megabytes >= shown[0] + 10) {
                                shown[0] = megabytes;
                                runOnUiThread(() -> status.setText("Unpacking the game files… " + megabytes + " MB"));
                            }
                        });
                    }
                });
                return null;
            });
        } else if (request == SAVE_BACKUP) {
            run("Saving a backup…", () -> {
                Horizon.run(this, "backup");
                try (OutputStream out = getContentResolver().openOutputStream(file)) {
                    Files.copy(Horizon.newestBackup(this).toPath(), out);
                }
                return "Backup saved.";
            });
        } else if (request == CHOOSE_BACKUP) {
            ask("Go back to the world in this backup? The world you have now is kept as a backup too.",
                    () -> run("Putting the backup in place…", () -> {
                        File folder = new File(Horizon.home(this), "backups");
                        folder.mkdirs();
                        File copy = new File(folder, "chosen-" + System.currentTimeMillis() + ".zip");
                        try (InputStream in = getContentResolver().openInputStream(file)) {
                            Files.copy(in, copy.toPath());
                        }
                        Server.whileStopped(this, () -> Horizon.run(this, "restore", copy.getName(), "--yes"));
                        return "The backup is in place.";
                    }));
        }
    }

    private interface Job {
        /** What to tell the owner afterwards, or null. */
        String run() throws Exception;
    }

    private void run(String doing, Job job) {
        if (busy) {
            tell("Something is still being done. Try again in a moment.");
            return;
        }
        busy = true;
        status.setText(doing);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        work.execute(() -> {
            String said;
            try {
                said = job.run();
            } catch (Exception e) {
                said = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            busy = false;
            String message = said;
            runOnUiThread(() -> {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isDestroyed()) {
                    return;
                }
                show();
                if (message != null) {
                    tell(message);
                }
            });
        });
    }

    private static boolean isName(String name) {
        return name.matches("[A-Za-z0-9_]{3,16}");
    }

    private void pick(int request, String type) {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(type), request);
    }

    private void open(String link) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
    }

    private void tell(String message) {
        if (!isFinishing()) {
            new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show();
        }
    }

    private void ask(String question, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(question).setNegativeButton("Cancel", null)
                .setPositiveButton("Continue", (dialog, which) -> yes.run()).show();
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private TextView text(String words, int size, int color) {
        TextView view = new TextView(this);
        view.setText(words);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(4), 0, dp(4));
        page.addView(view);
        return view;
    }

    private void heading(String words) {
        TextView view = text(words, 20, TEXT);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(28), 0, dp(4));
        view.setAccessibilityHeading(true);
    }

    private void button(String words, boolean main, View.OnClickListener action) {
        Button view = new Button(this);
        view.setText(words);
        view.setAllCaps(false);
        view.setTextSize(16);
        view.setTextColor(main ? BACKGROUND : TEXT);
        view.setBackgroundTintList(ColorStateList.valueOf(main ? GREEN : GREY));
        view.setMinWidth(dp(240));
        view.setMinHeight(dp(52));
        view.setOnClickListener(action);
        page.addView(view, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private EditText field(String hint) {
        EditText view = new EditText(this);
        view.setHint(hint);
        view.setHintTextColor(QUIET);
        view.setTextColor(TEXT);
        view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        view.setBackgroundTintList(ColorStateList.valueOf(GREEN));
        page.addView(view);
        return view;
    }

    private Switch newSwitch(String words, boolean on) {
        Switch view = new Switch(this);
        view.setText(words);
        view.setTextSize(16);
        view.setTextColor(TEXT);
        view.setMinHeight(dp(52));
        view.setChecked(on);
        return view;
    }
}
