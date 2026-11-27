package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import hudson.views.ListViewColumn;
import hudson.views.ListViewColumnDescriptor;
import java.util.Date;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;

/** List view column with the start time of the last build, the sort key of {@link JobQueueView}. */
public class LastBuildStartColumn extends ListViewColumn {

    @DataBoundConstructor
    public LastBuildStartColumn() {}

    @CheckForNull
    public Run<?, ?> getLastBuild(Item item) {
        return item instanceof Job ? ((Job<?, ?>) item).getLastBuild() : null;
    }

    /** Time since the build started, e.g. "3 min 2 sec". */
    @NonNull
    public String getStartedAgo(@NonNull Run<?, ?> run) {
        return Util.getTimeSpanString(Math.max(0, System.currentTimeMillis() - run.getStartTimeInMillis()));
    }

    @NonNull
    public Date getStartDate(@NonNull Run<?, ?> run) {
        return new Date(run.getStartTimeInMillis());
    }

    @Extension
    @Symbol("lastBuildStart")
    public static final class DescriptorImpl extends ListViewColumnDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.LastBuildStartColumn_displayName();
        }

        @Override
        public boolean shownByDefault() {
            return false;
        }
    }
}
