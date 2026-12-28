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
import android.widget.RadioButton;
import android.widget.RadioGroup;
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
import org.json.JSONException;
import org.json.JSONObject;

/** The app's one screen: first the setup, then the server's controls. */
public final class Main extends Activity {
    private static final int BACKGROUND = Color.rgb(20, 24, 22);
    private static final int TEXT = Color.rgb(232, 238, 233);
    private static final int QUIET = Color.rgb(158, 171, 162);
    private static final int GREEN = Color.rgb(127, 208, 105);
    private static final int GREY = Color.rgb(48, 57, 52);
    private static final int SAVE_BACKUP = 1;
    private static final int CHOOSE_BACKUP = 2;

    /** One at a time, also when the screen is opened again: these commands change the same server. */
    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private static volatile boolean busy;
    /** The newest screen. A job can outlive the one it was started from. */
    private static Main shown;

    private final Handler screen = new Handler(Looper.getMainLooper());
    private final ExecutorService watching = Executors.newSingleThreadExecutor();
    private LinearLayout page;
    private TextView status;
    private TextView address;
    private TextView log;
    private boolean visible;
    private boolean inFeatures;
    /** Counts how often the page was drawn, so that what loads late isn't added to a newer one. */
    private int drawn;
    /** What was typed during setup, kept when the page is drawn again. */
    private EditText names;
    private Switch offline;
    private String version;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        shown = this;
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
        if (!busy || page.getChildCount() == 0) {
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

    @Override
    public void onBackPressed() {
        if (inFeatures) {
            goTo(false);
        } else {
            super.onBackPressed();
        }
    }

    private void goTo(boolean features) {
        inFeatures = features;
        show();
        ((ScrollView) page.getParent()).scrollTo(0, 0);
    }

    private void show() {
        drawn++;
        page.removeAllViews();
        text("Everblock", 30, TEXT).setTypeface(Typeface.DEFAULT_BOLD);
        status = text("", 18, GREEN);
        address = null;
        log = null;
        if (Horizon.isSetUp(this, Versions.current(this))) {
            if (inFeatures) {
                showFeatures();
            } else {
                showControls();
            }
        } else {
            showSetup();
        }
        if (busy) {
            status.setText("Still working…");
        }
    }

    private void showSetup() {
        status.setText("Set up your Minecraft server");
        heading("Minecraft version");
        text("Everyone who joins needs this version. You can switch later.", 14, QUIET);
        List<String> versions = Versions.all(this);
        if (version == null) {
            version = versions.get(0);
        }
        RadioGroup choices = new RadioGroup(this);
        for (String each : versions) {
            RadioButton choice = new RadioButton(this);
            choice.setId(View.generateViewId());
            choice.setText("Minecraft " + each);
            choice.setTextColor(TEXT);
            choice.setTextSize(16);
            choice.setMinHeight(dp(48));
            choice.setButtonTintList(ColorStateList.valueOf(GREEN));
            choice.setOnClickListener(v -> version = each);
            choices.addView(choice);
            if (each.equals(version)) {
                choices.check(choice.getId());
            }
        }
        page.addView(choices);

        heading("Players");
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
            if (players.isEmpty() || !players.stream().allMatch(Main::isName)) {
                tell("Type at least your own Minecraft name. Names have 3 to 16 letters, digits or _.");
            } else if (!eula.isChecked()) {
                tell("A server can only run if you agree to the Minecraft EULA.");
            } else {
                String chosen = version;
                run("Creating the server…", () -> {
                    if (!Horizon.hasGameFiles(this, chosen)) {
                        Horizon.getGameFiles(this, chosen, this::progress);
                    }
                    Horizon.setUp(this, chosen, players, players.subList(0, 1), withOffline);
                    Versions.use(this, chosen);
                    Server.turnOn(this);
                    return null;
                });
            }
        });
        text("This downloads about 45 MB from Mojang and takes a few minutes. Keep the app open.", 14, QUIET);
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

        heading("Minecraft version");
        String current = Versions.current(this);
        text("This server runs Minecraft " + current + ".", 16, QUIET);
        for (String each : Versions.all(this)) {
            if (!each.equals(current)) {
                button("Switch to Minecraft " + each, false, v -> askSwitch(current, each));
            }
        }

        heading("Features");
        text("Custom items, models and abilities. Players don't have to install anything.", 14, QUIET);
        button("Choose features", false, v -> goTo(true));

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
        button("Repair the game files", false, v -> ask("Download Minecraft " + current
                + " from Mojang again and prepare it? The server restarts. Your world isn't touched.",
                () -> run("Preparing…", () -> {
                    Server.whileStopped(this, () -> Horizon.getGameFiles(this, current, this::progress));
                    return "The game files are new again.";
                })));

        heading("Server log");
        log = text("", 12, QUIET);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
    }

    private void showFeatures() {
        status.setText("Loading the features…");
        button("Back to the server", false, v -> goTo(false));
        text("Made in github.com/sevsae/Everblock-features. A feature can run any command on your server, so only "
                + "switch on what comes from someone you trust.", 14, QUIET);
        int mine = drawn;
        watching.execute(() -> {
            try {
                JSONObject chosen = Features.chosen(this);
                JSONObject published = Features.published();
                runOnUiThread(() -> {
                    if (mine == drawn) {
                        try {
                            listFeatures(published, chosen);
                        } catch (JSONException e) {
                            tell("The list of features is damaged.");
                        }
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (mine == drawn && !busy) {
                        status.setText("Couldn't load the features");
                        text(String.valueOf(e.getMessage()), 14, QUIET);
                        button("Try again", true, v -> show());
                    }
                });
            }
        });
    }

    private void listFeatures(JSONObject published, JSONObject chosen) throws JSONException {
        if (!busy) {
            status.setText("Features");
        }
        String problem = chosen.optString("problem");
        if (!problem.isEmpty()) {
            text(problem, 16, TEXT);
        }
        List<JSONObject> all = Features.list(published);
        boolean outdated = false;
        for (JSONObject feature : Features.list(chosen)) {
            JSONObject newest = Features.find(published, feature.getString("id"));
            if (newest == null) {
                all.add(feature);
            } else if (!newest.getString("sha1").equals(feature.getString("sha1"))) {
                outdated = true;
            }
        }
        if (outdated) {
            button("Update my features", true, v -> ask("Get the newest version of the features you switched on? "
                    + "The server restarts.", () -> changeFeatures(published, null, false)));
        }
        for (JSONObject feature : all) {
            String id = feature.getString("id");
            String name = feature.getString("name");
            String creator = feature.getString("creator");
            boolean on = Features.find(chosen, id) != null;
            boolean gone = Features.find(published, id) == null;
            boolean fits = Features.fits(feature, Versions.current(this));
            Switch view = newSwitch(name, on);
            view.setEnabled(on || fits);
            view.setOnClickListener(v -> {
                view.setChecked(on);
                ask(on ? "Switch off " + name + "? Things players already made with it stay in the world, but lose "
                        + "what was special about them. The server restarts."
                        : "Switch on " + name + " by " + creator + "? Players are asked to download how it looks when "
                        + "they join. The server restarts.",
                        () -> changeFeatures(published, id, !on));
            });
            page.addView(view);
            text(feature.getString("description") + "\nBy " + creator + "."
                    + (fits ? "" : " Not for Minecraft " + Versions.current(this) + ", so it does nothing here.")
                    + (gone ? " No longer published: it keeps working, but can lose its looks." : ""), 14, QUIET);
        }
        if (all.isEmpty()) {
            text("There are no features yet.", 16, QUIET);
        }
    }

    private void changeFeatures(JSONObject published, String id, boolean on) {
        run("Changing the features…", () -> Features.change(this, published, id, on));
    }

    private void askSwitch(String from, String to) {
        String stays = "Players need Minecraft " + to + " to join then. The " + from
                + " server and its world stay as they are, so you can switch back.\n\n";
        if (Horizon.isSetUp(this, to)) {
            ask(stays + "The " + to + " server goes on with its own world.", () -> switchTo(to, false));
        } else if (Versions.compare(to, from) < 0) {
            ask(stays + "An older Minecraft can't open your world, so the " + to + " server starts with a new one.",
                    () -> switchTo(to, false));
        } else {
            new AlertDialog.Builder(this)
                    .setMessage(stays + "What should the " + to + " server start with? The versions don't share what "
                            + "happens in their worlds afterwards.")
                    .setPositiveButton("A copy of my world", (dialog, which) -> switchTo(to, true))
                    .setNegativeButton("A new world", (dialog, which) -> switchTo(to, false))
                    .setNeutralButton("Cancel", null).show();
        }
    }

    private void switchTo(String to, boolean withWorld) {
        run("Switching to Minecraft " + to + "…", () -> {
            // The server stays on during the long part.
            if (!Horizon.hasGameFiles(this, to)) {
                Horizon.getGameFiles(this, to, this::progress);
            }
            Server.whileStopped(this, () -> {
                if (!Horizon.isSetUp(this, to)) {
                    progress("Setting up the Minecraft " + to + " server…");
                    Horizon.setUpFromCurrent(this, to, withWorld);
                }
                Versions.use(this, to);
            });
            return null;
        });
    }

    private void loadSwitches(LinearLayout into) {
        watching.execute(() -> {
            try {
                boolean offlineNow = !Horizon.setting(this, "server", "online_mode");
                boolean listedNow = Horizon.setting(this, "server", "whitelist");
                String oldest = Versions.about(this, Versions.current(this)).getString("olderClients");
                boolean olderNow = !oldest.isEmpty() && Horizon.setting(this, "server", "accept_older_clients");
                runOnUiThread(() -> {
                    into.addView(offlineSwitch(offlineNow));
                    into.addView(listedSwitch(listedNow, offlineNow));
                    if (!oldest.isEmpty()) {
                        into.addView(olderSwitch(olderNow, oldest));
                    }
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

    private Switch olderSwitch(boolean now, String oldest) {
        Switch view = newSwitch("Let older Minecraft versions join", now);
        view.setOnClickListener(v -> {
            view.setChecked(now);
            ask(now ? "Only players with this server's Minecraft version can join then. The server restarts."
                    : "Players with Minecraft " + oldest + " or newer can join too. Things their version doesn't have "
                    + "look like something similar. Horizon is still working on this, so try it before you rely on "
                    + "it. The server restarts.",
                    () -> run("Changing who can join…", () -> {
                        Server.whileStopped(this,
                                () -> Horizon.run(this, "config", "set", "server.accept_older_clients=" + !now));
                        return null;
                    }));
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
            return "Running Minecraft " + Versions.current(this) + ", "
                    + (players == 1 ? "1 player" : players + " players") + " online";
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
        if (request == SAVE_BACKUP) {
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
                if (shown.isDestroyed()) {
                    return;
                }
                shown.show();
                if (message != null) {
                    shown.tell(message);
                }
            });
        });
    }

    /** From a job: what it is doing now. */
    private void progress(String doing) {
        runOnUiThread(() -> shown.status.setText(doing));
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
