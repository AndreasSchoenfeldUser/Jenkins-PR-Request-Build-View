package io.jenkins.plugins.jobqueueview;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Display model of the mini pipeline graph of one build: the stages executed so far, in order,
 * with their state.
 *
 * <p>The graph is a sequence of {@link Column}s. A column holds one {@link Lane} for a sequential
 * stage, or one lane per branch for parallel stages. A lane is a sequence of {@link Stage}s; a
 * stage with nested stages (Declarative {@code stages} / {@code parallel} inside a stage) has
 * {@link Stage#getChildren() children} that form a graph of their own.
 *
 * <p>Rendered by {@code StageGraph/graph.jelly}, which includes itself for nested graphs (a Jelly
 * tag file cannot call itself, Stapler would compile it endlessly).
 */
@Restricted(NoExternalUse.class)
public final class StageGraph {

    static final StageGraph EMPTY = new StageGraph(List.of());

    @NonNull
    private final List<Column> columns;

    StageGraph(@NonNull List<Column> columns) {
        this.columns = List.copyOf(columns);
    }

    @NonNull
    public List<Column> getColumns() {
        return columns;
    }

    public boolean isEmpty() {
        return columns.isEmpty();
    }

    /** The first stage with that name, depth first; for tests. */
    @CheckForNull
    Stage find(@NonNull String stageName) {
        for (Column column : columns) {
            for (Lane lane : column.getLanes()) {
                for (Stage stage : lane.getStages()) {
                    Stage found = stage.find(stageName);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    @Override
    public String toString() {
        return columns.toString();
    }

    /** Stages that run one after the other or, if {@link #isParallel()}, side by side. */
    public static final class Column {

        @NonNull
        private final List<Lane> lanes;

        Column(@NonNull List<Lane> lanes) {
            this.lanes = List.copyOf(lanes);
        }

        @NonNull
        public List<Lane> getLanes() {
            return lanes;
        }

        public boolean isParallel() {
            return lanes.size() > 1;
        }

        @Override
        public String toString() {
            return lanes.toString();
        }
    }

    /** One branch of a parallel block, or the single lane of a sequential column. */
    public static final class Lane {

        @NonNull
        private final List<Stage> stages;

        Lane(@NonNull List<Stage> stages) {
            this.stages = List.copyOf(stages);
        }

        @NonNull
        public List<Stage> getStages() {
            return stages;
        }

        @Override
        public String toString() {
            return stages.toString();
        }
    }

    /** One stage of the graph. */
    public static final class Stage {

        @NonNull
        private final String name;

        @NonNull
        private final StageState state;

        /** Milliseconds, {@code -1} if unknown. */
        private final long durationMillis;

        @NonNull
        private final StageGraph children;

        Stage(@NonNull String name, @NonNull StageState state, long durationMillis, @NonNull StageGraph children) {
            this.name = name;
            this.state = state;
            this.durationMillis = durationMillis;
            this.children = children;
        }

        @NonNull
        public String getName() {
            return name;
        }

        @NonNull
        public StageState getState() {
            return state;
        }

        public long getDurationMillis() {
            return durationMillis;
        }

        /** Nested stages, empty for a leaf stage. */
        @NonNull
        public StageGraph getChildren() {
            return children;
        }

        public boolean isGroup() {
            return !children.isEmpty();
        }

        /** "name – state description – duration", used as tooltip. */
        @NonNull
        public String getTooltip() {
            StringBuilder sb = new StringBuilder(name).append(" – ").append(state.getDescription());
            String duration = getDurationString();
            if (!duration.isEmpty()) {
                sb.append(" – ").append(duration);
            }
            return sb.toString();
        }

        @NonNull
        public String getDurationString() {
            return durationMillis < 0 ? "" : Util.getTimeSpanString(durationMillis);
        }

        @CheckForNull
        Stage find(@NonNull String stageName) {
            if (name.equals(stageName)) {
                return this;
            }
            return children.find(stageName);
        }

        @Override
        public String toString() {
            return name + " " + state + (children.isEmpty() ? "" : " " + children);
        }
    }
}
