package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Result;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** State of a pipeline stage (or of a whole build if it has no stages) as shown in the view. */
@Restricted(NoExternalUse.class)
public enum StageState {
    /** The stage waits for an agent (its {@code node} block is in the build queue). */
    WAITING,
    RUNNING,
    /** The stage waits for user input ({@code input} step). */
    PAUSED,
    SUCCESS,
    UNSTABLE,
    FAILED,
    ABORTED,
    SKIPPED,
    NOT_BUILT;

    /** Text of the badge. Kept as an upper-case code on purpose, matching {@code WAITING}. */
    @NonNull
    public String getLabel() {
        return name();
    }

    /** Localized explanation, used as tooltip. */
    @NonNull
    public String getDescription() {
        switch (this) {
            case WAITING:
                return Messages.StageState_WAITING();
            case RUNNING:
                return Messages.StageState_RUNNING();
            case PAUSED:
                return Messages.StageState_PAUSED();
            case SUCCESS:
                return Messages.StageState_SUCCESS();
            case UNSTABLE:
                return Messages.StageState_UNSTABLE();
            case FAILED:
                return Messages.StageState_FAILED();
            case ABORTED:
                return Messages.StageState_ABORTED();
            case SKIPPED:
                return Messages.StageState_SKIPPED();
            default:
                return Messages.StageState_NOT_BUILT();
        }
    }

    /** CSS modifier for the badge, see {@code pipeline-status.css}. */
    @NonNull
    public String getCssModifier() {
        return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }

    public boolean isActive() {
        return this == WAITING || this == RUNNING || this == PAUSED;
    }

    @NonNull
    static StageState of(@CheckForNull Result result) {
        if (result == null || result == Result.SUCCESS) {
            return SUCCESS;
        }
        if (result == Result.UNSTABLE) {
            return UNSTABLE;
        }
        if (result == Result.FAILURE) {
            return FAILED;
        }
        if (result == Result.ABORTED) {
            return ABORTED;
        }
        return NOT_BUILT;
    }

    /** Ordering used when several heads of a running build sit in the same stage. */
    int activePriority() {
        switch (this) {
            case PAUSED:
                return 3;
            case RUNNING:
                return 2;
            case WAITING:
                return 1;
            default:
                return 0;
        }
    }
}
