package io.github.sevsae.everblock;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Scanner;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The custom features this server uses, from github.com/sevsae/Everblock-features. Each is a data pack, and one resource
 * pack has the looks of all of them. The choice is kept beside the world, not in it, so a new world or an old backup
 * gets the same features.
 */
final class Features {
    private static final String RELEASES = "https://github.com/sevsae/Everblock-features/releases/";
    private static final String PACK = "everblock-";
    private static final String CHOSEN = "chosen.json";
    /** The choice before the last change, to go back to when the server can't start with the new one. */
    private static final String BEFORE = "chosen.old.json";

    private static File file(Context c, String name) {
        return new File(Horizon.home(c), "features/" + name);
    }

    private static File zip(Context c, JSONObject feature) throws JSONException {
        return file(c, feature.getString("sha1") + ".zip");
    }

    /** What can be chosen now. */
    static JSONObject published() throws Exception {
        JSONObject index;
        try (InputStream in = Updater.open(RELEASES + "latest/download/index.json");
                Scanner all = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
            index = new JSONObject(all.next());
        }
        if (index.getInt("format") != 1) {
            throw new IOException("The features need a newer Everblock. Check for updates first.");
        }
        return index;
    }

    /** What this server uses. After a problem it also says what went wrong. */
    static JSONObject chosen(Context c) throws Exception {
        return read(file(c, CHOSEN));
    }

    private static JSONObject read(File file) throws Exception {
        return file.isFile() ? new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                : new JSONObject().put("features", new JSONArray());
    }

    static List<JSONObject> list(JSONObject from) throws JSONException {
        JSONArray features = from.getJSONArray("features");
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < features.length(); i++) {
            list.add(features.getJSONObject(i));
        }
        return list;
    }

    static JSONObject find(JSONObject from, String id) throws JSONException {
        for (JSONObject feature : list(from)) {
            if (feature.getString("id").equals(id)) {
                return feature;
            }
        }
        return null;
    }

    static boolean fits(JSONObject feature, String version) throws JSONException {
        JSONArray versions = feature.getJSONArray("minecraft");
        for (int i = 0; i < versions.length(); i++) {
            if (versions.getString(i).equals(version)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Switches a feature on or off, or none with null, and brings the others up to date: they share one resource pack.
     * Restarts the server. Returns what to tell the owner, or null.
     */
    static String change(Context c, JSONObject published, String id, boolean on) throws Exception {
        List<JSONObject> wanted = new ArrayList<>();
        for (JSONObject feature : list(chosen(c))) {
            String each = feature.getString("id");
            if (!each.equals(id)) {
                JSONObject newest = find(published, each);
                wanted.add(newest == null ? feature : newest);
            }
        }
        if (on) {
            wanted.add(find(published, id));
        }
        for (JSONObject feature : wanted) {
            // Both become part of a file's name.
            if (!feature.getString("id").matches("[a-z][a-z0-9_]{2,31}")
                    || !feature.getString("sha1").matches("[0-9a-f]{40}")) {
                throw new IOException("The list of features is damaged.");
            }
            File zip = zip(c, feature);
            if (!zip.isFile()) {
                File part = file(c, "download");
                Horizon.download(feature, part, n -> { });
                Files.move(part.toPath(), zip.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        JSONObject choice = new JSONObject().put("features", new JSONArray(wanted))
                .put("resources", published.getJSONObject("resources"));
        Server.whileStopped(c, () -> {
            write(file(c, BEFORE), chosen(c));
            write(file(c, CHOSEN), choice);
            deleteUnused(c);
        });
        return Server.isOn(c) ? waitForStart(c) : null;
    }

    private static void write(File file, JSONObject what) throws IOException {
        file.getParentFile().mkdirs();
        File part = new File(file.getPath() + ".new");
        Files.write(part.toPath(), what.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static void deleteUnused(Context c) throws Exception {
        Set<String> used = new HashSet<>();
        for (String name : new String[] {CHOSEN, BEFORE}) {
            for (JSONObject feature : list(read(file(c, name)))) {
                used.add(zip(c, feature).getName());
            }
        }
        for (File file : file(c, "").listFiles((dir, name) -> name.endsWith(".zip"))) {
            if (!used.contains(file.getName())) {
                file.delete();
            }
        }
    }

    private static String waitForStart(Context c) throws Exception {
        for (int i = 0; i < 150; i++) {
            Thread.sleep(2000);
            String problem = chosen(c).optString("problem");
            if (!problem.isEmpty()) {
                return problem;
            }
            if ("running".equals(Horizon.status(c).optString("phase"))) {
                return null;
            }
        }
        return "The server is taking long to start. See its log.";
    }

    /** Before each start: puts the chosen features into the world, and has players offered their looks. */
    static void apply(Context c) throws Exception {
        if (!file(c, CHOSEN).isFile()) {
            return;
        }
        JSONObject chosen = chosen(c);
        File packs = new File(Horizon.home(c), "world/datapacks");
        packs.mkdirs();
        for (File old : packs.listFiles((dir, name) -> name.startsWith(PACK))) {
            old.delete();
        }
        boolean any = false;
        for (JSONObject feature : list(chosen)) {
            File zip = zip(c, feature);
            if (fits(feature, Versions.current(c)) && zip.isFile()) {
                Files.copy(zip.toPath(), new File(packs, PACK + feature.getString("id") + ".zip").toPath());
                any = true;
            }
        }
        JSONObject looks = any ? chosen.getJSONObject("resources") : new JSONObject();
        String offered = new JSONObject(Horizon.run(c, "config", "--json")).getJSONObject("properties")
                .optString("resource-pack");
        // A resource pack the owner set in the control panel is left alone.
        if ((offered.isEmpty() || offered.startsWith(RELEASES)) && !offered.equals(looks.optString("url"))) {
            Horizon.run(c, "config", "set", "properties.resource-pack=" + looks.optString("url"),
                    "properties.resource-pack-sha1=" + looks.optString("sha1"), "properties.resource-pack-prompt="
                    + (any ? "{\"text\":\"This server has its own items. Accept to see them.\"}" : ""));
        }
    }

    /**
     * After the server refused to start with its data packs, and would stay down: goes back to the features before the
     * last change, and if it still refuses, to none. Returns what to tell the owner, or null if no feature was on.
     */
    static String undo(Context c) throws Exception {
        List<JSONObject> failed = list(chosen(c));
        if (failed.isEmpty()) {
            return null;
        }
        JSONObject before = read(file(c, BEFORE));
        file(c, BEFORE).delete();
        List<String> names = new ArrayList<>();
        for (JSONObject feature : failed) {
            JSONObject same = find(before, feature.getString("id"));
            if (same == null || !same.getString("sha1").equals(feature.getString("sha1"))) {
                names.add(feature.getString("name"));
            }
        }
        if (names.isEmpty()) {
            // Nothing changed since then, so going back wouldn't help.
            before = new JSONObject().put("features", new JSONArray());
            for (JSONObject feature : failed) {
                names.add(feature.getString("name"));
            }
        }
        before.remove("problem");
        String problem = "The server couldn't start with " + String.join(", ", names)
                + ", so Everblock went back to the features it had before that.";
        if (list(before).isEmpty()) {
            problem = "The server couldn't start with " + String.join(", ", names)
                    + ", so Everblock switched all features off.";
        }
        write(file(c, CHOSEN), before.put("problem", problem));
        return problem;
    }
}
