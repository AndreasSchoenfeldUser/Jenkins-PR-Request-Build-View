package io.jenkins.plugins.jobqueueview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.ListView;
import hudson.model.Result;
import java.util.List;
import java.util.stream.Collectors;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** The mini pipeline graph of the "Pipeline status" column. */
@WithJenkins
class StageGraphTest {

    private static final String NESTED = "pipeline {\n agent none\n stages {"
            + "\n stage('Build') {\n stages {"
            + "\n stage('prepare-build') { steps { echo 'p' } }"
            + "\n stage('run-build') { steps { echo 'r' } } } }"
            + "\n stage('Test') {\n stages {"
            + "\n stage('prepare-test') { steps { echo 'p' } }"
            + "\n stage('run-test') { steps { %s } } } } } }";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        PipelineStageAnalyzer.clearCache();
    }

    @Test
    void nestedStagesFormGroups() throws Exception {
        WorkflowJob p = pipeline("nested", String.format(NESTED, "echo 'r'"));
        j.buildAndAssertSuccess(p);

        StageGraph graph = JobStatus.of(p).getGraph();
        assertEquals(List.of("Build", "Test"), names(graph), graph.toString());
        StageGraph.Stage build =
                graph.getColumns().get(0).getLanes().get(0).getStages().get(0);
        assertTrue(build.isGroup());
        assertEquals(StageState.SUCCESS, build.getState());
        assertEquals(List.of("prepare-build", "run-build"), names(build.getChildren()));
        for (String name : List.of("prepare-build", "run-build", "prepare-test", "run-test")) {
            StageGraph.Stage stage = graph.find(name);
            assertNotNull(stage, name);
            assertFalse(stage.isGroup(), name);
            assertEquals(StageState.SUCCESS, stage.getState(), name);
            assertTrue(stage.getDurationMillis() >= 0, name);
        }
    }

    @Test
    void runningBuildShowsExecutedStagesAndTheCurrentOne() throws Exception {
        WorkflowJob p = pipeline("running", String.format(NESTED, "sleep 60"));
        WorkflowRun b = p.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Sleeping for", b);

        StageGraph graph = JobStatus.of(p).getGraph();
        assertState(graph, "Build", StageState.SUCCESS);
        assertState(graph, "prepare-build", StageState.SUCCESS);
        assertState(graph, "run-build", StageState.SUCCESS);
        assertState(graph, "prepare-test", StageState.SUCCESS);
        assertState(graph, "run-test", StageState.RUNNING);
        assertState(graph, "Test", StageState.RUNNING);

        b.doStop();
        j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(b));
        graph = JobStatus.of(p).getGraph();
        assertState(graph, "run-test", StageState.ABORTED);
        assertState(graph, "run-build", StageState.SUCCESS);
    }

    @Test
    void declarativeParallelStagesAreLanesOfOneColumn() throws Exception {
        WorkflowJob p = pipeline(
                "parallel",
                "pipeline {\n agent none\n stages {"
                        + "\n stage('Build') { steps { echo 'b' } }"
                        + "\n stage('Tests') {\n parallel {"
                        + "\n stage('unit') { steps { echo 'u' } }"
                        + "\n stage('integration') { steps { echo 'i' } } } }"
                        + "\n stage('Deploy') { steps { echo 'd' } } } }");
        j.buildAndAssertSuccess(p);

        StageGraph graph = JobStatus.of(p).getGraph();
        assertEquals(List.of("Build", "Tests", "Deploy"), names(graph), graph.toString());
        StageGraph.Stage tests =
                graph.getColumns().get(1).getLanes().get(0).getStages().get(0);
        assertEquals(1, tests.getChildren().getColumns().size(), tests.toString());
        StageGraph.Column branches = tests.getChildren().getColumns().get(0);
        assertTrue(branches.isParallel(), tests.toString());
        assertEquals(
                List.of("unit", "integration"),
                branches.getLanes().stream()
                        .map(l -> l.getStages().get(0).getName())
                        .collect(Collectors.toList()));
    }

    @Test
    void scriptedParallelBranchesKeepTheirSequentialStages() throws Exception {
        WorkflowJob p = pipeline(
                "scripted",
                "stage('Build') { echo 'b' }\n"
                        + "parallel one: {\n stage('A1') { echo 'a' }\n stage('A2') { echo 'a' } },"
                        + " two: {\n stage('B1') { echo 'b' } }");
        j.buildAndAssertSuccess(p);

        StageGraph graph = JobStatus.of(p).getGraph();
        assertEquals(2, graph.getColumns().size(), graph.toString());
        StageGraph.Column parallel = graph.getColumns().get(1);
        assertTrue(parallel.isParallel(), graph.toString());
        List<List<String>> lanes = parallel.getLanes().stream()
                .map(l -> l.getStages().stream().map(StageGraph.Stage::getName).collect(Collectors.toList()))
                .collect(Collectors.toList());
        assertTrue(lanes.contains(List.of("A1", "A2")), lanes.toString());
        assertTrue(lanes.contains(List.of("B1")), lanes.toString());
    }

    @Test
    void failedBuildShowsSkippedStagesAndHidesPostActions() throws Exception {
        WorkflowJob p = pipeline(
                "failing",
                "pipeline {\n agent none\n stages {"
                        + "\n stage('Build') { steps { echo 'b' } }"
                        + "\n stage('Test') { steps { error 'boom' } }"
                        + "\n stage('Deploy') { steps { echo 'd' } } }"
                        + "\n post { always { echo 'post' } } }");
        j.buildAndAssertStatus(Result.FAILURE, p);

        StageGraph graph = JobStatus.of(p).getGraph();
        assertEquals(List.of("Build", "Test", "Deploy"), names(graph), graph.toString());
        assertState(graph, "Build", StageState.SUCCESS);
        assertState(graph, "Test", StageState.FAILED);
        assertState(graph, "Deploy", StageState.SKIPPED);
        assertNull(graph.find("Declarative: Post Actions"));
    }

    @Test
    void columnRendersTheGraph() throws Exception {
        WorkflowJob p = pipeline("rendered", String.format(NESTED, "echo 'r'"));
        j.buildAndAssertSuccess(p);
        ListView view = new ListView("graph");
        j.jenkins.addView(view);
        view.add(p);
        view.getColumns().add(new PipelineStatusColumn());

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = wc.getPage(view);
            List<String> leaves = page.querySelectorAll(".jqv-graph__stage").stream()
                    .map(n -> n.getAttributes().getNamedItem("data-stage").getNodeValue())
                    .collect(Collectors.toList());
            assertEquals(List.of("prepare-build", "run-build", "prepare-test", "run-test"), leaves);
            // nested tag invocations must not clobber the variables of the outer one
            List<String> groups = page.querySelectorAll(".jqv-graph__group-name").stream()
                    .map(DomNode::getTextContent)
                    .map(String::trim)
                    .collect(Collectors.toList());
            assertEquals(List.of("Build", "Test"), groups);
            assertEquals(
                    4,
                    page.querySelectorAll(".jqv-graph__stage.jqv-graph--success")
                            .size());
        }
    }

    // ---------------------------------------------------------------- helpers

    private WorkflowJob pipeline(String name, String script) throws Exception {
        WorkflowJob p = j.createProject(WorkflowJob.class, name);
        p.setDefinition(new CpsFlowDefinition(script, true));
        return p;
    }

    /** Names of the first stage of every column. */
    private static List<String> names(StageGraph graph) {
        return graph.getColumns().stream()
                .map(c -> c.getLanes().get(0).getStages().get(0).getName())
                .collect(Collectors.toList());
    }

    private static void assertState(StageGraph graph, String name, StageState state) {
        StageGraph.Stage stage = graph.find(name);
        assertNotNull(stage, name + " in " + graph);
        assertEquals(state, stage.getState(), name + " in " + graph);
    }
}
