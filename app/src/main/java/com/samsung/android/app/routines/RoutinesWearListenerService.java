package com.samsung.android.app.routines;

import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.WearableListenerService;

import java.util.ArrayList;
import java.util.List;

public final class RoutinesWearListenerService extends WearableListenerService {
    private static final String TAG = "RoutinesTransport";
    private static final Uri WATCH_SYNC_URI = Uri.parse("content://io.github.ericfl1998.watchsync.state");

    @Override
    public void onCreate() {
        super.onCreate();
        ModeMirrorHost.ensureStarted(this);
    }

    @Override
    public void onMessageReceived(MessageEvent event) {
        byte[] data = event.getData();
        long seq = EventStore.recordMessage(this, event.getSourceNodeId(), event.getPath(), data);
        Log.i(TAG, "in#" + seq + " message node=" + event.getSourceNodeId()
            + " path=" + event.getPath() + " bytes=" + (data == null ? 0 : data.length));
        Bundle payload = new Bundle();
        payload.putLong("seq", seq);
        payload.putLong("timestamp", System.currentTimeMillis());
        payload.putString("type", "message");
        payload.putString("node_id", event.getSourceNodeId());
        payload.putString("path", event.getPath());
        payload.putByteArray("data", data != null ? data.clone() : new byte[0]);
        forwardToWatchSync("message", payload);
        if (isModeRefreshRequest(event.getPath())) {
            ModeMirrorHost.requestSync(this, true);
        }
    }

    @Override
    public void onDataChanged(DataEventBuffer events) {
        for (DataEvent event : events) {
            DataItem item = event.getDataItem();
            Uri uri = item.getUri();
            String type = event.getType() == DataEvent.TYPE_DELETED ? "data_deleted" : "data_changed";
            byte[] data = event.getType() == DataEvent.TYPE_DELETED ? null : item.getData();
            long seq = EventStore.recordData(
                this,
                type,
                uri.toString(),
                uri.getHost(),
                uri.getPath(),
                data
            );
            Log.i(TAG, "in#" + seq + " " + type + " uri=" + uri + " bytes=" + (data == null ? 0 : data.length));
            Bundle payload = new Bundle();
            payload.putLong("seq", seq);
            payload.putLong("timestamp", System.currentTimeMillis());
            payload.putString("type", type);
            payload.putString("uri", uri.toString());
            payload.putString("node_id", uri.getHost());
            payload.putString("path", uri.getPath());
            if (data != null) payload.putByteArray("data", data.clone());
            forwardToWatchSync(type, payload);
        }
    }

    @Override
    public void onPeerConnected(Node peer) {
        super.onPeerConnected(peer);
        ModeMirrorHost.requestSync(this, true);
    }

    @Override
    public void onCapabilityChanged(CapabilityInfo info) {
        ArrayList<String> nodeIds = new ArrayList<>();
        for (Node node : info.getNodes()) {
            nodeIds.add(node.getId());
        }
        long seq = EventStore.recordCapability(this, info.getName(), nodeIds);
        Log.i(TAG, "in#" + seq + " capability=" + info.getName() + " nodes=" + nodeIds);
        Bundle payload = new Bundle();
        payload.putLong("seq", seq);
        payload.putLong("timestamp", System.currentTimeMillis());
        payload.putString("type", "capability");
        payload.putString("path", info.getName());
        payload.putStringArrayList("node_ids", nodeIds);
        forwardToWatchSync("capability", payload);
        ModeMirrorHost.requestSync(this, false);
    }

    private static boolean isModeRefreshRequest(String path) {
        return "/mode/request/refresh-state-all".equals(path)
            || "/mode/request/refresh-state-current".equals(path)
            || "/mode/request/current".equals(path);
    }

    private void forwardToWatchSync(String type, Bundle payload) {
        try {
            getContentResolver().call(WATCH_SYNC_URI, "routines_transport_event", type, payload);
        } catch (Throwable t) {
            Log.d(TAG, "Watch Sync unavailable for " + type + ": " + t.getMessage());
        }
    }
}
