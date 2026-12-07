package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.StepAction;
import io.pickleflow.platform.api.StepDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The features of {@link ExecutableSpecification}s, read when a run starts from where the compilation found them, and
 * bound to its glue.
 */
class SpecificationsTest {

    /** Resolves text as written. */
    private final ResolverFactory resolvers = path -> new Resolver() {
        @Override
        public String text(String raw) {
            return raw;
        }

        @Override
        public Object value(String raw) {
            return raw;
        }
    };
    private final DefaultEngine engine = new DefaultEngine(resolvers, 1, Clock.systemUTC());
    private final List<String> ran = Collections.synchronizedList(new ArrayList<>());

    @TempDir
    Path classes;

    @Test
    void aRunReadsTheFeaturesAsTheyAreWhenItStartsNewFilesIncluded() throws IOException {
        write("features/cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given a cart of 2 items
                """);
        ExecutableSpecification specification = specification(
                step("a cart of {int} items", (lifetime, values, argument) -> ran.add("cart " + values.get(0))));

        assertThat(run(specification).status()).isEqualTo(Status.PASSED);
        assertThat(ran).containsExactly("cart 2");

        write("features/cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given a cart of 5 items
                """);
        write("features/more.feature", """
                Feature: More
                  Scenario: Add more
                    Given a cart of 7 items
                """);
        ran.clear();

        assertThat(run(specification).status()).isEqualTo(Status.PASSED);
        assertThat(ran).as("the edit and the file added since compiling").containsExactly("cart 5", "cart 7");
    }

    @Test
    void aFileThatCannotBeReadOrBoundFailsAloneSayingWhy() throws IOException {
        write("features/broken.feature", """
                Feature: Broken
                  Scenario: S
                    Given a step
                      | a | b |
                      | c |
                """);
        write("features/twice.feature", """
                Feature: Twice
                  Scenario: S
                    Given a cart of 2 items
                """);
        write("features/fine.feature", """
                Feature: Fine
                  Scenario: S
                    Given nothing much
                """);
        List<Event> events = Collections.synchronizedList(new ArrayList<>());
        ExecutableSpecification specification = specification(
                step("a cart of {int} items", (lifetime, values, argument) -> { }),
                step("a cart of {} items", (lifetime, values, argument) -> { }),
                step("nothing much", (lifetime, values, argument) -> ran.add("fine")));

        Result result = launcher(specification).listener(events::add).build().run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(ran).containsExactly("fine");
        assertThat(completed(events, "features/broken.feature").result().failure())
                .hasMessageStartingWith("features/broken.feature cannot be read: ");
        assertThat(completed(events, "features/twice.feature").result().failure())
                .hasMessageContaining("features/twice.feature:3: step 'a cart of 2 items' matches more than one");
    }

    @Test
    void aFeatureIsReadInTheDialectItsHeaderNamesFromTheJarsOnTheClassPath() throws IOException {
        write("features/carrinho.feature", """
                # language: pt
                Funcionalidade: Carrinho
                  Cenário: Adicionar
                    Dado a cart of 3 items
                """);

        Result result = run(specification(
                step("a cart of {int} items", (lifetime, values, argument) -> ran.add("cart " + values.get(0)))));

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(ran).containsExactly("cart 3");
    }

    @Test
    void glueOfAPackageReachesOnlyTheFeaturesOfThatPackage() throws IOException {
        write("features/shop/cart.feature", """
                Feature: Shop
                  Scenario: S
                    Given a shop step
                """);
        write("features/admin/users.feature", """
                Feature: Admin
                  Scenario: S
                    Given a shop step
                """);
        StepDefinition shopOnly = new StepDefinition(type("a shop step"), GlueFilter.NONE, "features.shop", null,
                (lifetime, values, argument) -> ran.add("shop"), List.of());
        List<Event> events = Collections.synchronizedList(new ArrayList<>());

        Result result = launcher(new LauncherTest.Specification(List.of(location()), List.of(shopOnly), List.of(),
                List.of(), List.of())).listener(events::add).build().run();

        assertThat(result.status()).isEqualTo(Status.PENDING);
        assertThat(ran).containsExactly("shop");
        assertThat(events).filteredOn(event -> event instanceof Completed && event.node() instanceof Leaf)
                .extracting(event -> ((Completed) event).result().status())
                .containsExactlyInAnyOrder(Status.PASSED, Status.PENDING);
    }

    private Result run(ExecutableSpecification specification) {
        return launcher(specification).build().run();
    }

    private Launcher.Builder launcher(ExecutableSpecification specification) {
        URLClassLoader loader;
        try {
            loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, getClass().getClassLoader());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        // discovering through a loader with no specifications listed: its class path holds the features
        return Launcher.builder(engine, new TestObjectContainer(), resolvers)
                .discover(loader)
                .specifications(List.of(specification));
    }

    private ExecutableSpecification specification(StepDefinition... steps) {
        return new LauncherTest.Specification(List.of(location()), List.of(steps), List.of(), List.of(), List.of());
    }

    /** The class path's {@code features} directory, as the compilation found it. */
    private FeatureLocation location() {
        try (var files = Files.walk(classes.resolve("features"))) {
            return new FeatureLocation.Classpath("features", files.filter(Files::isRegularFile)
                    .map(file -> classes.relativize(file).toString().replace('\\', '/'))
                    .toList());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static StepDefinition step(String pattern, StepAction action) {
        return new StepDefinition(type(pattern), GlueFilter.NONE, null, null, action, List.of());
    }

    private static StepType type(String pattern) {
        return new StepType("Glue#" + pattern, StepType.Kind.ANY, pattern, StepType.PatternKind.EXPRESSION,
                List.of(), StepType.Argument.NONE, "", "", "");
    }

    private void write(String path, String text) throws IOException {
        Path file = classes.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static Completed completed(List<Event> events, String id) {
        return events.stream()
                .filter(event -> event instanceof Completed && event.node().descriptor().id().equals(id))
                .map(Completed.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no Completed for " + id));
    }
}
