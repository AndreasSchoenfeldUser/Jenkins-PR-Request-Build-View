package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.Job;
import hudson.model.Queue;
import hudson.model.Run;
import java.util.List;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Display model of the "Pipeline status" cell of one job.
 *
 * <ul>
 *   <li>{@link #isWaiting()}: the job, or a {@code node} block of its running build, is in the
 *       build queue. The cell shows {@code WAITING}.
 *   <li>{@link #getStages()}: for a running pipeline the current stage(s) with state, for a
 *       completed pipeline the failed or last executed stage, for other job types a single entry
 *       without name that carries the build state.
 *   <li>{@link #getGraph()}: the mini pipeline graph of the last build, empty for other job types.
 * </ul>
 */
@Restricted(NoExternalUse.class)
public final class JobStatus {

    private final boolean waiting;

    @CheckForNull
    private final String waitingReason;

    private final boolean building;

    private final boolean hasBuilds;

    @NonNull
    private final List<StageInfo> stages;

    @NonNull
    private final StageGraph graph;

    private JobStatus(
            boolean waiting,
            @CheckForNull String waitingReason,
            boolean building,
            boolean hasBuilds,
            @NonNull List<StageInfo> stages,
            @NonNull StageGraph graph) {
        this.waiting = waiting;
        this.waitingReason = waitingReason;
        this.building = building;
        this.hasBuilds = hasBuilds;
        this.stages = stages;
        this.graph = graph;
    }

    @NonNull
    public static JobStatus of(@NonNull Job<?, ?> job) {
        return of(job, Jenkins.get().getQueue().getItems(), System.currentTimeMillis());
    }

    @NonNull
    static JobStatus of(@NonNull Job<?, ?> job, @NonNull Queue.Item[] queue, long now) {
        Queue.Item queued = findQueueItem(job, queue);
        String reason = null;
        if (queued != null) {
            String why = Util.fixEmptyAndTrim(queued.getWhy());
            reason = why == null
                    ? Messages.JobStatus_inQueueFor(queued.getInQueueForString())
                    : Messages.JobStatus_waitingBecause(why, queued.getInQueueForString());
        }

        Run<?, ?> last = job.getLastBuild();
        List<StageInfo> stages;
        StageGraph graph = StageGraph.EMPTY;
        boolean building = false;
        if (last == null) {
            stages = List.of();
        } else if (last instanceof WorkflowRun) {
            WorkflowRun run = (WorkflowRun) last;
            building = run.isBuilding();
            stages = building
                    ? PipelineStageAnalyzer.currentStages(run, now)
                    : List.of(PipelineStageAnalyzer.completedStage(run));
            graph = PipelineStageAnalyzer.graph(run, now);
            if (queued != null) {
                // Waiting outside of any stage (e.g. top-level "agent any") is already shown as WAITING
                stages = stages.stream()
                        .filter(s -> s.getName() != null || s.getState() != StageState.WAITING)
                        .collect(Collectors.toList());
            }
        } else if (last.isBuilding()) {
            building = true;
            stages = List.of(new StageInfo(null, StageState.RUNNING, Math.max(0, now - last.getStartTimeInMillis())));
        } else {
            stages = List.of(new StageInfo(null, StageState.of(last.getResult()), last.getDuration()));
        }
        return new JobStatus(queued != null, reason, building, last != null, stages, graph);
    }

    /**
     * The queue item of the job itself, or of a sub task belonging to it (the placeholder task of a
     * pipeline {@code node} block that waits for an executor).
     */
    @CheckForNull
    static Queue.Item findQueueItem(@NonNull Job<?, ?> job, @NonNull Queue.Item[] queue) {
        Queue.Item subTask = null;
        for (Queue.Item item : queue) {
            if (item.task == job) {
                return item;
            }
            if (subTask == null && item.task.getOwnerTask() == job) {
                subTask = item;
            }
        }
        return subTask;
    }

    public boolean isWaiting() {
        return waiting;
    }

    @CheckForNull
    public String getWaitingReason() {
        return waitingReason;
    }

    public boolean isBuilding() {
        return building;
    }

    public boolean isHasBuilds() {
        return hasBuilds;
    }

    @NonNull
    public List<StageInfo> getStages() {
        return stages;
    }

    /** Mini pipeline graph of the last build: the stages executed so far with their state. */
    @NonNull
    public StageGraph getGraph() {
        return graph;
    }
}
