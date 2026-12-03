package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import hudson.views.ListViewColumn;
import hudson.views.ListViewColumnDescriptor;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;

/**
 * List view column with the start time of the builds that are running right now, newest first.
 * Unlike {@link LastBuildStartColumn} it shows every running build (concurrent builds of one job)
 * and nothing once they have finished.
 */
public class CurrentBuildsColumn extends ListViewColumn {

    /** At most this many running builds are listed per job, the rest is summarised as "+ n more". */
    static final int MAX_SHOWN = 5;

    @DataBoundConstructor
    public CurrentBuildsColumn() {}

    /** Called from {@code column.jelly}; empty for items that are not jobs or have no running build. */
    @NonNull
    public Running getRunning(Item item) {
        return item instanceof Job ? Running.of((Job<?, ?>) item) : Running.NONE;
    }

    /** The running builds of one job, newest first. */
    public static final class Running {

        static final Running NONE = new Running(Collections.emptyList(), 0);

        private final List<Run<?, ?>> shown;
        private final int hidden;

        private Running(List<Run<?, ?>> shown, int hidden) {
            this.shown = shown;
            this.hidden = hidden;
        }

        @NonNull
        static Running of(@NonNull Job<?, ?> job) {
            List<Run<?, ?>> shown = new ArrayList<>();
            int hidden = 0;
            Run<?, ?> last = job.getLastBuild();
            // getPreviousBuildInProgress() skips completed builds without loading the whole history
            Run<?, ?> run = last != null && !last.isBuilding() ? last.getPreviousBuildInProgress() : last;
            while (run != null) {
                if (shown.size() < MAX_SHOWN) {
                    shown.add(run);
                } else {
                    hidden++;
                }
                run = run.getPreviousBuildInProgress();
            }
            return shown.isEmpty() ? NONE : new Running(shown, hidden);
        }

        @NonNull
        public List<Run<?, ?>> getBuilds() {
            return shown;
        }

        /** Running builds beyond {@link #MAX_SHOWN}. */
        public int getHiddenCount() {
            return hidden;
        }

        public boolean isNone() {
            return shown.isEmpty();
        }

        /** Sort key of the cell: start of the newest running build, {@code 0} if none. */
        public long getSortKey() {
            return shown.isEmpty() ? 0 : shown.get(0).getStartTimeInMillis();
        }

        @NonNull
        public Date getStartDate(@NonNull Run<?, ?> run) {
            return new Date(run.getStartTimeInMillis());
        }

        /** Builds started today show the time only, older ones date and time. */
        public boolean isStartedToday(@NonNull Run<?, ?> run) {
            ZoneId zone = ZoneId.systemDefault();
            return LocalDate.ofInstant(Instant.ofEpochMilli(run.getStartTimeInMillis()), zone)
                    .equals(LocalDate.now(zone));
        }

        /** Time the build has been running, e.g. "3 min 2 sec". */
        @NonNull
        public String getRunningFor(@NonNull Run<?, ?> run) {
            return Util.getTimeSpanString(Math.max(0, System.currentTimeMillis() - run.getStartTimeInMillis()));
        }
    }

    @Extension
    @Symbol("currentBuilds")
    public static final class DescriptorImpl extends ListViewColumnDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.CurrentBuildsColumn_displayName();
        }

        @Override
        public boolean shownByDefault() {
            return false;
        }
    }
}
