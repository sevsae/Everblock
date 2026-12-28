package io.github.sevsae.everblock;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Horizon's programs, the server's folder and its game files. */
final class Horizon {
    /** What a server makes for itself again, or what belongs to the version it was made with. */
    private static final List<String> NOT_COPIED = List.of(".horizon", ".horizon-cache", "backups", "logs");

    static File home(Context c) {
        return home(c, Versions.current(c));
    }

    private static File home(Context c, String version) {
        return Versions.folder(c, "server", version);
    }

    private static File gameFiles(Context c, String version) {
        return Versions.folder(c, "game-files", version);
    }

    static boolean hasGameFiles(Context c, String version) {
        return new File(gameFiles(c, version), "horizon-resources.json").isFile();
    }

    static boolean isSetUp(Context c, String version) {
        return new File(home(c, version), "server.toml").isFile();
    }

    private static String program(Context c, String name, String version) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "lib" + name + "_" + version + ".so").getPath();
    }

    private static Process start(Context c, File folder, List<String> command) throws IOException {
        folder.mkdirs();
        ProcessBuilder builder = new ProcessBuilder(command).directory(folder).redirectErrorStream(true);
        builder.environment().put("HOME", c.getFilesDir().getPath());
        builder.environment().put("TMPDIR", c.getCacheDir().getPath());
        return builder.start();
    }

    private static List<String> server(Context c, String version, String... args) {
        List<String> command = new ArrayList<>(Arrays.asList(
                program(c, "server", version), "--dir", home(c, version).getPath()));
        Collections.addAll(command, args);
        return command;
    }

    static Process start(Context c, String... args) throws IOException {
        String version = Versions.current(c);
        return start(c, home(c, version), server(c, version, args));
    }

    /** Runs a server command to its end and returns what it printed, or throws that as the error. */
    static String run(Context c, String... args) throws IOException, InterruptedException {
        return finish(start(c, args), args[0]);
    }

    private static String runFor(Context c, String version, String... args) throws IOException, InterruptedException {
        return finish(start(c, home(c, version), server(c, version, args)), args[0]);
    }

    private static String finish(Process process, String name) throws IOException, InterruptedException {
        process.getOutputStream().close();
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                out.append(line).append('\n');
            }
        }
        String output = out.toString().trim();
        if (process.waitFor() != 0) {
            throw new IOException(output.isEmpty() ? name + " failed" : output);
        }
        return output;
    }

    static JSONObject status(Context c) throws Exception {
        return new JSONObject(run(c, "status", "--json"));
    }

    static int players(JSONObject status) {
        JSONObject sample = status.optJSONObject("sample");
        JSONObject game = sample == null ? null : sample.optJSONObject("game");
        JSONArray players = game == null ? null : game.optJSONArray("players");
        return players == null ? 0 : players.length();
    }

    /**
     * Downloads Minecraft from Mojang and prepares it for the server with the tables that come with the app. The old
     * game files stay until the new ones are complete.
     */
    static void getGameFiles(Context c, String version, Consumer<String> say) throws Exception {
        File work = new File(c.getFilesDir(), "download");
        delete(work);
        try {
            JSONObject about = Versions.about(c, version);
            JSONObject client = about.getJSONObject("client");
            File jar = new File(work, "client.jar");
            File index = new File(work, "assets/indexes/index.json");
            File tables = new File(work, "tables.zip");
            File ready = new File(work, "ready");
            long size = client.getLong("size") >> 20;
            say.accept("Downloading Minecraft " + version + " from Mojang…");
            download(about.getJSONObject("index"), index, n -> { });
            long[] shown = {0};
            download(client, jar, bytes -> {
                if (bytes >> 20 > shown[0]) {
                    shown[0] = bytes >> 20;
                    say.accept("Downloading Minecraft " + version + "… " + shown[0] + " of " + size + " MB");
                }
            });
            try (InputStream in = c.getAssets().open("versions/" + version + "/tables.zip");
                    OutputStream out = new FileOutputStream(tables)) {
                copy(in, out, n -> { });
            }
            say.accept("Preparing Minecraft " + version + ". This can take a few minutes…");
            String said;
            try {
                said = finish(start(c, work, Arrays.asList(program(c, "prepare", version), "assemble",
                        "--facts", tables.getPath(), "--client-jar", jar.getPath(), "--asset-index", index.getPath(),
                        "--output", ready.getPath())), "Preparing the game files");
            } catch (IOException e) {
                // It also lists pictures and languages it leaves out, which a server doesn't use. The error is last.
                String[] lines = String.valueOf(e.getMessage()).split("\n");
                throw new IOException("Couldn't prepare the game files: " + lines[lines.length - 1], e);
            }
            if (!new File(ready, "horizon-resources.json").isFile()) {
                throw new IOException("Couldn't prepare the game files: " + said);
            }
            delete(gameFiles(c, version));
            move(ready, gameFiles(c, version));
        } finally {
            delete(work);
        }
    }

    private static void download(JSONObject file, File to, LongConsumer progress) throws Exception {
        to.getParentFile().mkdirs();
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        try (InputStream in = new DigestInputStream(Updater.open(file.getString("url")), sha1);
                OutputStream out = new FileOutputStream(to)) {
            copy(in, out, progress);
        }
        StringBuilder found = new StringBuilder();
        for (byte b : sha1.digest()) {
            found.append(String.format("%02x", b));
        }
        if (!found.toString().equals(file.getString("sha1"))) {
            throw new IOException("The download from Mojang was damaged. Try again.");
        }
    }

    static void copy(InputStream in, OutputStream out, LongConsumer progress) throws IOException {
        byte[] buffer = new byte[1 << 16];
        long total = 0;
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            total += n;
            progress.accept(total);
        }
    }

    private static void delete(File file) throws IOException, InterruptedException {
        if (file.exists()) {
            finish(new ProcessBuilder("/system/bin/rm", "-rf", file.getPath()).redirectErrorStream(true).start(), "rm");
        }
    }

    private static void move(File from, File to) throws IOException {
        if (!from.renameTo(to)) {
            throw new IOException("Couldn't put " + to.getName() + " in place.");
        }
    }

    /**
     * Makes a server with a new world. The EULA must have been accepted by the owner: Main asks before the first
     * server, and it covers the ones for other versions too.
     */
    static void setUp(Context c, String version, List<String> players, List<String> operators, boolean offline)
            throws Exception {
        List<String> init = new ArrayList<>(Arrays.asList("init", "--yes", "--eula", "--world", "world", "--whitelist"));
        for (String name : players) {
            Collections.addAll(init, "--player", name);
        }
        if (offline) {
            init.add("--offline");
        }
        runFor(c, version, init.toArray(new String[0]));
        // init makes the first player an operator. These are the ones that should be.
        new File(home(c, version), "ops.json").delete();
        for (String name : operators) {
            runFor(c, version, "op", name);
        }
        runFor(c, version, "config", "set", "engine.low_memory=true", "server.view_distance=8",
                "server.simulation_distance=6", "server.max_players=10", "server.motd=Everblock", "backups.keep=8");
    }

    /**
     * Makes the server for another version from the one in use, which must be stopped and stays as it is. A newer
     * version gets a copy with all settings, and the world if wanted. An older one can't read those, so it starts anew.
     */
    static void setUpFromCurrent(Context c, String version, boolean withWorld) throws Exception {
        String from = Versions.current(c);
        if (Versions.compare(version, from) < 0) {
            boolean offline = !setting(c, "server", "online_mode");
            setUp(c, version, names(c, "whitelist.json"), names(c, "ops.json"), offline);
            return;
        }
        File copy = new File(c.getFilesDir(), "server.new");
        delete(copy);
        copy.mkdirs();
        List<String> cp = new ArrayList<>(Arrays.asList("/system/bin/cp", "-R", "-p"));
        for (File file : home(c, from).listFiles()) {
            String name = file.getName();
            if (!NOT_COPIED.contains(name) && !name.endsWith(".lock") && (withWorld || !name.equals("world"))) {
                cp.add(file.getPath());
            }
        }
        cp.add(copy.getPath());
        try {
            finish(new ProcessBuilder(cp).redirectErrorStream(true).start(), "Copying the server");
            // Left over from a setup that didn't finish. It may still hold something, so it isn't deleted.
            File old = home(c, version);
            if (old.exists()) {
                move(old, new File(c.getFilesDir(), old.getName() + ".old-" + System.currentTimeMillis()));
            }
            move(copy, home(c, version));
        } finally {
            delete(copy);
        }
    }

    /** The app's folder moves with every app update, so the server is told where the game is before each start. */
    static void locate(Context c) throws Exception {
        String version = Versions.current(c);
        run(c, "config", "set", "engine.path=" + program(c, "engine", version),
                "engine.resources=" + gameFiles(c, version).getPath());
    }

    static boolean setting(Context c, String section, String key) throws Exception {
        return new JSONObject(run(c, "config", "--json")).getJSONObject(section).getBoolean(key);
    }

    /**
     * Lets players without a Minecraft account in, or stops that. The server must be stopped. Minecraft knows a
     * player by a different ID in each mode, so the lists are written again. Returns the names that didn't fit.
     */
    static List<String> setOffline(Context c, boolean offline) throws Exception {
        List<String> allowed = names(c, "whitelist.json");
        List<String> operators = names(c, "ops.json");
        run(c, "config", "set", "server.online_mode=" + !offline);
        for (String list : new String[] {"whitelist.json", "ops.json"}) {
            new File(home(c), list).renameTo(new File(home(c), list + ".old"));
        }
        List<String> refused = new ArrayList<>();
        for (String name : allowed) {
            try {
                run(c, "whitelist", "add", name);
            } catch (IOException e) {
                refused.add(name);
            }
        }
        for (String name : operators) {
            try {
                run(c, "op", name);
            } catch (IOException e) {
                if (!refused.contains(name)) {
                    refused.add(name);
                }
            }
        }
        return refused;
    }

    private static List<String> names(Context c, String list) throws Exception {
        List<String> names = new ArrayList<>();
        File file = new File(home(c), list);
        if (file.isFile()) {
            JSONArray entries = new JSONArray(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < entries.length(); i++) {
                names.add(entries.getJSONObject(i).getString("name"));
            }
        }
        return names;
    }

    static File newestBackup(Context c) throws IOException {
        File[] zips = new File(home(c), "backups").listFiles((dir, name) -> name.endsWith(".zip"));
        if (zips == null || zips.length == 0) {
            throw new IOException("There is no backup yet.");
        }
        return Collections.max(Arrays.asList(zips), (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
    }
}
