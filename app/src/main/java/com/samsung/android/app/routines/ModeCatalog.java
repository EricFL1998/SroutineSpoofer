package com.samsung.android.app.routines;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

/**
 * Encodes the HyperModes mode configuration into the gzipped JSON records the
 * stock Galaxy Watch Modes and Routines app reads from the Wear Data Layer.
 */
final class ModeCatalog {
    static final String HYPERMODES_PACKAGE = "io.github.ericfl1998.hypermodes";
    static final String MODES_KEY = "pixel_routines_full_config";

    private static final long SLEEP_MODE_ID = 100L;
    private static final long THEATER_MODE_ID = 105L;
    private static final int BED_ICON = 23;
    private static final int THEATER_ICON = 226;
    private static final int DND_ICON = 25;
    private static final int DRIVING_ICON = 9;
    private static final int CUSTOM_MODE_ICON = 229;
    private static final int MAX_CONFIG_LENGTH = 512 * 1024;

    record Catalog(byte[] mirrorStateGz, byte[] modesGz, byte[] currentStateGz,
                   int modeCount, String fingerprint) { }

    private ModeCatalog() { }

    private static String watchModeName(android.content.Context context, String sourceId, String fallback) {
        if (context == null) return fallback;
        try {
            android.content.res.Resources resources = context.getPackageManager()
                .getResourcesForApplication(HYPERMODES_PACKAGE);
            int id = resources.getIdentifier("mode_" + sourceId, "string", HYPERMODES_PACKAGE);
            if (id == 0) return fallback;
            String name = resources.getString(id);
            return name == null || name.isBlank() ? fallback : name;
        } catch (Exception | LinkageError unavailable) {
            return fallback;
        }
    }

    static Catalog encode(android.content.Context context, String rawModes, long now)
            throws JSONException, IOException {
        JSONObject config = parse(rawModes);
        JSONArray modes = config.getJSONArray("modes");
        String activeId = config.isNull("activeModeId") ? null : config.getString("activeModeId");
        String selectedId = activeId == null && !config.isNull("lastModeId")
            ? config.getString("lastModeId") : activeId;

        JSONArray entries = new JSONArray();
        Set<Long> ids = new HashSet<>();
        String firstWatchId = null;
        JSONObject current = null;
        for (int i = 0; i < modes.length(); i++) {
            JSONObject mode = modes.getJSONObject(i);
            String sourceId = mode.getString("id");
            String name = watchModeName(context, sourceId, mode.optString("name", sourceId));
            boolean sleep = "bedtime".equals(sourceId) && "BEDTIME".equals(mode.optString("type"));
            boolean theater = "cinema".equals(sourceId);
            long id = sleep ? SLEEP_MODE_ID : theater ? THEATER_MODE_ID : stableId("mode", sourceId);
            int iconId = sleep ? BED_ICON : theater ? THEATER_ICON
                : "dnd".equals(sourceId) ? DND_ICON
                : "driving".equals(sourceId) ? DRIVING_ICON : CUSTOM_MODE_ICON;
            if (!ids.add(id)) throw new JSONException("Duplicate watch mode ID");
            String watchId = Long.toString(id);
            if (firstWatchId == null) firstWatchId = watchId;
            entries.put(new JSONObject()
                .put("id", watchId)
                .put("display_name", name)
                .put("is_not_set", false)
                .put("icon_id", iconId)
                .put("icon_layout_color", 0)
                .put("watch_action_groups", new JSONArray())
                .put("watch_actions", new JSONArray())
                .put("phone_conditions", new JSONArray()));
            if (sourceId.equals(selectedId)) {
                long changedAt = config.optLong("activeModeChangedAt", 0L);
                long toggleTime = changedAt > 0L ? changedAt : now;
                current = new JSONObject()
                    .put("id", watchId)
                    .put("is_running", activeId != null)
                    .put("description", "")
                    .put("timestamp", now)
                    .put("toggle_time", toggleTime);
            }
        }
        if (current == null && firstWatchId != null) {
            current = new JSONObject()
                .put("id", firstWatchId)
                .put("is_running", false)
                .put("description", "")
                .put("timestamp", now)
                .put("toggle_time", 0L);
        }

        JSONObject modeList = new JSONObject().put("modes", entries);
        JSONObject mirror = new JSONObject()
            .put("value_boolean", true)
            .put("hash_id", Long.toString(now));
        String fingerprint = modeList + "|" + activeId + "|" + selectedId + "|"
            + config.optLong("activeModeChangedAt", 0L);
        return new Catalog(
            gzip(mirror),
            gzip(modeList),
            current != null ? gzip(current) : null,
            entries.length(),
            fingerprint
        );
    }

    private static JSONObject parse(String raw) throws JSONException {
        if (raw == null || raw.isBlank()) throw new JSONException("Missing mode configuration");
        if (raw.length() > MAX_CONFIG_LENGTH) throw new JSONException("Mode configuration is too large");
        JSONObject config = new JSONObject(raw);
        if (config.has("version") && config.getInt("version") != 1) {
            throw new JSONException("Unsupported mode configuration version");
        }
        JSONArray modes = config.getJSONArray("modes");
        Set<String> sourceIds = new HashSet<>();
        for (int i = 0; i < modes.length(); i++) {
            String id = modes.getJSONObject(i).getString("id");
            if (id.isBlank() || !sourceIds.add(id)) throw new JSONException("Invalid mode ID");
        }
        if (!config.isNull("activeModeId") && !sourceIds.contains(config.getString("activeModeId"))) {
            throw new JSONException("Unknown active mode");
        }
        return config;
    }

    static long stableId(String namespace, String id) {
        long hash = UUID.nameUUIDFromBytes((namespace + ":" + id).getBytes(StandardCharsets.UTF_8))
            .getMostSignificantBits();
        return (hash & 0x3fff_ffff_ffff_ffffL) | 0x4000_0000_0000_0000L;
    }

    private static byte[] gzip(JSONObject json) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(json.toString().getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }
}
