package com.samsung.android.app.routines;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.NodeClient;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pushes the HyperModes catalog to the watch on behalf of the spoofed Samsung
 * Routines host. Watch Sync can still supply records through the provider, but
 * the catalog no longer depends on that process being alive.
 */
final class ModeMirrorHost {
    private static final String TAG = "RoutinesTransport";
    private static final String PREFS = "mode_mirror_state";
    private static final String STATUS_KEY = "status";
    private static final String COUNT_KEY = "count";
    private static final String SENT_AT_KEY = "sent_at";
    private static final String FINGERPRINT_KEY = "fingerprint";
    private static final String CONNECTED_KEY = "connected_nodes";
    private static final long TIMEOUT_SECONDS = 15L;

    static final String PATH_MIRROR_STATE = "/mode/settings/mirror-state";
    static final String PATH_MODE_ALL = "/mode/state/all";
    static final String PATH_MODE_CURRENT = "/mode/state/current";

    static final String STATUS_IDLE = "idle";
    static final String STATUS_SENDING = "sending";
    static final String STATUS_SENT = "sent";
    static final String STATUS_WAITING_SOURCE = "waiting_source";
    static final String STATUS_ERROR = "error";

    private static final String[] HOST_CAPABILITIES = {
        "capability_mode_mirroring_host_device",
        "capability_host_support_watch_routine_action",
        "capability_host_support_watch_tile",
    };

    private static final Object INSTANCE_LOCK = new Object();
    private static ModeMirrorHost instance;

    private final Context context;
    private final SharedPreferences state;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean syncQueued = new AtomicBoolean();
    private final AtomicBoolean forcePending = new AtomicBoolean();
    private boolean capabilitiesPublished;

    private ModeMirrorHost(Context context) {
        this.context = context.getApplicationContext();
        this.state = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void ensureStarted(Context context) {
        synchronized (INSTANCE_LOCK) {
            if (instance == null) {
                instance = new ModeMirrorHost(context);
                instance.start();
            }
        }
    }

    static void requestSync(Context context, boolean force) {
        ensureStarted(context);
        ModeMirrorHost host;
        synchronized (INSTANCE_LOCK) {
            host = instance;
        }
        if (host != null) host.schedule(force);
    }

    static String statusOf(Context context) {
        return prefs(context).getString(STATUS_KEY, STATUS_IDLE);
    }

    static int countOf(Context context) {
        return prefs(context).getInt(COUNT_KEY, 0);
    }

    static long sentAtOf(Context context) {
        return prefs(context).getLong(SENT_AT_KEY, 0L);
    }

    static int connectedNodeCountOf(Context context) {
        return prefs(context).getInt(CONNECTED_KEY, 0);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void start() {
        ContentObserver observer = new ContentObserver(main) {
            @Override
            public void onChange(boolean selfChange) {
                schedule(false);
            }
        };
        try {
            ContentResolver resolver = context.getContentResolver();
            resolver.registerContentObserver(
                Settings.Global.getUriFor(ModeCatalog.MODES_KEY), false, observer);
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to observe HyperModes mode configuration", e);
        }
        schedule(true);
    }

    private void schedule(boolean force) {
        if (force) forcePending.set(true);
        if (!syncQueued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            syncQueued.set(false);
            boolean forced = forcePending.getAndSet(false);
            syncSafely(forced);
        });
    }

    private void syncSafely(boolean force) {
        try {
            syncNow(force);
        } catch (Exception e) {
            Log.w(TAG, "Mode catalog sync failed", e);
            setStatus(STATUS_ERROR, state.getInt(COUNT_KEY, 0));
        }
    }

    private void syncNow(boolean force) throws Exception {
        publishCapabilities();

        String raw = Settings.Global.getString(context.getContentResolver(), ModeCatalog.MODES_KEY);
        if (raw == null || raw.isBlank()) {
            setStatus(STATUS_WAITING_SOURCE, 0);
            return;
        }

        ModeCatalog.Catalog catalog = ModeCatalog.encode(context, raw, System.currentTimeMillis());
        String previous = state.getString(FINGERPRINT_KEY, null);
        if (!force && capabilitiesPublished
            && state.getInt(CONNECTED_KEY, 0) > 0
            && catalog.fingerprint().equals(previous)
            && STATUS_SENT.equals(state.getString(STATUS_KEY, ""))) {
            return;
        }

        setStatus(STATUS_SENDING, catalog.modeCount());
        putData(PATH_MIRROR_STATE, catalog.mirrorStateGz());
        putData(PATH_MODE_ALL, catalog.modesGz());
        if (catalog.currentStateGz() != null) {
            putData(PATH_MODE_CURRENT, catalog.currentStateGz());
        } else {
            deleteData(PATH_MODE_CURRENT);
        }
        state.edit()
            .putString(FINGERPRINT_KEY, catalog.fingerprint())
            .putString(STATUS_KEY, STATUS_SENT)
            .putInt(COUNT_KEY, catalog.modeCount())
            .putLong(SENT_AT_KEY, System.currentTimeMillis())
            .apply();
        int connectedNodes = connectedNodeCount();
        state.edit().putInt(CONNECTED_KEY, connectedNodes).apply();
        Log.i(TAG, "mode catalog sent: modes=" + catalog.modeCount()
            + " connected_nodes=" + connectedNodes);
    }

    private int connectedNodeCount() {
        try {
            NodeClient client = Wearable.getNodeClient(context);
            Tasks.await(client.getLocalNode(), TIMEOUT_SECONDS, TimeUnit.SECONDS);
            List<Node> nodes = Tasks.await(
                client.getConnectedNodes(), TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return nodes == null ? 0 : nodes.size();
        } catch (Exception e) {
            Log.w(TAG, "Unable to query connected watch nodes", e);
            return -1;
        }
    }

    private void publishCapabilities() {
        if (capabilitiesPublished) return;
        try {
            CapabilityClient client = Wearable.getCapabilityClient(context);
            for (String capability : HOST_CAPABILITIES) {
                Tasks.await(client.addLocalCapability(capability), TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
            capabilitiesPublished = true;
            Log.i(TAG, "published mode host capabilities");
        } catch (Exception e) {
            Log.w(TAG, "Unable to publish mode host capabilities", e);
        }
    }

    private void putData(String path, byte[] data) throws Exception {
        PutDataRequest request = PutDataRequest.create(path).setData(data).setUrgent();
        Tasks.await(Wearable.getDataClient(context).putDataItem(request),
            TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private void deleteData(String path) throws Exception {
        Uri uri = new Uri.Builder().scheme("wear").path(path).build();
        Tasks.await(Wearable.getDataClient(context).deleteDataItems(uri, DataClient.FILTER_LITERAL),
            TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private void setStatus(String status, int count) {
        state.edit().putString(STATUS_KEY, status).putInt(COUNT_KEY, count).apply();
    }
}
