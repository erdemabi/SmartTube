package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * MOD: keeps every subtitle line on screen long enough to be read.<br/>
 * Auto-translated YouTube subs often arrive in very short cues, so a line may disappear
 * before it can be read. Here a line that the player removes stays visible until its
 * minimum reading time has passed. If a new line arrives meanwhile, the old one stays
 * above it (max {@link #MAX_LINES} lines), like YouTube's own roll-up captions.<br/>
 * Pure Java (no Android classes) so it can be unit tested on a plain JVM.
 */
public final class SubtitleHold {
    static final long BASE_MS = 1_000;
    static final long PER_CHAR_MS = 60;
    static final long MIN_MS = 2_000;
    static final long MAX_MS = 7_000;
    static final int MAX_LINES = 2;

    private static final class Line {
        final String text;
        final long shownAt;
        boolean active = true;
        long until;

        Line(String text, long shownAt) {
            this.text = text;
            this.shownAt = shownAt;
        }
    }

    private final List<Line> mLines = new ArrayList<>();

    static long holdMs(String text) {
        long ms = BASE_MS + PER_CHAR_MS * text.length();
        return Math.max(MIN_MS, Math.min(MAX_MS, ms));
    }

    /**
     * Call on every player cue change.
     * @param texts current cue texts reported by the player (may be empty)
     * @param now monotonic time in ms
     * @return lines to display, oldest first
     */
    public List<String> update(List<String> texts, long now) {
        List<String> current = new ArrayList<>();
        if (texts != null) {
            for (String t : texts) {
                if (t == null) {
                    continue;
                }
                String s = t.trim();
                if (!s.isEmpty() && !current.contains(s)) {
                    current.add(s);
                }
            }
        }

        // Lines the player no longer shows start their reading-time countdown
        for (Line line : mLines) {
            if (line.active && !current.contains(line.text)) {
                line.active = false;
                line.until = Math.max(line.shownAt + holdMs(line.text), now);
            }
        }

        for (String s : current) {
            Line existing = find(s);
            if (existing != null) {
                existing.active = true;
                continue;
            }
            // A growing/repeated line replaces the old copy instead of stacking duplicates
            for (Iterator<Line> it = mLines.iterator(); it.hasNext(); ) {
                Line old = it.next();
                if (!old.active && (s.contains(old.text) || old.text.contains(s))) {
                    it.remove();
                }
            }
            mLines.add(new Line(s, now));
        }

        return expire(now);
    }

    /**
     * Drops lines whose reading time is over.
     * @return lines to display, oldest first
     */
    public List<String> expire(long now) {
        for (Iterator<Line> it = mLines.iterator(); it.hasNext(); ) {
            Line line = it.next();
            if (!line.active && line.until <= now) {
                it.remove();
            }
        }

        // Too many lines: drop the oldest finished ones first
        while (mLines.size() > MAX_LINES && removeOldestInactive()) {
            // repeat
        }

        List<String> result = new ArrayList<>();
        for (Line line : mLines) {
            result.add(line.text);
        }
        return result;
    }

    /**
     * @return time (ms) when the next held line expires, or -1 if none is waiting
     */
    public long nextExpiry() {
        long next = -1;
        for (Line line : mLines) {
            if (!line.active && (next == -1 || line.until < next)) {
                next = line.until;
            }
        }
        return next;
    }

    public void clear() {
        mLines.clear();
    }

    private boolean removeOldestInactive() {
        for (Iterator<Line> it = mLines.iterator(); it.hasNext(); ) {
            if (!it.next().active) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    private Line find(String text) {
        for (Line line : mLines) {
            if (line.text.equals(text)) {
                return line;
            }
        }
        return null;
    }
}
