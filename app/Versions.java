package io.github.sevsae.everblock;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;

/** The Minecraft versions this app has. Each has its own programs, game files and server folder. */
final class Versions {
    /** The only version the app's first releases had. Its folders keep the names they had then. */
    private static final String FIRST = "26.3";

    /** Newest first. */
    static List<String> all(Context c) {
        try {
            String[] versions = c.getAssets().list("versions");
            Arrays.sort(versions, (a, b) -> compare(b, a));
            return Arrays.asList(versions);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static SharedPreferences chosen(Context c) {
        return c.getSharedPreferences("everblock", Context.MODE_PRIVATE);
    }

    static String current(Context c) {
        String version = chosen(c).getString("minecraft", null);
        if (version != null) {
            return version;
        }
        return Horizon.isSetUp(c, FIRST) ? FIRST : all(c).get(0);
    }

    static void use(Context c, String version) {
        chosen(c).edit().putString("minecraft", version).commit();
    }

    static File folder(Context c, String name, String version) {
        return new File(c.getFilesDir(), version.equals(FIRST) ? name : name + "-" + version);
    }

    /** What tables.py wrote about it: Mojang's links, and the oldest Minecraft that can join it too. */
    static JSONObject about(Context c, String version) throws Exception {
        try (InputStream in = c.getAssets().open("versions/" + version + "/game.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Horizon.copy(in, out, n -> { });
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int one = i < x.length ? Integer.parseInt(x[i]) : 0;
            int other = i < y.length ? Integer.parseInt(y[i]) : 0;
            if (one != other) {
                return Integer.compare(one, other);
            }
        }
        return 0;
    }
}
