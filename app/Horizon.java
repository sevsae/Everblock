package io.github.sevsae.everblock;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Horizon's server program, its folder and its game files. */
final class Horizon {
    static File home(Context c) {
        return new File(c.getFilesDir(), "server");
    }

    private static File gameFiles(Context c) {
        return new File(c.getFilesDir(), "game-files");
    }

    static boolean hasGameFiles(Context c) {
        return new File(gameFiles(c), "horizon-resources.json").isFile();
    }

    static boolean isSetUp(Context c) {
        return new File(home(c), "server.toml").isFile();
    }

    private static String program(Context c, String name) {
        return new File(c.getApplicationInfo().nativeLibraryDir, name).getPath();
    }

    static Process start(Context c, String... args) throws IOException {
        List<String> command = new ArrayList<>(Arrays.asList(
                program(c, "libhorizon_server.so"), "--dir", home(c).getPath()));
        Collections.addAll(command, args);
        home(c).mkdirs();
        ProcessBuilder builder = new ProcessBuilder(command).directory(home(c)).redirectErrorStream(true);
        builder.environment().put("HOME", c.getFilesDir().getPath());
        builder.environment().put("TMPDIR", c.getCacheDir().getPath());
        return builder.start();
    }

    /** Runs a command to its end and returns what it printed, or throws that as the error. */
    static String run(Context c, String... args) throws IOException, InterruptedException {
        Process process = start(c, args);
        process.getOutputStream().close();
        String output = text(process.getInputStream());
        if (process.waitFor() != 0) {
            throw new IOException(output.isEmpty() ? args[0] + " failed" : output);
        }
        return output;
    }

    private static String text(InputStream in) throws IOException {
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                out.append(line).append('\n');
            }
        }
        return out.toString().trim();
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

    /** Unpacks the file pack-game-files.ps1 made. The old game files stay until the new ones are complete. */
    static void importGameFiles(Context c, InputStream packed, LongConsumer progress) throws Exception {
        File fresh = new File(c.getFilesDir(), "game-files.new");
        delete(fresh);
        if (!fresh.mkdirs()) {
            throw new IOException("No room for the game files.");
        }
        Process tar = new ProcessBuilder("/system/bin/tar", "-x", "-f", "-", "-C", fresh.getPath())
                .redirectErrorStream(true).start();
        IOException broken = null;
        try (InputStream in = new GZIPInputStream(packed, 1 << 16); OutputStream out = tar.getOutputStream()) {
            copy(in, out, progress);
        } catch (IOException e) {
            broken = e;
        }
        String said = text(tar.getInputStream());
        if (tar.waitFor() != 0 || broken != null || !new File(fresh, "horizon-resources.json").isFile()) {
            delete(fresh);
            throw new IOException("That isn't a complete game files pack. Choose the everblock-game-files file "
                    + "made on your PC.\n" + (said.isEmpty() && broken != null ? broken.getMessage() : said));
        }
        delete(gameFiles(c));
        if (!fresh.renameTo(gameFiles(c))) {
            throw new IOException("Couldn't put the game files in place.");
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

    static void delete(File file) throws IOException, InterruptedException {
        if (file.exists()) {
            new ProcessBuilder("/system/bin/rm", "-rf", file.getPath()).start().waitFor();
        }
    }

    /** Only called after the owner ticked the EULA box. The first player becomes the operator. */
    static void setUp(Context c, List<String> players, boolean offline) throws Exception {
        List<String> init = new ArrayList<>(Arrays.asList("init", "--yes", "--eula", "--world", "world", "--whitelist"));
        for (String name : players) {
            Collections.addAll(init, "--player", name);
        }
        Collections.addAll(init, "--op", players.get(0));
        if (offline) {
            init.add("--offline");
        }
        run(c, init.toArray(new String[0]));
        run(c, "config", "set", "engine.low_memory=true", "server.view_distance=8", "server.simulation_distance=6",
                "server.max_players=10", "server.motd=Everblock", "backups.keep=8");
    }

    /** The app's folder moves with every app update, so the server is told where the game is before each start. */
    static void locate(Context c) throws Exception {
        run(c, "config", "set", "engine.path=" + program(c, "libhorizon_engine.so"),
                "engine.resources=" + gameFiles(c).getPath());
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

    static List<String> names(Context c, String list) throws Exception {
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
