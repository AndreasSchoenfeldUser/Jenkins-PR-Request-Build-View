package io.jenkins.plugins.jobqueueview;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Grouping of the status cell: one badge per state, WAITING only once. No Jenkins needed. */
class JobStatusEntriesTest {

    private static final String REASON = "Waiting for next available executor (in the build queue for 3 sec)";

    @Test
    void queuedJobWithoutStagesShowsWaitingWithQueueReason() {
        List<JobStatus.Entry> entries = JobStatus.entries(true, REASON, List.of());
        assertEquals("[WAITING []]", describe(entries));
        assertEquals(REASON, entries.get(0).getTooltip());
    }

    @Test
    void queuedJobAndWaitingStageShowWaitingOnce() {
        List<JobStatus.Entry> entries = JobStatus.entries(true, REASON, List.of(stage("run-test", StageState.WAITING)));
        assertEquals("[WAITING [run-test]]", describe(entries));
        assertEquals(REASON, entries.get(0).getTooltip(), "the queue reason explains the wait");
    }

    @Test
    void sameStageWaitingTwiceIsListedOnce() {
        List<JobStatus.Entry> entries = JobStatus.entries(
                false, null, List.of(stage("run-test", StageState.WAITING), stage("run-test", StageState.WAITING)));
        assertEquals("[WAITING [run-test]]", describe(entries));
        assertEquals(StageState.WAITING.getDescription(), entries.get(0).getTooltip());
    }

    @Test
    void parallelStagesAreGroupedByStateInOrderOfAppearance() {
        List<JobStatus.Entry> entries = JobStatus.entries(
                false,
                null,
                List.of(
                        stage("unit", StageState.RUNNING),
                        stage("lint", StageState.WAITING),
                        stage("integration", StageState.RUNNING),
                        stage("deploy", StageState.WAITING)));
        assertEquals("[RUNNING [unit, integration], WAITING [lint, deploy]]", describe(entries));
    }

    @Test
    void queuedWaitingComesFirst() {
        List<JobStatus.Entry> entries = JobStatus.entries(
                true, REASON, List.of(stage("unit", StageState.RUNNING), stage("lint", StageState.WAITING)));
        assertEquals("[WAITING [lint], RUNNING [unit]]", describe(entries));
    }

    @Test
    void completedBuildWithoutStageNameKeepsItsDuration() {
        List<JobStatus.Entry> entries =
                JobStatus.entries(false, null, List.of(new StageInfo(null, StageState.SUCCESS, 1500)));
        assertEquals("[SUCCESS [null]]", describe(entries));
        assertEquals(1500, entries.get(0).getStages().get(0).getDurationMillis());
    }

    private static StageInfo stage(String name, StageState state) {
        return new StageInfo(name, state, 1000);
    }

    private static String describe(List<JobStatus.Entry> entries) {
        return entries.stream()
                .map(e -> e.getState() + " "
                        + e.getStages().stream().map(StageInfo::getName).collect(Collectors.toList()))
                .collect(Collectors.toList())
                .toString();
    }
}
