package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.reporting.api.RunListener;

import java.util.Objects;

/**
 * Writes a run as TeamCity service messages ({@code ##teamcity[...]}), as they happen, for TeamCity and JetBrains
 * IDEs: features, rules, outlines and examples as suites, each message in the flow of its feature, since features run
 * in parallel, and its node's place as a {@code pickleflow://} location hint.
 *
 * <p>Scenarios are the tests, as TeamCity counts, tracks and mutes them; as a tree, for an IDE's test tree, scenarios
 * are suites of their steps, arounds suites of what they wrap, and a scenario's attempts after the first suites of
 * their own, every node carrying its kind as {@code metainfo}.</p>
 *
 * @since 0.1.0
 */
public final class TeamCityListener implements RunListener {

    private final RunListener mode;

    /**
     * @param out  where to write the messages, each in one piece
     * @param tree whether to write the whole tree, steps and arounds included, for an IDE, rather than scenarios as
     *             tests
     */
    public TeamCityListener(Appendable out, boolean tree) {
        Objects.requireNonNull(out, "out");
        this.mode = tree ? new TeamCityTree(out) : new TeamCityTests(out);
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
