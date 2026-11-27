package io.jenkins.plugins.jobqueueview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Queue;
import hudson.model.Result;
import hudson.model.TopLevelItem;
import hudson.views.ListViewColumn;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class JobStatusTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        PipelineStageAnalyzer.clearCache();
    }

    // ---------------------------------------------------------------- sorting

    @Test
    void sortsByStartOfLastBuild() throws Exception {
        WorkflowJob a = pipeline("a", "echo 'a'");
        WorkflowJob b = pipeline("b", "echo 'b'");
        WorkflowJob c = pipeline("c", "echo 'c'");
        pipeline("never-built", "echo 'n'");
        j.buildAndAssertSuccess(b);
        Thread.sleep(20);
        j.buildAndAssertSuccess(a);
        Thread.sleep(20);
        j.buildAndAssertSuccess(c);

        List<TopLevelItem> items = new ArrayList<>(j.jenkins.getItems());
        items.sort(JobQueueView.comparator(false));
        assertEquals(List.of("c", "a", "b", "never-built"), names(items));

        items.sort(JobQueueView.comparator(true));
        assertEquals(List.of("b", "a", "c", "never-built"), names(items));
    }

    // ---------------------------------------------------------------- waiting

    @Test
    void queuedJobIsWaiting() throws Exception {
        WorkflowJob p = pipeline("queued", "echo 'x'");
        Queue.Item item = j.jenkins.getQueue().schedule2(p, 3600).getItem();
        assertNotNull(item);
        try {
            JobStatus status = JobStatus.of(p);
            assertTrue(status.isWaiting());
            assertNotNull(status.getWaitingReason());
            assertFalse(status.isHasBuilds());
            assertTrue(status.getStages().isEmpty());
        } finally {
            j.jenkins.getQueue().cancel(item);
        }
    }

    @Test
    void stageWaitingForAgentIsWaiting() throws Exception {
        WorkflowJob p = pipeline("no-agent", "stage('Build') { node('no-such-label') { echo 'x' } }");
        WorkflowRun b = p.scheduleBuild2(0).waitForStart();
        waitUntil(() -> j.jenkins.getQueue().getItems().length > 0);

        JobStatus status = JobStatus.of(p);
        assertTrue(status.isWaiting(), "node block in the queue counts as waiting");
        assertTrue(status.isBuilding());
        assertStage(status.getStages(), "Build", StageState.WAITING);

        b.doStop();
        j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(b));
    }

    @Test
    void declarativeWaitingForAgentBeforeFirstStageShowsWaitingOnce() throws Exception {
        WorkflowJob p = pipeline(
                "top-level-agent",
                "pipeline {\n agent { label 'no-such-label' }\n stages {\n stage('Build') { steps { echo 'b' } } } }");
        WorkflowRun b = p.scheduleBuild2(0).waitForStart();
        waitUntil(() -> j.jenkins.getQueue().getItems().length > 0);

        JobStatus status = JobStatus.of(p);
        assertTrue(status.isWaiting());
        assertTrue(status.getStages().isEmpty(), status.getStages().toString());

        b.doStop();
        j.waitForCompletion(b);
    }

    // ---------------------------------------------------------------- running builds

    @Test
    void runningStage() throws Exception {
        WorkflowJob p = pipeline("running", "stage('Build') { echo 'b' }\nstage('Test') { sleep 60 }");
        WorkflowRun b = p.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Sleeping for", b);

        JobStatus status = JobStatus.of(p);
        assertFalse(status.isWaiting());
        assertTrue(status.isBuilding());
        assertStage(status.getStages(), "Test", StageState.RUNNING);
        assertTrue(status.getStages().get(0).getDurationMillis() >= 0);

        b.doStop();
        j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(b));
        assertStage(JobStatus.of(p).getStages(), "Test", StageState.ABORTED);
    }

    @Test
    void stageWaitingForInputIsPaused() throws Exception {
        WorkflowJob p =
                pipeline("input", "stage('Build') { echo 'b' }\nstage('Approve') { input message: 'Continue?' }");
        WorkflowRun b = p.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Continue?", b);

        assertStage(JobStatus.of(p).getStages(), "Approve", StageState.PAUSED);

        b.doStop();
        j.waitForCompletion(b);
    }

    @Test
    void nestedStageWaitingForLockIsWaiting() throws Exception {
        String script = "pipeline {\n agent none\n stages {"
                + "\n stage('Test') {\n stages {"
                + "\n stage('prepare-test') { steps { echo 'p' } }"
                + "\n stage('run-test') {\n options { lock('run-test') }\n steps { sleep 60 } } } } } }";
        WorkflowJob holder = pipeline("lock-holder", script);
        WorkflowJob waiter = pipeline("lock-waiter", script);
        WorkflowRun a = holder.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Sleeping for", a);
        assertStage(JobStatus.of(holder).getStages(), "run-test", StageState.RUNNING);

        WorkflowRun b = waiter.scheduleBuild2(0).waitForStart();
        waitUntil(() -> JobStatus.of(waiter).getStages().stream()
                .anyMatch(s -> "run-test".equals(s.getName()) && s.getState() == StageState.WAITING));
        assertFalse(JobStatus.of(waiter).isWaiting(), "a lock is not a queue item");

        b.doStop();
        j.waitForCompletion(b);
        a.doStop();
        j.waitForCompletion(a);
    }

    @Test
    void completedNestedStagesShowLastSubStage() throws Exception {
        WorkflowJob p = pipeline(
                "nested",
                "pipeline {\n agent none\n stages {"
                        + "\n stage('Build') {\n stages {"
                        + "\n stage('prepare-build') { steps { echo 'p' } }"
                        + "\n stage('run-build') { steps { echo 'r' } } } }"
                        + "\n stage('Test') {\n stages {"
                        + "\n stage('prepare-test') { steps { echo 'p' } }"
                        + "\n stage('run-test') { steps { echo 'r' } } } } } }");
        j.buildAndAssertSuccess(p);

        assertStage(JobStatus.of(p).getStages(), "run-test", StageState.SUCCESS);
    }

    @Test
    void parallelStagesAreAllShown() throws Exception {
        WorkflowJob p = pipeline(
                "parallel",
                "parallel one: {\n stage('One') { sleep 60 } }, two: {\n stage('Two') { input message: 'Go?' } }");
        WorkflowRun b = p.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Sleeping for", b);
        j.waitForMessage("Go?", b);

        List<StageInfo> stages = JobStatus.of(p).getStages();
        assertEquals(2, stages.size(), stages.toString());
        assertTrue(stages.stream().anyMatch(s -> "One".equals(s.getName()) && s.getState() == StageState.RUNNING));
        assertTrue(stages.stream().anyMatch(s -> "Two".equals(s.getName()) && s.getState() == StageState.PAUSED));

        b.doStop();
        j.waitForCompletion(b);
    }

    // ---------------------------------------------------------------- completed builds

    @Test
    void successfulBuildShowsLastStage() throws Exception {
        WorkflowJob p = pipeline(
                "ok",
                "pipeline {\n agent none\n stages {\n stage('Build') { steps { echo 'b' } }\n stage('Test') { steps { echo 't' } } } }");
        j.buildAndAssertSuccess(p);

        JobStatus status = JobStatus.of(p);
        assertFalse(status.isBuilding());
        assertStage(status.getStages(), "Test", StageState.SUCCESS);
        assertTrue(status.getStages().get(0).getDurationMillis() >= 0);
    }

    @Test
    void failedBuildShowsFailedStageNotTheSkippedOnes() throws Exception {
        WorkflowJob p = pipeline(
                "failing",
                "pipeline {\n agent none\n stages {"
                        + "\n stage('Build') { steps { echo 'b' } }"
                        + "\n stage('Test') { steps { error 'boom' } }"
                        + "\n stage('Deploy') { steps { echo 'd' } } }"
                        + "\n post { always { echo 'post' } } }");
        j.buildAndAssertStatus(Result.FAILURE, p);

        assertStage(JobStatus.of(p).getStages(), "Test", StageState.FAILED);
    }

    @Test
    void unstableStage() throws Exception {
        WorkflowJob p = pipeline(
                "unstable",
                "pipeline {\n agent none\n stages {"
                        + "\n stage('Build') { steps { echo 'b' } }"
                        + "\n stage('Test') { steps { unstable 'flaky' } } } }");
        j.buildAndAssertStatus(Result.UNSTABLE, p);

        assertStage(JobStatus.of(p).getStages(), "Test", StageState.UNSTABLE);
    }

    @Test
    void pipelineWithoutStagesShowsBuildResult() throws Exception {
        WorkflowJob p = pipeline("plain", "echo 'no stages'");
        j.buildAndAssertSuccess(p);

        assertStage(JobStatus.of(p).getStages(), null, StageState.SUCCESS);
    }

    // ---------------------------------------------------------------- UI and configuration

    @Test
    void newViewHasPipelineColumns() throws Exception {
        JobQueueView view = view("cols");
        List<Class<?>> columns =
                view.getColumns().stream().map(ListViewColumn::getClass).collect(Collectors.toList());
        assertTrue(columns.contains(PipelineStatusColumn.class));
        assertTrue(columns.contains(LastBuildStartColumn.class));
    }

    // ---------------------------------------------------------------- helpers

    private WorkflowJob pipeline(String name, String script) throws Exception {
        WorkflowJob p = j.createProject(WorkflowJob.class, name);
        p.setDefinition(new CpsFlowDefinition(script, true));
        return p;
    }

    private JobQueueView view(String name) throws Exception {
        JobQueueView view = new JobQueueView(name);
        j.jenkins.addView(view);
        return view;
    }

    private static List<String> names(List<TopLevelItem> items) {
        return items.stream().map(TopLevelItem::getName).collect(Collectors.toList());
    }

    private static void assertStage(List<StageInfo> stages, String name, StageState state) {
        assertEquals(1, stages.size(), stages.toString());
        assertEquals(name, stages.get(0).getName(), stages.toString());
        assertEquals(state, stages.get(0).getState(), stages.toString());
    }

    private interface Condition {
        boolean met() throws Exception;
    }

    private static void waitUntil(Condition condition) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (!condition.met()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met within 30 s");
            }
            Thread.sleep(50);
        }
    }
}
