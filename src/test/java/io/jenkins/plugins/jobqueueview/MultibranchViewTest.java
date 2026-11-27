package io.jenkins.plugins.jobqueueview;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.hudson.plugins.folder.computed.DefaultOrphanedItemStrategy;
import hudson.model.Queue;
import hudson.model.TopLevelItem;
import hudson.util.ListBoxModel;
import java.util.List;
import java.util.stream.Collectors;
import jenkins.branch.BranchSource;
import jenkins.branch.DefaultBranchPropertyStrategy;
import jenkins.scm.api.mixin.ChangeRequestCheckoutStrategy;
import jenkins.scm.impl.mock.MockSCMController;
import jenkins.scm.impl.mock.MockSCMDiscoverBranches;
import jenkins.scm.impl.mock.MockSCMDiscoverChangeRequests;
import jenkins.scm.impl.mock.MockSCMDiscoverTags;
import jenkins.scm.impl.mock.MockSCMSource;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class MultibranchViewTest {

    private static final String JENKINSFILE = "stage('Build') { echo 'build' }\nstage('Test') { echo 'test' }";

    private JenkinsRule j;
    private MockSCMController scm;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        PipelineStageAnalyzer.clearCache();
        scm = MockSCMController.create();
        scm.createRepository("repo");
        scm.addFile("repo", "master", "init", "Jenkinsfile", JENKINSFILE.getBytes(UTF_8));
    }

    @AfterEach
    void tearDown() {
        scm.close();
    }

    @Test
    void showsOnlyPullRequestJobsOfTheConfiguredProject() throws Exception {
        scm.openChangeRequest("repo", "master");
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        multibranch("other"); // its pull request jobs must not show up
        assertNotNull(mp.getItem("master"), "branch job exists but is not a pull request");

        JobQueueView view = view("prs", "mp");

        assertEquals(List.of("CR-1", "CR-2"), sortedNames(view.getItems()));
        assertTrue(view.contains((TopLevelItem) mp.getItem("CR-1")));
        assertFalse(view.contains((TopLevelItem) mp.getItem("master")));
    }

    @Test
    void newPullRequestsAppearAfterIndexing() throws Exception {
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        JobQueueView view = view("prs", "mp");
        assertEquals(List.of("CR-1"), sortedNames(view.getItems()));

        scm.openChangeRequest("repo", "master");
        index(mp);

        assertEquals(List.of("CR-1", "CR-2"), sortedNames(view.getItems()));
    }

    @Test
    void closedPullRequestsAreHiddenUnlessConfigured() throws Exception {
        Integer first = scm.openChangeRequest("repo", "master");
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        mp.setOrphanedItemStrategy(new DefaultOrphanedItemStrategy(false, "", "")); // keep dead jobs
        JobQueueView view = view("prs", "mp");

        scm.closeChangeRequest("repo", first);
        index(mp);
        assertNotNull(mp.getItem("CR-" + first), "job of the closed pull request is kept");

        assertEquals(List.of("CR-2"), sortedNames(view.getItems()));
        view.setShowClosedPullRequests(true);
        assertEquals(List.of("CR-1", "CR-2"), sortedNames(view.getItems()));
    }

    @Test
    void branchesMatchingThePatternAreShown() throws Exception {
        scm.openChangeRequest("repo", "master");
        scm.cloneBranch("repo", "master", "release/1.0");
        scm.cloneBranch("repo", "master", "feature-x");
        scm.createTag("repo", "master", "v1");
        WorkflowMultiBranchProject mp = multibranch("mp");
        assertNotNull(mp.getItem("v1"), "tag job exists");
        JobQueueView view = view("prs", "mp");
        assertEquals(List.of("CR-1"), sortedNames(view.getItems()), "default: pull requests only");

        view.setBranchIncludes(" master   release/* ");
        assertEquals("master release/*", view.getBranchIncludes());
        assertEquals(List.of("CR-1", "master", "release%2F1.0"), sortedNames(view.getItems()));
        assertTrue(view.contains((TopLevelItem) mp.getItem("master")));

        view.setBranchIncludes("*");
        assertEquals(
                List.of("CR-1", "feature-x", "master", "release%2F1.0"),
                sortedNames(view.getItems()),
                "all branches, but never tags");

        view.setBranchIncludes("");
        assertEquals(null, view.getBranchIncludes());
        assertEquals(List.of("CR-1"), sortedNames(view.getItems()));
    }

    @Test
    void deletedBranchesAreHiddenUnlessConfigured() throws Exception {
        scm.cloneBranch("repo", "master", "feature-x");
        WorkflowMultiBranchProject mp = multibranch("mp");
        mp.setOrphanedItemStrategy(new DefaultOrphanedItemStrategy(false, "", "")); // keep dead jobs
        JobQueueView view = view("prs", "mp");
        view.setBranchIncludes("*");

        scm.deleteBranch("repo", "feature-x");
        index(mp);
        assertNotNull(mp.getItem("feature-x"), "job of the deleted branch is kept");

        assertEquals(List.of("master"), sortedNames(view.getItems()));
        view.setShowClosedPullRequests(true);
        assertEquals(List.of("feature-x", "master"), sortedNames(view.getItems()));
    }

    @Test
    void sortedByStartOfLastBuild() throws Exception {
        scm.openChangeRequest("repo", "master");
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        Thread.sleep(20);
        j.buildAndAssertSuccess(mp.getItem("CR-1"));
        JobQueueView view = view("prs", "mp");

        assertEquals(List.of("CR-1", "CR-2"), names(view.getSortedItems()));
        j.buildAndAssertSuccess(mp.getItem("CR-2"));
        assertEquals(List.of("CR-2", "CR-1"), names(view.getSortedItems()));
        view.setOldestFirst(true);
        assertEquals(List.of("CR-1", "CR-2"), names(view.getSortedItems()));
    }

    @Test
    void followsRenamedMultibranchProject() throws Exception {
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        JobQueueView view = view("prs", "mp");

        mp.renameTo("renamed");

        assertEquals("renamed", view.getMultibranchProject());
        assertEquals(List.of("CR-1"), sortedNames(view.getItems()));
    }

    @Test
    void emptyMessages() throws Exception {
        JobQueueView view = view("prs", null);
        assertTrue(view.getItems().isEmpty());
        assertEquals(Messages.JobQueueView_noMultibranchConfigured(), view.getEmptyMessage());

        view.setMultibranchProject("missing");
        assertEquals(Messages.JobQueueView_multibranchNotFound("missing"), view.getEmptyMessage());

        multibranch("mp");
        view.setMultibranchProject("mp");
        assertTrue(view.getItems().isEmpty(), "only the master branch, no pull requests");
        assertEquals(Messages.JobQueueView_noPullRequests("mp"), view.getEmptyMessage());

        view.setBranchIncludes("release/*");
        assertTrue(view.getItems().isEmpty());
        assertEquals(Messages.JobQueueView_noPullRequestsOrBranches("mp", "release/*"), view.getEmptyMessage());
    }

    @Test
    void selectListsMultibranchProjects() throws Exception {
        multibranch("mp");
        j.createProject(WorkflowJob.class, "plain");
        ListBoxModel options =
                j.jenkins.getDescriptorByType(JobQueueView.DescriptorImpl.class).doFillMultibranchProjectItems();
        List<String> values = options.stream().map(o -> o.value).collect(Collectors.toList());
        assertEquals(List.of("", "mp"), values);
    }

    @Test
    void pageShowsPullRequestsWithWaitingAndStage() throws Exception {
        scm.openChangeRequest("repo", "master");
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        JobQueueView view = view("prs", "mp");
        Queue.Item item =
                j.jenkins.getQueue().schedule2(mp.getItem("CR-2"), 3600).getItem();

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            for (String path : List.of(view.getUrl(), view.getUrl() + "ajaxTable")) {
                // the bare fragment has no Jenkins JS, the build button adjunct would fail there
                wc.getOptions().setJavaScriptEnabled(!path.endsWith("ajaxTable"));
                HtmlPage page = wc.goTo(path);
                String text = page.asNormalizedText();
                assertTrue(text.contains("CR-1") && text.contains("CR-2"), text);
                assertFalse(text.contains("master"), "branches are not shown: " + text);
                assertTrue(text.contains("WAITING"), text);
                assertTrue(text.contains("Test") && text.contains("SUCCESS"), text);
            }
        } finally {
            j.jenkins.getQueue().cancel(item);
        }
    }

    @Test
    void pageShowsSelectedBranch() throws Exception {
        scm.openChangeRequest("repo", "master");
        WorkflowMultiBranchProject mp = multibranch("mp");
        JobQueueView view = view("prs", "mp");
        view.setBranchIncludes("master");

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            String text = wc.goTo(view.getUrl()).asNormalizedText();
            assertTrue(text.contains("CR-1") && text.contains("master"), text);
            assertNotNull(mp.getItem("master"));
        }
    }

    @Test
    void configRoundtrip() throws Exception {
        multibranch("mp");
        JobQueueView view = view("cfg", "mp");
        view.setBranchIncludes("master release/*");
        view.setShowClosedPullRequests(true);
        view.setOldestFirst(true);
        view.setRefreshSeconds(5);

        j.configRoundtrip(view);

        JobQueueView reloaded = (JobQueueView) j.jenkins.getView("cfg");
        assertEquals("mp", reloaded.getMultibranchProject());
        assertEquals("master release/*", reloaded.getBranchIncludes());
        assertTrue(reloaded.isShowClosedPullRequests());
        assertTrue(reloaded.isOldestFirst());
        assertEquals(5, reloaded.getRefreshSeconds());
        assertTrue(reloaded.getColumns().stream().anyMatch(c -> c instanceof PipelineStatusColumn));
    }

    // ---------------------------------------------------------------- helpers

    private WorkflowMultiBranchProject multibranch(String name) throws Exception {
        WorkflowMultiBranchProject mp = j.createProject(WorkflowMultiBranchProject.class, name);
        BranchSource source = new BranchSource(new MockSCMSource(
                scm,
                "repo",
                new MockSCMDiscoverBranches(),
                new MockSCMDiscoverTags(),
                new MockSCMDiscoverChangeRequests(ChangeRequestCheckoutStrategy.HEAD)));
        source.setStrategy(new DefaultBranchPropertyStrategy(null));
        mp.getSourcesList().add(source);
        index(mp);
        return mp;
    }

    private void index(WorkflowMultiBranchProject mp) throws Exception {
        mp.scheduleBuild2(0).getFuture().get();
        j.waitUntilNoActivity();
    }

    private JobQueueView view(String name, String multibranch) throws Exception {
        JobQueueView view = new JobQueueView(name);
        view.setMultibranchProject(multibranch);
        j.jenkins.addView(view);
        return view;
    }

    private static List<String> names(List<TopLevelItem> items) {
        return items.stream().map(TopLevelItem::getName).collect(Collectors.toList());
    }

    private static List<String> sortedNames(List<TopLevelItem> items) {
        return names(items).stream().sorted().collect(Collectors.toList());
    }
}
