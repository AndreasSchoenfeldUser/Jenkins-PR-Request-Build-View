package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TopLevelItem;
import java.util.ArrayList;
import java.util.List;
import jenkins.branch.Branch;
import jenkins.branch.BranchProjectFactory;
import jenkins.branch.MultiBranchProject;
import jenkins.model.Jenkins;
import jenkins.scm.api.mixin.ChangeRequestSCMHead;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** Finds the pull request (change request) jobs of a multibranch project. */
@Restricted(NoExternalUse.class)
final class PullRequestJobs {

    private PullRequestJobs() {}

    /** Looks up a multibranch project by full name; {@code null} if missing or not readable. */
    @CheckForNull
    static MultiBranchProject<?, ?> find(@CheckForNull String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return null;
        }
        return Jenkins.get().getItemByFullName(fullName, MultiBranchProject.class);
    }

    /**
     * Children of the project whose branch head is a {@link ChangeRequestSCMHead}. This covers pull
     * requests of GitHub, Bitbucket, GitLab, Gitea etc. Only readable jobs are returned.
     *
     * @param includeClosed also return jobs of closed pull requests that the orphaned item strategy
     *     still keeps ({@link Branch.Dead}, the job is disabled)
     */
    @NonNull
    static <P extends Job<P, R> & TopLevelItem, R extends Run<P, R>> List<TopLevelItem> of(
            @NonNull MultiBranchProject<P, R> project, boolean includeClosed) {
        BranchProjectFactory<P, R> factory = project.getProjectFactory();
        List<TopLevelItem> result = new ArrayList<>();
        for (P job : project.getItems()) {
            if (!factory.isProject(job)) {
                continue;
            }
            Branch branch = factory.getBranch(job);
            if (!(branch.getHead() instanceof ChangeRequestSCMHead)) {
                continue;
            }
            if (!includeClosed && branch instanceof Branch.Dead) {
                continue;
            }
            result.add(job);
        }
        return result;
    }
}
