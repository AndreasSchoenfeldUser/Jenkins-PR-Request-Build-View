package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Display model of one stage: its name, state and how long it ran (or has been running).
 *
 * <p>{@link #getName()} is {@code null} when the build has no (current) stage, e.g. a running
 * pipeline that has not entered its first stage yet, or a non-pipeline build.
 */
@Restricted(NoExternalUse.class)
public final class StageInfo {

    @CheckForNull
    private final String name;

    @NonNull
    private final StageState state;

    /** Milliseconds, {@code -1} if unknown. */
    private final long durationMillis;

    StageInfo(@CheckForNull String name, @NonNull StageState state, long durationMillis) {
        this.name = name;
        this.state = state;
        this.durationMillis = durationMillis;
    }

    @CheckForNull
    public String getName() {
        return name;
    }

    @NonNull
    public StageState getState() {
        return state;
    }

    public long getDurationMillis() {
        return durationMillis;
    }

    /** Human readable duration, empty if unknown. */
    @NonNull
    public String getDurationString() {
        return durationMillis < 0 ? "" : Util.getTimeSpanString(durationMillis);
    }

    @Override
    public String toString() {
        return name + " " + state + " " + durationMillis + "ms";
    }
}
