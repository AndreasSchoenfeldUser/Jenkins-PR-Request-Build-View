package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.Job;
import hudson.model.Queue;
import hudson.model.Run;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 *   <li>{@link #getEntries()}: what the cell shows, one state badge per state followed by its
 *       stages. A queue entry and a stage waiting for an agent show {@code WAITING} once.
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
    private final List<Entry> entries;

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
        this.entries = entries(waiting, waitingReason, stages);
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
     * Groups the stages by state, in the order the states first appear: every state badge is shown
     * once, followed by the stages in that state. A queue entry counts as {@code WAITING} before all
     * stages, so a job in the queue whose stage also waits (a {@code node} block inside the stage)
     * shows {@code WAITING} only once; the queue reason becomes the tooltip. A stage name appearing
     * twice in one state (e.g. two branches of one stage waiting) is listed once.
     */
    @NonNull
    static List<Entry> entries(boolean queued, @CheckForNull String queueReason, @NonNull List<StageInfo> stages) {
        Map<StageState, List<StageInfo>> byState = new LinkedHashMap<>();
        if (queued) {
            byState.put(StageState.WAITING, new ArrayList<>());
        }
        for (StageInfo stage : stages) {
            List<StageInfo> group = byState.computeIfAbsent(stage.getState(), k -> new ArrayList<>());
            boolean duplicate = group.stream().anyMatch(s -> Objects.equals(s.getName(), stage.getName()));
            if (!duplicate) {
                group.add(stage);
            }
        }
        List<Entry> result = new ArrayList<>();
        byState.forEach((state, group) -> {
            String tooltip =
                    queued && state == StageState.WAITING && queueReason != null ? queueReason : state.getDescription();
            result.add(new Entry(state, tooltip, group));
        });
        return result;
    }

    /** One state badge of the cell and the stages in that state (possibly none, e.g. a queued job). */
    @Restricted(NoExternalUse.class)
    public static final class Entry {

        @NonNull
        private final StageState state;

        @NonNull
        private final String tooltip;

        @NonNull
        private final List<StageInfo> stages;

        Entry(@NonNull StageState state, @NonNull String tooltip, @NonNull List<StageInfo> stages) {
            this.state = state;
            this.tooltip = tooltip;
            this.stages = List.copyOf(stages);
        }

        @NonNull
        public StageState getState() {
            return state;
        }

        @NonNull
        public String getTooltip() {
            return tooltip;
        }

        /** Stages in this state; a stage without name only carries a duration. */
        @NonNull
        public List<StageInfo> getStages() {
            return stages;
        }

        @Override
        public String toString() {
            return state + " " + stages;
        }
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

    /** What the cell shows: one badge per state, followed by the stages in that state. */
    @NonNull
    public List<Entry> getEntries() {
        return entries;
    }

    /** Mini pipeline graph of the last build: the stages executed so far with their state. */
    @NonNull
    public StageGraph getGraph() {
        return graph;
    }
}
