package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TopLevelItem;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.regex.Pattern;
import jenkins.branch.Branch;
import jenkins.branch.BranchProjectFactory;
import jenkins.branch.MultiBranchProject;
import jenkins.model.Jenkins;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.mixin.ChangeRequestSCMHead;
import jenkins.scm.api.mixin.TagSCMHead;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** Finds the pull request (change request) jobs and selected branch jobs of a multibranch project. */
@Restricted(NoExternalUse.class)
final class MultibranchJobs {

    private MultibranchJobs() {}

    /** Looks up a multibranch project by full name; {@code null} if missing or not readable. */
    @CheckForNull
    static MultiBranchProject<?, ?> find(@CheckForNull String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return null;
        }
        return Jenkins.get().getItemByFullName(fullName, MultiBranchProject.class);
    }

    /**
     * Children of the project whose branch head is a {@link ChangeRequestSCMHead} (pull requests of
     * GitHub, Bitbucket, GitLab, Gitea etc.), plus the branch jobs whose branch name matches {@code
     * branches}. Tags are never returned. Only readable jobs are returned.
     *
     * @param branches pattern from {@link #branchPattern(String)}; {@code null} means no branches
     * @param includeClosed also return jobs of closed pull requests and deleted branches that the
     *     orphaned item strategy still keeps ({@link Branch.Dead}, the job is disabled)
     */
    @NonNull
    static <P extends Job<P, R> & TopLevelItem, R extends Run<P, R>> List<TopLevelItem> of(
            @NonNull MultiBranchProject<P, R> project, @CheckForNull Pattern branches, boolean includeClosed) {
        BranchProjectFactory<P, R> factory = project.getProjectFactory();
        List<TopLevelItem> result = new ArrayList<>();
        for (P job : project.getItems()) {
            if (!factory.isProject(job)) {
                continue;
            }
            Branch branch = factory.getBranch(job);
            if (!isIncluded(branch.getHead(), branches)) {
                continue;
            }
            if (!includeClosed && branch instanceof Branch.Dead) {
                continue;
            }
            result.add(job);
        }
        return result;
    }

    private static boolean isIncluded(@NonNull SCMHead head, @CheckForNull Pattern branches) {
        if (head instanceof ChangeRequestSCMHead) {
            return true;
        }
        if (head instanceof TagSCMHead || branches == null) {
            return false;
        }
        return branches.matcher(head.getName()).matches();
    }

    /**
     * Compiles space separated wildcard patterns such as {@code master release/*} into one regular
     * expression. {@code *} matches any characters including {@code /}, everything else literally
     * (case-sensitive). Returns {@code null} if there is no pattern.
     */
    @CheckForNull
    static Pattern branchPattern(@CheckForNull String includes) {
        if (includes == null || includes.isBlank()) {
            return null;
        }
        StringJoiner alternatives = new StringJoiner("|");
        for (String wildcard : includes.trim().split("\\s+")) {
            StringJoiner regex = new StringJoiner(".*", "(?:", ")");
            for (String literal : wildcard.split("\\*", -1)) {
                regex.add(literal.isEmpty() ? "" : Pattern.quote(literal));
            }
            alternatives.add(regex.toString());
        }
        return Pattern.compile(alternatives.toString());
    }
}
