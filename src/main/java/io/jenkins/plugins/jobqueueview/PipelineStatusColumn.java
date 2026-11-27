package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Item;
import hudson.model.Job;
import hudson.views.ListViewColumn;
import hudson.views.ListViewColumnDescriptor;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;

/**
 * List view column showing {@code WAITING} for queued jobs and the current (or last) pipeline stage
 * with its state. Usable in every list view, preselected in {@link JobQueueView}.
 */
public class PipelineStatusColumn extends ListViewColumn {

    @DataBoundConstructor
    public PipelineStatusColumn() {}

    /** Called from {@code column.jelly}; {@code null} for items that are not jobs (folders). */
    public JobStatus getStatus(Item item) {
        return item instanceof Job ? JobStatus.of((Job<?, ?>) item) : null;
    }

    @Extension
    @Symbol("pipelineStatus")
    public static final class DescriptorImpl extends ListViewColumnDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.PipelineStatusColumn_displayName();
        }

        @Override
        public boolean shownByDefault() {
            return false;
        }
    }
}
