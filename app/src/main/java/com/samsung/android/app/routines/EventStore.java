package com.samsung.android.app.routines;

import android.content.Context;
import android.os.Bundle;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

final class EventStore {
    private static final int MAX_EVENTS = 200;
    private static final AtomicLong SEQ = new AtomicLong(0);
    private static final ArrayDeque<Bundle> EVENTS = new ArrayDeque<>(MAX_EVENTS);

    private EventStore() { }

    static long recordMessage(Context context, String nodeId, String path, byte[] data) {
        Bundle event = new Bundle();
        event.putString("type", "message");
        event.putString("node_id", nodeId);
        event.putString("path", path);
        event.putByteArray("data", data != null ? data.clone() : new byte[0]);
        return push(context, event);
    }

    static long recordData(Context context, String type, String uri, String host, String path, byte[] data) {
        Bundle event = new Bundle();
        event.putString("type", type);
        event.putString("uri", uri);
        event.putString("node_id", host);
        event.putString("path", path);
        if (data != null) event.putByteArray("data", data.clone());
        return push(context, event);
    }

    static long recordCapability(Context context, String name, List<String> nodeIds) {
        Bundle event = new Bundle();
        event.putString("type", "capability");
        event.putString("path", name);
        event.putStringArrayList("node_ids", new ArrayList<>(nodeIds));
        return push(context, event);
    }

    private static long push(Context context, Bundle event) {
        long seq = SEQ.incrementAndGet();
        event.putLong("seq", seq);
        event.putLong("timestamp", System.currentTimeMillis());
        synchronized (EVENTS) {
            while (EVENTS.size() >= MAX_EVENTS) {
                EVENTS.removeFirst();
            }
            EVENTS.addLast(event);
        }
        try {
            context.getContentResolver().notifyChange(TransportProvider.EVENTS_URI, null);
        } catch (RuntimeException ignored) {
        }
        return seq;
    }

    static Bundle poll(long afterSeq, boolean drain) {
        ArrayList<Bundle> out = new ArrayList<>();
        long lastSeq = SEQ.get();
        synchronized (EVENTS) {
            if (drain) {
                while (!EVENTS.isEmpty()) {
                    Bundle item = EVENTS.removeFirst();
                    if (item.getLong("seq") > afterSeq) {
                        out.add(new Bundle(item));
                    }
                }
            } else {
                for (Bundle item : EVENTS) {
                    if (item.getLong("seq") > afterSeq) {
                        out.add(new Bundle(item));
                    }
                }
            }
        }
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        result.putLong("last_seq", lastSeq);
        result.putParcelableArrayList("events", out);
        return result;
    }

    static void clear() {
        synchronized (EVENTS) {
            EVENTS.clear();
        }
    }
}
