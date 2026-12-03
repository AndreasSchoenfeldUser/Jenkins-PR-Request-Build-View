package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Descriptor;
import hudson.model.ItemGroup;
import hudson.model.Job;
import hudson.model.ListView;
import hudson.model.Run;
import hudson.model.TopLevelItem;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.views.BuildButtonColumn;
import hudson.views.JobColumn;
import hudson.views.LastDurationColumn;
import hudson.views.ListViewColumn;
import hudson.views.StatusColumn;
import hudson.views.WeatherColumn;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.branch.MultiBranchProject;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;

/**
 * A view showing the pull request jobs of one configured multibranch project, optionally together
 * with selected branch jobs, sorted by the start time of their last build (newest first by default).
 *
 * <p>The jobs are not selected by hand: {@link #getItems()} always mirrors the pull request
 * children of {@link #getMultibranchProject()} and the branches matching {@link
 * #getBranchIncludes()}, so new pull requests appear and merged ones disappear automatically. Columns are inherited from {@link ListView}; new views start with
 * {@link LastBuildStartColumn} and {@link PipelineStatusColumn}, which shows {@code WAITING} for
 * queued jobs and the current stage with its state.
 */
public class JobQueueView extends ListView {

    private static final Logger LOGGER = Logger.getLogger(JobQueueView.class.getName());

    static final int DEFAULT_REFRESH_SECONDS = 10;

    /** Full name of the multibranch project whose pull request jobs are shown. */
    @CheckForNull
    private String multibranchProject;

    /**
     * Space separated wildcard patterns of the branches shown besides the pull requests, e.g. {@code
     * master release/*}. {@code null} (Java and XStream default): no branches.
     */
    @CheckForNull
    private String branchIncludes;

    /**
     * {@code false} (Java and XStream default): jobs of closed pull requests and deleted branches kept
     * by the orphan strategy are hidden.
     */
    private boolean showClosedPullRequests;

    /** {@code false} (Java and XStream default) means newest first. */
    private boolean oldestFirst;

    /** {@code null} means {@link #DEFAULT_REFRESH_SECONDS}. */
    @CheckForNull
    private Integer refreshSeconds;

    @DataBoundConstructor
    public JobQueueView(String name) {
        super(name);
        try {
            getColumns().replaceBy(createDefaultColumns());
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Could not set default columns of view " + name, e);
        }
    }

    @NonNull
    static List<ListViewColumn> createDefaultColumns() {
        return List.of(
                new StatusColumn(),
                new WeatherColumn(),
                new JobColumn(),
                new LastBuildStartColumn(),
                new CurrentBuildsColumn(),
                new PipelineStatusColumn(),
                new LastDurationColumn(),
                new BuildButtonColumn());
    }

    // ---------------------------------------------------------------- data model

    /**
     * The pull request jobs and the matching branch jobs of the configured multibranch project, empty
     * if none is configured.
     */
    @NonNull
    @Override
    public List<TopLevelItem> getItems() {
        MultiBranchProject<?, ?> project = getMultibranchProjectItem();
        return project == null
                ? new ArrayList<>()
                : MultibranchJobs.of(project, MultibranchJobs.branchPattern(branchIncludes), showClosedPullRequests);
    }

    @Override
    public boolean contains(TopLevelItem item) {
        return getItems().contains(item);
    }

    /** The configured multibranch project, {@code null} if not set, missing or not readable. */
    @CheckForNull
    public MultiBranchProject<?, ?> getMultibranchProjectItem() {
        return MultibranchJobs.find(multibranchProject);
    }

    /** Item group the job names are shown relative to: the multibranch project, so names read "PR-1". */
    @NonNull
    public ItemGroup<?> getDisplayItemGroup() {
        MultiBranchProject<?, ?> project = getMultibranchProjectItem();
        return project != null ? project : getOwner().getItemGroup();
    }

    /** Text shown instead of the table when there is nothing to list. */
    @NonNull
    public String getEmptyMessage() {
        if (multibranchProject == null) {
            return Messages.JobQueueView_noMultibranchConfigured();
        }
        MultiBranchProject<?, ?> project = getMultibranchProjectItem();
        if (project == null) {
            return Messages.JobQueueView_multibranchNotFound(multibranchProject);
        }
        return branchIncludes == null
                ? Messages.JobQueueView_noPullRequests(project.getFullDisplayName())
                : Messages.JobQueueView_noPullRequestsOrBranches(project.getFullDisplayName(), branchIncludes);
    }

    /** The items of this view, ordered by the start time of their last build. */
    @NonNull
    public List<TopLevelItem> getSortedItems() {
        List<TopLevelItem> items = new ArrayList<>(getItems());
        items.sort(comparator(oldestFirst));
        return items;
    }

    /** Jobs without builds always come last, ties are ordered by name. */
    @NonNull
    static Comparator<TopLevelItem> comparator(boolean oldestFirst) {
        Comparator<TopLevelItem> byStart = Comparator.comparingLong(JobQueueView::lastStart);
        if (!oldestFirst) {
            byStart = byStart.reversed();
        }
        return Comparator.comparing((TopLevelItem i) -> lastStart(i) == NO_BUILD)
                .thenComparing(byStart)
                .thenComparing(TopLevelItem::getFullName, String.CASE_INSENSITIVE_ORDER);
    }

    private static final long NO_BUILD = Long.MIN_VALUE;

    private static long lastStart(TopLevelItem item) {
        if (item instanceof Job) {
            Run<?, ?> last = ((Job<?, ?>) item).getLastBuild();
            if (last != null) {
                return last.getStartTimeInMillis();
            }
        }
        return NO_BUILD;
    }

    // ---------------------------------------------------------------- configuration

    @CheckForNull
    public String getMultibranchProject() {
        return multibranchProject;
    }

    @DataBoundSetter
    public void setMultibranchProject(@CheckForNull String multibranchProject) {
        this.multibranchProject = Util.fixEmptyAndTrim(multibranchProject);
    }

    @CheckForNull
    public String getBranchIncludes() {
        return branchIncludes;
    }

    @DataBoundSetter
    public void setBranchIncludes(@CheckForNull String branchIncludes) {
        String trimmed = Util.fixEmptyAndTrim(branchIncludes);
        this.branchIncludes = trimmed == null ? null : String.join(" ", trimmed.split("\\s+"));
    }

    public boolean isShowClosedPullRequests() {
        return showClosedPullRequests;
    }

    @DataBoundSetter
    public void setShowClosedPullRequests(boolean showClosedPullRequests) {
        this.showClosedPullRequests = showClosedPullRequests;
    }

    public boolean isOldestFirst() {
        return oldestFirst;
    }

    @DataBoundSetter
    public void setOldestFirst(boolean oldestFirst) {
        this.oldestFirst = oldestFirst;
    }

    /** Seconds between automatic refreshes of the table; {@code 0} disables it. */
    public int getRefreshSeconds() {
        return refreshSeconds == null ? DEFAULT_REFRESH_SECONDS : refreshSeconds;
    }

    @DataBoundSetter
    public void setRefreshSeconds(int refreshSeconds) {
        this.refreshSeconds = Math.max(0, refreshSeconds);
    }

    @Override
    protected void submit(StaplerRequest2 req) throws IOException, ServletException, Descriptor.FormException {
        // ListView: columns (the job selection is not part of our form and therefore cleared)
        super.submit(req);
        JSONObject json = req.getSubmittedForm();
        setMultibranchProject(json.optString("multibranchProject", null));
        setBranchIncludes(json.optString("branchIncludes", null));
        setShowClosedPullRequests(json.optBoolean("showClosedPullRequests", false));
        setOldestFirst(json.optBoolean("oldestFirst", false));
        setRefreshSeconds(json.optInt("refreshSeconds", DEFAULT_REFRESH_SECONDS));
    }

    // ---------------------------------------------------------------- descriptor

    @Extension
    @Symbol("jobQueue")
    public static final class DescriptorImpl extends ListView.DescriptorImpl {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.JobQueueView_displayName();
        }

        /** All multibranch projects the current user can see, by full name. */
        public ListBoxModel doFillMultibranchProjectItems() {
            ListBoxModel model = new ListBoxModel();
            model.add(Messages.JobQueueView_selectMultibranch(), "");
            List<MultiBranchProject> projects = new ArrayList<>(Jenkins.get().getAllItems(MultiBranchProject.class));
            projects.sort(Comparator.comparing(MultiBranchProject::getFullName, String.CASE_INSENSITIVE_ORDER));
            for (MultiBranchProject<?, ?> project : projects) {
                model.add(project.getFullDisplayName(), project.getFullName());
            }
            return model;
        }

        public FormValidation doCheckMultibranchProject(@QueryParameter String value) {
            String name = Util.fixEmptyAndTrim(value);
            if (name == null) {
                return FormValidation.warning(Messages.JobQueueView_noMultibranchConfigured());
            }
            return MultibranchJobs.find(name) == null
                    ? FormValidation.error(Messages.JobQueueView_multibranchNotFound(name))
                    : FormValidation.ok();
        }

        public FormValidation doCheckRefreshSeconds(@QueryParameter String value) {
            try {
                int seconds = Integer.parseInt(Util.fixNull(value).trim());
                return seconds < 0
                        ? FormValidation.error(Messages.JobQueueView_refreshNegative())
                        : FormValidation.ok();
            } catch (NumberFormatException e) {
                return FormValidation.error(Messages.JobQueueView_refreshNotANumber());
            }
        }
    }
}
