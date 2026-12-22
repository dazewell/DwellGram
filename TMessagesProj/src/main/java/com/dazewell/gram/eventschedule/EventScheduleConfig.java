package com.dazewell.gram.eventschedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable trigger definition captured from the "Send on event" controls.
 *
 * <p>Contains only user-selected matching configuration and no per-message state. It is used by
 * both single-message edit arm/disarm flows and bulk arming. {@code null} still means "trigger
 * left Off".
 */
public final class EventScheduleConfig {

    public final int types;
    public final List<String> patterns;
    public final boolean regex;
    public final int delaySeconds;
    /** "Cancel on reply": a match moves the message far ahead instead of sending it. */
    public final boolean cancel;

    public EventScheduleConfig(int types, List<String> patterns, boolean regex, int delaySeconds, boolean cancel) {
        this.types = types;
        this.patterns = Collections.unmodifiableList(
                new ArrayList<>(patterns == null ? Collections.emptyList() : patterns));
        this.regex = regex;
        this.delaySeconds = delaySeconds;
        this.cancel = cancel;
    }
}
