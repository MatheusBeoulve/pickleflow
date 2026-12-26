package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.reporting.api.RunListener;

import java.util.Objects;

/**
 * Writes a run as TeamCity service messages ({@code ##teamcity[...]}), as they happen, for TeamCity and JetBrains
 * IDEs: features, rules, outlines and examples as suites, each message in the flow of its feature, since features run
 * in parallel, and its node's place as a {@code pickleflow://} location hint.
 *
 * <p>How much of the tree is written is its {@link Detail}: scenarios are the tests, as TeamCity counts, tracks and
 * mutes them; as a tree, for an IDE's test tree, scenarios are suites of their steps, a scenario's attempts after the
 * first suites of their own, and arounds, when shown, suites of what they wrap, every node carrying its kind as
 * {@code metainfo}.</p>
 *
 * @since 0.1.0
 */
public final class TeamCityListener implements RunListener {

    private final RunListener mode;

    /**
     * How much of the tree the messages show.
     *
     * @since 0.1.0
     */
    public enum Detail {
        /** Scenarios as the tests, for TeamCity. */
        SCENARIOS,
        /** The Gherkin tree, scenarios as suites of their steps, for an IDE. */
        STEPS,
        /**
         * The whole tree, for an IDE: the Gherkin tree, and the arounds and configurers wrapping its nodes, each named
         * with its kind, such as {@code @fraud-check (around)}.
         */
        AROUNDS
    }

    /**
     * @param out    where to write the messages, each in one piece
     * @param detail how much of the tree to write
     */
    public TeamCityListener(Appendable out, Detail detail) {
        Objects.requireNonNull(out, "out");
        this.mode = switch (Objects.requireNonNull(detail, "detail")) {
            case SCENARIOS -> new TeamCityTests(out);
            case STEPS -> new TeamCityTree(out, false);
            case AROUNDS -> new TeamCityTree(out, true);
        };
    }

    @Override
    public void on(RunEvent event) {
        mode.on(Objects.requireNonNull(event, "event"));
    }

    @Override
    public void close() {
        mode.close();
    }
}
