package com.samsung.android.app.routines;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class TransportProvider extends ContentProvider {
    private static final String TAG = "RoutinesTransport";
    static final String AUTHORITY = "com.samsung.android.app.routines.transport";
    static final Uri URI = Uri.parse("content://" + AUTHORITY);
    static final Uri EVENTS_URI = URI.buildUpon().appendPath("events").build();
    static final Uri SPOOF_URI = URI.buildUpon().appendPath("spoof").build();
    static final String SPOOF_PREFS = "spoof_state";
    static final String EXPECTED_SHA1 = "9ca5170f381919dfe0446fcdab18b19a143b3163";
    private static final String GMS_PACKAGE = "com.google.android.gms";
    private static final java.util.Set<String> WEAR_PACKAGES = java.util.Set.of(
        "com.google.android.wearable.app.cn", "com.google.android.wearable.app");
    private static final long TIMEOUT_SECONDS = 15L;

    @Override
    public boolean onCreate() {
        Context context = getContext();
        if (context != null) ModeMirrorHost.ensureStarted(context);
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null) throw new IllegalStateException("Provider context unavailable");
        if ("spoof_report".equals(method)) {
            enforceSpoofReporter(context);
            long token = Binder.clearCallingIdentity();
            try {
                return handleSpoofReport(context, extras);
            } finally {
                Binder.restoreCallingIdentity(token);
            }
        }
        enforceCaller(context);

        long token = Binder.clearCallingIdentity();
        try {
            return switch (method) {
                case "ping" -> handlePing(context);
                case "get_nodes" -> handleGetNodes(context);
                case "get_capability" -> handleGetCapability(context, arg, extras);
                case "add_capability" -> handleCapabilityToggle(context, arg, true);
                case "remove_capability" -> handleCapabilityToggle(context, arg, false);
                case "put_data" -> handlePutData(context, arg, extras);
                case "put_data_map" -> handlePutDataMap(context, arg, extras);
                case "delete_data" -> handleDeleteData(context, arg, extras);
                case "send_message" -> handleSendMessage(context, arg, extras);
                case "sync_modes" -> handleSyncModes(context);
                case "mode_status" -> handleModeStatus(context);
                case "poll_events" -> handlePollEvents(extras);
                case "clear_events" -> {
                    EventStore.clear();
                    Bundle ok = new Bundle();
                    ok.putBoolean("ok", true);
                    yield ok;
                }
                default -> error("Unknown method: " + method);
            };
        } catch (Exception e) {
            Log.w(TAG, "call " + method + " failed", e);
            return error(e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private void enforceCaller(Context context) {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == 0 || uid == 2000) return;
        int match = context.getPackageManager().checkSignatures(Process.myUid(), uid);
        if (match == PackageManager.SIGNATURE_MATCH) return;
        throw new SecurityException("Unauthorized transport caller uid=" + uid);
    }

    private void enforceSpoofReporter(Context context) {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == 0 || uid == 2000) return;
        String[] pkgs = context.getPackageManager().getPackagesForUid(uid);
        if (pkgs != null) {
            for (String pkg : pkgs) {
                if (GMS_PACKAGE.equals(pkg) || WEAR_PACKAGES.contains(pkg)) return;
            }
        }
        throw new SecurityException("Unauthorized spoof reporter uid=" + uid);
    }

    private Bundle handleSpoofReport(Context context, Bundle extras) {
        boolean verified = extras != null && extras.getBoolean("verified", false);
        String sha1 = extras != null ? extras.getString("sha1", "") : "";
        String process = extras != null ? extras.getString("process", "") : "";
        int bootCount = currentBootCount(context);
        SharedPreferences prefs = context.getSharedPreferences(SPOOF_PREFS, Context.MODE_PRIVATE);
        prefs.edit()
            .putBoolean("verified", verified && EXPECTED_SHA1.equals(sha1))
            .putString("sha1", sha1)
            .putString("process", process)
            .putInt("boot_count", bootCount)
            .putLong("verified_at", System.currentTimeMillis())
            .apply();
        try {
            context.getContentResolver().notifyChange(SPOOF_URI, null);
        } catch (RuntimeException ignored) {
        }
        Bundle ok = new Bundle();
        ok.putBoolean("ok", true);
        return ok;
    }

    static int currentBootCount(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    static boolean isGmsSpoofVerifiedThisBoot(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SPOOF_PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean("verified", false)) return false;
        if (!EXPECTED_SHA1.equals(prefs.getString("sha1", ""))) return false;
        int currentBoot = currentBootCount(context);
        int recordedBoot = prefs.getInt("boot_count", -2);
        return currentBoot < 0 || currentBoot == recordedBoot;
    }

    private Bundle handlePing(Context context) throws Exception {
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putString("package", context.getPackageName());
        result.putString("authority", AUTHORITY);
        Node local = Tasks.await(Wearable.getNodeClient(context).getLocalNode(), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        result.putString("local_node_id", local.getId());
        result.putString("local_node_name", local.getDisplayName());
        return result;
    }

    private Bundle handleGetNodes(Context context) throws Exception {
        List<Node> nodes = Tasks.await(
            Wearable.getNodeClient(context).getConnectedNodes(), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return packNodes(nodes);
    }

    private Bundle handleGetCapability(Context context, String capability, Bundle extras) throws Exception {
        if (capability == null || capability.isEmpty()) return error("Missing capability name");
        boolean reachableOnly = extras == null || extras.getBoolean("reachable_only", true);
        int filter = reachableOnly ? CapabilityClient.FILTER_REACHABLE : CapabilityClient.FILTER_ALL;
        CapabilityInfo info = Tasks.await(
            Wearable.getCapabilityClient(context).getCapability(capability, filter), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return packNodes(new ArrayList<>(info.getNodes()));
    }

    private Bundle handleCapabilityToggle(Context context, String capability, boolean add) throws Exception {
        if (capability == null || capability.isEmpty()) return error("Missing capability name");
        CapabilityClient client = Wearable.getCapabilityClient(context);
        Tasks.await(add ? client.addLocalCapability(capability) : client.removeLocalCapability(capability),
            TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        return result;
    }

    private Bundle handlePutData(Context context, String path, Bundle extras) throws Exception {
        if (path == null || !path.startsWith("/")) return error("Path must start with '/'");
        byte[] data = extras != null ? extras.getByteArray("data") : null;
        boolean urgent = extras == null || extras.getBoolean("urgent", true);
        PutDataRequest request = PutDataRequest.create(path);
        if (data != null) request.setData(data);
        if (urgent) request.setUrgent();
        DataItem item = Tasks.await(
            Wearable.getDataClient(context).putDataItem(request), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Log.i(TAG, "out put_data path=" + path + " bytes=" + (data == null ? 0 : data.length) + " uri=" + item.getUri());
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putString("uri", item.getUri().toString());
        return result;
    }

    private Bundle handlePutDataMap(Context context, String path, Bundle extras) throws Exception {
        if (path == null || !path.startsWith("/")) return error("Path must start with '/'");
        boolean urgent = extras == null || extras.getBoolean("_urgent", true);
        PutDataMapRequest mapRequest = PutDataMapRequest.create(path);
        DataMap map = mapRequest.getDataMap();
        if (extras != null) {
            for (String key : extras.keySet()) {
                if ("_urgent".equals(key)) continue;
                Object value = extras.get(key);
                if (value instanceof String s) {
                    map.putString(key, s);
                } else if (value instanceof Boolean b) {
                    map.putBoolean(key, b);
                } else if (value instanceof Integer i) {
                    map.putInt(key, i);
                } else if (value instanceof Long l) {
                    map.putLong(key, l);
                } else if (value instanceof byte[] bytes) {
                    map.putByteArray(key, bytes);
                } else if (value instanceof String[] arr) {
                    map.putStringArray(key, arr);
                } else if (value instanceof ArrayList<?> list) {
                    ArrayList<String> strings = new ArrayList<>(list.size());
                    for (Object item : list) {
                        if (item instanceof String s) strings.add(s);
                    }
                    map.putStringArrayList(key, strings);
                }
            }
        }
        PutDataRequest request = mapRequest.asPutDataRequest();
        if (urgent) request.setUrgent();
        DataItem item = Tasks.await(
            Wearable.getDataClient(context).putDataItem(request), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Log.i(TAG, "out put_data_map path=" + path + " keys=" + map.size() + " uri=" + item.getUri());
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putString("uri", item.getUri().toString());
        return result;
    }

    private Bundle handleDeleteData(Context context, String pathOrUri, Bundle extras) throws Exception {
        if (pathOrUri == null || pathOrUri.isEmpty()) return error("Missing path or URI");
        Uri uri = pathOrUri.startsWith("wear://")
            ? Uri.parse(pathOrUri)
            : new Uri.Builder().scheme("wear").path(pathOrUri).build();
        boolean prefix = extras != null && extras.getBoolean("prefix", false);
        int filter = prefix ? DataClient.FILTER_PREFIX : DataClient.FILTER_LITERAL;
        Integer deleted = Tasks.await(
            Wearable.getDataClient(context).deleteDataItems(uri, filter), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putInt("deleted", deleted != null ? deleted : 0);
        return result;
    }

    private Bundle handleSendMessage(Context context, String path, Bundle extras) throws Exception {
        if (path == null || path.isEmpty()) return error("Missing message path");
        String nodeId = extras != null ? extras.getString("node_id") : null;
        if (nodeId == null || nodeId.isEmpty()) return error("Missing node_id");
        byte[] data = extras.getByteArray("data");
        if (data == null) data = new byte[0];
        Integer requestId = Tasks.await(
            Wearable.getMessageClient(context).sendMessage(nodeId, path, data), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Log.i(TAG, "out send_message node=" + nodeId + " path=" + path + " bytes=" + data.length);
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putInt("request_id", requestId != null ? requestId : -1);
        return result;
    }

    private Bundle handleSyncModes(Context context) {
        ModeMirrorHost.requestSync(context, true);
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        return result;
    }

    private Bundle handleModeStatus(Context context) {
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putString("status", ModeMirrorHost.statusOf(context));
        result.putInt("mode_count", ModeMirrorHost.countOf(context));
        result.putInt("connected_nodes", ModeMirrorHost.connectedNodeCountOf(context));
        result.putLong("sent_at", ModeMirrorHost.sentAtOf(context));
        return result;
    }

    private Bundle handlePollEvents(Bundle extras) {
        long afterSeq = extras != null ? extras.getLong("after_seq", 0L) : 0L;
        boolean drain = extras != null && extras.getBoolean("drain", false);
        return EventStore.poll(afterSeq, drain);
    }

    private static Bundle packNodes(List<Node> nodes) {
        ArrayList<String> ids = new ArrayList<>(nodes.size());
        ArrayList<String> names = new ArrayList<>(nodes.size());
        boolean[] nearby = new boolean[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            ids.add(n.getId());
            names.add(n.getDisplayName());
            nearby[i] = n.isNearby();
        }
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putStringArrayList("node_ids", ids);
        result.putStringArrayList("node_names", names);
        result.putBooleanArray("nearby", nearby);
        return result;
    }

    private static Bundle error(String message) {
        Bundle b = new Bundle();
        b.putBoolean("ok", false);
        b.putString("error", message);
        return b;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
