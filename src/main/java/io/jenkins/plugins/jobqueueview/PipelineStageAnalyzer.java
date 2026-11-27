package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Result;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jenkinsci.plugins.workflow.actions.ErrorAction;
import org.jenkinsci.plugins.workflow.actions.LabelAction;
import org.jenkinsci.plugins.workflow.actions.QueueItemAction;
import org.jenkinsci.plugins.workflow.actions.TagsAction;
import org.jenkinsci.plugins.workflow.actions.ThreadNameAction;
import org.jenkinsci.plugins.workflow.actions.TimingAction;
import org.jenkinsci.plugins.workflow.actions.WarningAction;
import org.jenkinsci.plugins.workflow.flow.FlowExecution;
import org.jenkinsci.plugins.workflow.graph.BlockEndNode;
import org.jenkinsci.plugins.workflow.graph.BlockStartNode;
import org.jenkinsci.plugins.workflow.graph.FlowNode;
import org.jenkinsci.plugins.workflow.graph.StepNode;
import org.jenkinsci.plugins.workflow.graphanalysis.DepthFirstScanner;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.steps.FlowInterruptedException;
import org.jenkinsci.plugins.workflow.steps.StepDescriptor;
import org.jenkinsci.plugins.workflow.support.actions.PauseAction;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Reads stage information from the flow graph of a pipeline build.
 *
 * <ul>
 *   <li>Running build: the innermost stage around every current head (several with parallel
 *       stages) and whether it runs, waits for an agent or waits for input.
 *   <li>Completed build: the stage that failed or, if none failed, the last executed stage.
 *   <li>Any build: the {@link StageGraph mini pipeline graph} of the stages executed so far.
 * </ul>
 *
 * <p>Results for completed builds are cached, completed builds do not change any more.
 */
@Restricted(NoExternalUse.class)
final class PipelineStageAnalyzer {

    private static final Logger LOGGER = Logger.getLogger(PipelineStageAnalyzer.class.getName());

    /** Tag set by Declarative Pipeline on skipped stages, see pipeline-stage-tags-metadata. */
    static final String TAG_STAGE_STATUS = "STAGE_STATUS";

    static final String STAGE_STATUS_FAILED_AND_CONTINUED = "FAILED_AND_CONTINUED";

    /** Tag of Declarative helper stages such as "Declarative: Post Actions". */
    static final String TAG_SYNTHETIC_STAGE = "SYNTHETIC_STAGE";

    private static final int CACHE_SIZE = 2000;

    private static final Map<String, StageInfo> COMPLETED_CACHE = lruCache();

    private static final Map<String, StageGraph> GRAPH_CACHE = lruCache();

    private static <V> Map<String, V> lruCache() {
        return Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > CACHE_SIZE;
            }
        });
    }

    private PipelineStageAnalyzer() {}

    // ---------------------------------------------------------------- running builds

    /** Current stages of a running build, in the order of the flow heads. */
    @NonNull
    static List<StageInfo> currentStages(@NonNull WorkflowRun run, long now) {
        FlowExecution execution = run.getExecution();
        if (execution == null) {
            // build is starting, the flow has not been created yet
            return List.of(new StageInfo(null, StageState.RUNNING, -1));
        }
        Map<String, FlowNode> stageById = new LinkedHashMap<>();
        Map<String, StageState> stateById = new HashMap<>();
        for (FlowNode head : execution.getCurrentHeads()) {
            FlowNode stage = enclosingStage(head);
            String key = stage == null ? "" : stage.getId();
            StageState state = headState(head);
            stageById.putIfAbsent(key, stage);
            stateById.merge(key, state, (a, b) -> a.activePriority() >= b.activePriority() ? a : b);
        }
        if (stageById.isEmpty()) {
            return List.of(new StageInfo(null, StageState.RUNNING, -1));
        }
        // A head outside of any stage only matters if there is no stage at all
        // (e.g. the top-level "agent any" of a Declarative Pipeline waiting for an executor).
        if (stageById.size() > 1) {
            stageById.remove("");
        }
        List<StageInfo> result = new ArrayList<>();
        for (Map.Entry<String, FlowNode> e : stageById.entrySet()) {
            FlowNode stage = e.getValue();
            StageState state = stateById.get(e.getKey());
            if (stage == null) {
                result.add(new StageInfo(null, state, -1));
            } else {
                long start = TimingAction.getStartTime(stage);
                result.add(new StageInfo(stage.getDisplayName(), state, start > 0 ? Math.max(0, now - start) : -1));
            }
        }
        return result;
    }

    /** Pause cause of the {@code input} step; other causes (e.g. "Lock" of the {@code lock} step) mean waiting. */
    static final String PAUSE_CAUSE_INPUT = "Input";

    @NonNull
    private static StageState headState(@NonNull FlowNode head) {
        PauseAction pause = PauseAction.getCurrentPause(head);
        if (pause != null) {
            return PAUSE_CAUSE_INPUT.equals(pause.getCause()) ? StageState.PAUSED : StageState.WAITING;
        }
        if (QueueItemAction.getNodeState(head) == QueueItemAction.QueueState.QUEUED) {
            return StageState.WAITING;
        }
        return StageState.RUNNING;
    }

    @CheckForNull
    private static FlowNode enclosingStage(@NonNull FlowNode node) {
        if (isStageStart(node)) {
            return node;
        }
        for (BlockStartNode block : node.iterateEnclosingBlocks()) {
            if (isStageStart(block)) {
                return block;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- completed builds

    /** The stage that best describes a completed build, never {@code null}. */
    @NonNull
    static StageInfo completedStage(@NonNull WorkflowRun run) {
        String key = run.getExternalizableId();
        StageInfo cached = COMPLETED_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        StageInfo info;
        try {
            info = analyzeCompleted(run);
        } catch (RuntimeException e) {
            LOGGER.log(Level.FINE, "Could not analyze stages of " + run, e);
            return new StageInfo(null, StageState.of(run.getResult()), run.getDuration());
        }
        if (!run.isBuilding()) {
            COMPLETED_CACHE.put(key, info);
        }
        return info;
    }

    @NonNull
    private static StageInfo analyzeCompleted(@NonNull WorkflowRun run) {
        StageInfo noStage = new StageInfo(null, StageState.of(run.getResult()), run.getDuration());
        FlowExecution execution = run.getExecution();
        if (execution == null) {
            return noStage;
        }
        Scan scan = Scan.of(execution);
        List<FlowNode> stages = scan.stages;
        Map<String, BlockEndNode<?>> endByStartId = scan.endByStartId;
        if (stages.isEmpty()) {
            return noStage;
        }

        List<FlowNode> candidates = new ArrayList<>();
        for (FlowNode stage : stages) {
            if (TagsAction.getTagValue(stage, TAG_SYNTHETIC_STAGE) == null) {
                candidates.add(stage);
            }
        }
        if (candidates.isEmpty()) {
            candidates = stages;
        }

        FlowNode lastFailed = null;
        StageState lastFailedState = null;
        FlowNode lastExecuted = null;
        StageState lastExecutedState = null;
        for (FlowNode stage : candidates) {
            StageState state = completedState(
                    stage, endByStartId.get(stage.getId()), scan.worstWarning.get(stage.getId()), run.getResult());
            if (state == StageState.FAILED || state == StageState.ABORTED) {
                lastFailed = stage;
                lastFailedState = state;
            }
            if (state != StageState.SKIPPED) {
                lastExecuted = stage;
                lastExecutedState = state;
            }
        }
        if (lastFailed != null) {
            return toInfo(lastFailed, endByStartId.get(lastFailed.getId()), lastFailedState);
        }
        if (lastExecuted != null) {
            return toInfo(lastExecuted, endByStartId.get(lastExecuted.getId()), lastExecutedState);
        }
        FlowNode last = candidates.get(candidates.size() - 1);
        return toInfo(last, endByStartId.get(last.getId()), StageState.SKIPPED);
    }

    @NonNull
    private static StageState completedState(
            @NonNull FlowNode stage,
            @CheckForNull BlockEndNode<?> end,
            @CheckForNull Result warning,
            @CheckForNull Result buildResult) {
        String status = TagsAction.getTagValue(stage, TAG_STAGE_STATUS);
        if (status != null && status.startsWith("SKIPPED")) {
            return StageState.SKIPPED;
        }
        if (end == null) {
            // stage never finished, e.g. the build was killed
            return StageState.of(buildResult == Result.SUCCESS ? Result.ABORTED : buildResult);
        }
        ErrorAction error = end.getError();
        if (error != null) {
            // checked before the tag: Declarative tags an aborted stage FAILED_AND_CONTINUED as well
            Throwable t = error.getError();
            if (t instanceof FlowInterruptedException) {
                Result r = ((FlowInterruptedException) t).getResult();
                return r == Result.SUCCESS ? StageState.SUCCESS : StageState.of(r);
            }
            return StageState.FAILED;
        }
        if (STAGE_STATUS_FAILED_AND_CONTINUED.equals(status)) {
            return StageState.FAILED; // e.g. catchError(stageResult: 'FAILURE')
        }
        if (warning != null) {
            return StageState.of(warning);
        }
        return StageState.SUCCESS;
    }

    @NonNull
    private static StageInfo toInfo(@NonNull FlowNode stage, @CheckForNull BlockEndNode<?> end, StageState state) {
        long start = TimingAction.getStartTime(stage);
        long duration = -1;
        if (start > 0 && state != StageState.SKIPPED) {
            long endTime = end == null ? 0 : TimingAction.getStartTime(end);
            if (endTime >= start) {
                duration = endTime - start;
            }
        }
        return new StageInfo(stage.getDisplayName(), state, duration);
    }

    // ---------------------------------------------------------------- stage graph

    /**
     * The mini pipeline graph of the stages executed so far. Synthetic Declarative stages
     * ("Declarative: Checkout SCM", "Declarative: Post Actions", ...) are only shown if they failed.
     */
    @NonNull
    static StageGraph graph(@NonNull WorkflowRun run, long now) {
        String key = run.getExternalizableId();
        boolean building = run.isBuilding();
        if (!building) {
            StageGraph cached = GRAPH_CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        StageGraph graph;
        try {
            FlowExecution execution = run.getExecution();
            graph = execution == null ? StageGraph.EMPTY : new GraphBuilder(run, execution, building, now).build();
        } catch (RuntimeException e) {
            LOGGER.log(Level.FINE, "Could not build the stage graph of " + run, e);
            return StageGraph.EMPTY;
        }
        if (!building && !run.isBuilding()) {
            GRAPH_CACHE.put(key, graph);
        }
        return graph;
    }

    /** Builds the {@link StageGraph} from one scan of the flow graph. */
    private static final class GraphBuilder {

        /** Where a stage sits below its parent stage: in which parallel block and branch, if any. */
        private static final class Placement {
            @CheckForNull
            final String parallelId;

            @NonNull
            final String branchId;

            Placement(@CheckForNull String parallelId, @NonNull String branchId) {
                this.parallelId = parallelId;
                this.branchId = branchId;
            }
        }

        private static final String TOP_LEVEL = "";

        private final WorkflowRun run;
        private final boolean building;
        private final long now;
        private final Scan scan;
        private final Map<String, StageState> activeStates;
        private final Map<String, List<FlowNode>> childrenByParent = new HashMap<>();
        private final Map<String, Placement> placementById = new HashMap<>();

        GraphBuilder(WorkflowRun run, FlowExecution execution, boolean building, long now) {
            this.run = run;
            this.building = building;
            this.now = now;
            this.scan = Scan.of(execution);
            this.activeStates = building ? activeStates(execution) : Map.of();
        }

        StageGraph build() {
            for (FlowNode stage : scan.stages) {
                String parentId = TOP_LEVEL;
                String branchId = null;
                String parallelId = null;
                for (BlockStartNode block : stage.iterateEnclosingBlocks()) {
                    if (isStageStart(block)) {
                        parentId = block.getId();
                        break;
                    }
                    if (branchId == null) {
                        if (block.getPersistentAction(ThreadNameAction.class) != null) {
                            branchId = block.getId(); // a branch of a parallel step ...
                        }
                    } else if (parallelId == null) {
                        parallelId = block.getId(); // ... enclosed by the parallel step itself
                    }
                }
                childrenByParent
                        .computeIfAbsent(parentId, k -> new ArrayList<>())
                        .add(stage);
                placementById.put(
                        stage.getId(),
                        branchId == null
                                ? new Placement(null, "")
                                : new Placement(parallelId == null ? branchId : parallelId, branchId));
            }
            return columns(TOP_LEVEL);
        }

        /** The child stages of a stage (or the top-level stages), grouped into columns and lanes. */
        private StageGraph columns(String parentId) {
            List<Map<String, List<StageGraph.Stage>>> columns = new ArrayList<>();
            Map<String, Map<String, List<StageGraph.Stage>>> columnByParallel = new HashMap<>();
            for (FlowNode node : childrenByParent.getOrDefault(parentId, List.of())) {
                BlockEndNode<?> end = scan.endByStartId.get(node.getId());
                StageState state = state(node, end);
                if (TagsAction.getTagValue(node, TAG_SYNTHETIC_STAGE) != null
                        && state != StageState.FAILED
                        && state != StageState.ABORTED) {
                    continue;
                }
                StageGraph.Stage stage = new StageGraph.Stage(
                        node.getDisplayName(), state, duration(node, end, state), columns(node.getId()));
                Placement placement = placementById.get(node.getId());
                Map<String, List<StageGraph.Stage>> column;
                if (placement.parallelId == null) {
                    column = new LinkedHashMap<>();
                    columns.add(column);
                } else {
                    column = columnByParallel.computeIfAbsent(placement.parallelId, k -> {
                        Map<String, List<StageGraph.Stage>> c = new LinkedHashMap<>();
                        columns.add(c);
                        return c;
                    });
                }
                column.computeIfAbsent(placement.branchId, k -> new ArrayList<>())
                        .add(stage);
            }
            List<StageGraph.Column> result = new ArrayList<>();
            for (Map<String, List<StageGraph.Stage>> column : columns) {
                List<StageGraph.Lane> lanes = new ArrayList<>();
                column.values().forEach(stages -> lanes.add(new StageGraph.Lane(stages)));
                result.add(new StageGraph.Column(lanes));
            }
            return result.isEmpty() ? StageGraph.EMPTY : new StageGraph(result);
        }

        private StageState state(FlowNode stage, @CheckForNull BlockEndNode<?> end) {
            if (end == null && building) {
                return activeStates.getOrDefault(stage.getId(), StageState.RUNNING);
            }
            return completedState(stage, end, scan.worstWarning.get(stage.getId()), run.getResult());
        }

        private long duration(FlowNode stage, @CheckForNull BlockEndNode<?> end, StageState state) {
            long start = TimingAction.getStartTime(stage);
            if (start <= 0 || state == StageState.SKIPPED) {
                return -1;
            }
            if (end != null) {
                long endTime = TimingAction.getStartTime(end);
                return endTime >= start ? endTime - start : -1;
            }
            return building ? Math.max(0, now - start) : -1;
        }

        /** State of every stage that encloses a current head; outer stages get the "most active" one. */
        private static Map<String, StageState> activeStates(FlowExecution execution) {
            Map<String, StageState> states = new HashMap<>();
            for (FlowNode head : execution.getCurrentHeads()) {
                StageState state = headState(head);
                List<FlowNode> enclosing = new ArrayList<>();
                if (isStageStart(head)) {
                    enclosing.add(head);
                }
                for (BlockStartNode block : head.iterateEnclosingBlocks()) {
                    if (isStageStart(block)) {
                        enclosing.add(block);
                    }
                }
                for (FlowNode stage : enclosing) {
                    states.merge(stage.getId(), state, (a, b) -> a.activePriority() >= b.activePriority() ? a : b);
                }
            }
            return states;
        }
    }

    // ---------------------------------------------------------------- helpers

    /** One pass over all flow nodes: the stages in order, their end nodes and warnings. */
    private static final class Scan {

        final List<FlowNode> stages = new ArrayList<>();

        final Map<String, BlockEndNode<?>> endByStartId = new HashMap<>();

        /** Worst {@link WarningAction} result inside a stage, by stage id. */
        final Map<String, Result> worstWarning = new HashMap<>();

        static Scan of(@NonNull FlowExecution execution) {
            Scan scan = new Scan();
            for (FlowNode node : new DepthFirstScanner().allNodes(execution)) {
                if (isStageStart(node)) {
                    scan.stages.add(node);
                } else if (node instanceof BlockEndNode) {
                    BlockEndNode<?> end = (BlockEndNode<?>) node;
                    scan.endByStartId.put(end.getStartNode().getId(), end);
                }
                WarningAction warning = node.getPersistentAction(WarningAction.class);
                if (warning != null) {
                    for (BlockStartNode block : node.iterateEnclosingBlocks()) {
                        if (isStageStart(block)) {
                            scan.worstWarning.merge(block.getId(), warning.getResult(), (a, b) -> a.combine(b));
                        }
                    }
                }
            }
            scan.stages.sort(Comparator.comparingLong(PipelineStageAnalyzer::idOrder));
            return scan;
        }
    }

    /**
     * A stage is the body start node of the {@code stage} block step: it carries the stage name as
     * {@link LabelAction} (and the Declarative tags). The preceding "Stage : Start" node has no label.
     */
    static boolean isStageStart(@NonNull FlowNode node) {
        if (!(node instanceof BlockStartNode) || !(node instanceof StepNode)) {
            return false;
        }
        StepDescriptor descriptor = ((StepNode) node).getDescriptor();
        return descriptor != null
                && "stage".equals(descriptor.getFunctionName())
                && node.getPersistentAction(LabelAction.class) != null;
    }

    /** Flow node ids are increasing integers in CPS; used to order stages chronologically. */
    private static long idOrder(@NonNull FlowNode node) {
        try {
            return Long.parseLong(node.getId());
        } catch (NumberFormatException e) {
            return TimingAction.getStartTime(node);
        }
    }

    /** For tests. */
    static void clearCache() {
        COMPLETED_CACHE.clear();
        GRAPH_CACHE.clear();
    }
}
