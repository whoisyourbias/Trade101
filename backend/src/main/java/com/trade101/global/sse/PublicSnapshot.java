package com.trade101.global.sse;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Set;

/** 공용 초기 전송 중에만 종목·상태별 마지막 변동을 보존한다. */
final class PublicSnapshot {
    private final ArrayDeque<byte[]> initial = new ArrayDeque<>();
    private final LinkedHashMap<String, byte[]> pending = new LinkedHashMap<>();
    private boolean ready;
    private boolean done;

    synchronized void add(byte[] frame) {
        initial.add(frame);
    }

    synchronized void finish() {
        ready = true;
    }

    synchronized void retain(Set<String> codes) {
        pending.keySet().removeIf(key -> key.startsWith("stock:") && !codes.contains(key.substring(6)));
    }

    synchronized boolean merge(String key, byte[] frame) {
        if (done) {
            return false;
        }
        pending.put(key, frame);
        return true;
    }

    synchronized byte[] poll() {
        if (!ready || done) {
            return null;
        }
        if (!initial.isEmpty()) {
            return initial.remove();
        }
        if (!pending.isEmpty()) {
            return pending.remove(pending.keySet().iterator().next());
        }
        done = true;
        return null;
    }
}
