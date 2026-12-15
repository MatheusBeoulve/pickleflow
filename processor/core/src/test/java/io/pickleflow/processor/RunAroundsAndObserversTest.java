package io.pickleflow.processor;

import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Run-wide hooks: {@code @Around(scope = "run")} wraps the whole run once, and {@code @Observer} methods see its
 * events, through the specification a compilation generates.
 */
class RunAroundsAndObserversTest {

    private static final String HOOKS = """
            package hooks;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.platform.api.Completed;
            import io.pickleflow.platform.api.Descriptor;
            import io.pickleflow.platform.api.Event;
            import io.pickleflow.platform.api.Execution;
            import io.pickleflow.processor.Calls;

            class Hooks {
                private int events;

                @Around(scope = "run", order = 2)
                void inner(Execution run) throws Throwable {
                    Calls.add("inner " + run.node().descriptor().kind());
                    run.proceed();
                }

                @Around(scope = "run", order = 1)
                static void outer(Execution run) throws Throwable {
                    Calls.add("outer");
                    run.proceed();
                    Calls.add("outer done");
                }

                @Observer
                void scenarios(Completed completed) {
                    if (completed.node().descriptor().kind() == Descriptor.Kind.SCENARIO) {
                        Calls.add("completed " + completed.node().descriptor().name());
                    }
                }

                @Observer(order = 1)
                void all(Event event) {
                    events++;
                    if (event instanceof Completed && event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                        Calls.add(events + " events");
                    }
                }
            }
            """;

    private static final String STEPS = """
            package shop;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.processor.Calls;

            class Steps {
                @Given("a step")
                void step() {
                    Calls.add("step");
                }
            }
            """;

    @TempDir
    Path directory;

    @AfterEach
    void forgetCalls() {
        Calls.take();
    }

    @Test
    void runAroundsWrapTheRunOnceAndObserversSeeItsEvents() {
        Compilation compilation = new Compilation(directory)
                .source("hooks.Hooks", HOOKS)
                .source("shop.Steps", STEPS)
                .feature("features/a.feature", """
                        Feature: A
                          Scenario: First
                            Given a step
                        """)
                .feature("features/b.feature", """
                        Feature: B
                          Scenario: Second
                            Given a step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generatedSource(compilation.specification()))
                .as("the run around as the instance its bridge holds").contains("Hooks__PickleFlow.HOOK_");

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        // run, 2 features, 2 scenarios, 2 steps: each started, finished and completed
        assertThat(Calls.take()).containsExactly("outer", "inner RUN", "step", "completed First", "step",
                "completed Second", "outer done", "21 events");
    }

    @Test
    void aHookListedByTwoCompilationsOfARunRunsOnce() {
        Compilation main = new Compilation(directory.resolve("main"))
                .option("-Apickleflow.project=shop")
                .source("hooks.Hooks", HOOKS)
                .source("shop.Steps", STEPS)
                .feature("features/a.feature", """
                        Feature: A
                          Scenario: First
                            Given a step
                        """)
                .compile();
        Compilation tests = new Compilation(directory.resolve("tests"))
                .option("-Apickleflow.project=shop")
                .dependsOn(main)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/b.feature", """
                        Feature: B
                          Scenario: Second
                            Given a step
                        """)
                .compile();
        assertThat(main.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(tests.messages(Diagnostic.Kind.ERROR)).isEmpty();

        assertThat(tests.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        List<String> calls = Calls.take();
        assertThat(calls).as("both compilations' features, each hook once")
                .containsExactlyInAnyOrder("outer", "inner RUN", "step", "completed First", "step",
                        "completed Second", "outer done", "21 events");
        assertThat(calls.get(0)).isEqualTo("outer");
    }

    @Test
    void hooksThatCannotRunAreErrorsOnTheirMethods() {
        Compilation compilation = new Compilation(directory)
                .source("hooks.Hooks", """
                        package hooks;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Event;
                        import io.pickleflow.platform.api.Execution;

                        class Hooks {
                            @Observer
                            void two(Event event, Event other) {
                            }

                            @Observer
                            void text(String event) {
                            }

                            @Where("@smoke")
                            @Observer
                            void filtered(Event event) {
                            }

                            @Where("@smoke")
                            @Around(scope = "run")
                            void run(Execution run) {
                            }

                            @Observer
                            @Around(scope = "run")
                            void twice(Execution run) {
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).containsExactly(
                "PickleFlow: a run around wraps the whole run: @Where does not apply to it",
                "PickleFlow: an observer method takes the event it observes: an io.pickleflow.platform.api.Event,"
                        + " or a type of one",
                "PickleFlow: an observer method takes the event it observes: an io.pickleflow.platform.api.Event,"
                        + " or a type of one",
                "PickleFlow: an observer sees the whole run: @Where does not apply to it",
                "PickleFlow: a glue method is a converter, a step, an around or an observer, not more than one");
    }

    @Test
    void runHooksAcrossCompilationsRunInGlobalOrderAndHaveDistinctPackages() {
        Compilation library = new Compilation(directory.resolve("library"))
                .source("lib.LibHooks", """
                        package lib;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Completed;
                        import io.pickleflow.platform.api.Descriptor;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.processor.Calls;

                        @Glue(visibility = Glue.Visibility.LIBRARY)
                        public class LibHooks {
                            @Around(scope = "run", order = 10)
                            void lateAround(Execution run) throws Throwable {
                                Calls.add("late around");
                                run.proceed();
                            }

                            @Observer(order = 10)
                            void lateObserver(Completed event) {
                                if (event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                                    Calls.add("late observer");
                                }
                            }
                        }
                        """)
                .feature("features/lib.feature", "Feature: Lib\n")
                .compile();
        Compilation app = new Compilation(directory.resolve("app"))
                .dependsOn(library)
                .source("app.AppHooks", """
                        package app;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Completed;
                        import io.pickleflow.platform.api.Descriptor;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.processor.Calls;

                        class AppHooks {
                            @Around(scope = "run", order = -5)
                            void earlyAround(Execution run) throws Throwable {
                                Calls.add("early around");
                                run.proceed();
                            }

                            @Observer(order = -5)
                            void earlyObserver(Completed event) {
                                if (event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                                    Calls.add("early observer");
                                }
                            }
                        }
                        """)
                .feature("features/app.feature", "Feature: App\n")
                .compile();

        assertThat(library.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(app.messages(Diagnostic.Kind.ERROR)).isEmpty();
        List<String> librarySpecification = library.generatedWithIndex().stream()
                .filter(name -> name.startsWith(SpecificationWriter.PACKAGE + ".")).toList();
        List<String> appSpecification = app.generatedWithIndex().stream()
                .filter(name -> name.startsWith(SpecificationWriter.PACKAGE + ".")).toList();
        assertThat(librarySpecification).as("each compilation's in a package of its own")
                .singleElement().asString().startsWith("pickleflow.specification.s").endsWith(".SpecificationTest");
        assertThat(appSpecification).singleElement().asString()
                .startsWith("pickleflow.specification.s").endsWith(".SpecificationTest");
        assertThat(librarySpecification).isNotEqualTo(appSpecification);

        assertThat(app.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("early around", "late around", "early observer", "late observer");
    }
}
