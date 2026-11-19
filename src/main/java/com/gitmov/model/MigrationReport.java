package com.gitmov.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MigrationReport {
    private final Instant startedAt = Instant.now();
    private final List<String> events = new ArrayList<String>();

    public synchronized void addEvent(String event) {
        events.add(Instant.now() + " " + event);
    }

    public synchronized List<String> getEvents() {
        return Collections.unmodifiableList(new ArrayList<String>(events));
    }

    public synchronized void clearEvents() {
        events.clear();
    }
    public synchronized void restoreEvents(Iterable<String> restored) {
        events.clear();
        if (restored != null) for (String event : restored) if (event != null) events.add(event);
    }
    public Instant getStartedAt() { return startedAt; }
}
