package io.pickleflow.processor;

import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Finished;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Permit;
import io.pickleflow.platform.api.Result;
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
 * What tags and glue hooks add to the tree: constraints from {@code @SharedResource} and {@code @Group} tags, arounds
 * from {@code @Around} methods, and {@code @Where} narrowing steps and arounds.
 */
class TagBehaviorTest {

    private static final String TAGS = """
            package tags;

            import io.pickleflow.gherkin.model.tag.Meta;
            import io.pickleflow.processor.api.Group;
            import io.pickleflow.processor.api.SharedResource;
            import java.lang.annotation.*;

            public final class Tags {
                private Tags() {
                }

                @Meta(repeatable = true)
                @SharedResource(accessAttribute = "mode")
                @Retention(RetentionPolicy.RUNTIME)
                public @interface ResourceLock {
                    enum Mode { READ, WRITE }

                    String value();

                    Mode mode() default Mode.WRITE;
                }

                @Meta
                @Group(strategy = Group.Strategy.POOL, concurrency = 2)
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Browser {
                }

                @Meta
                @Group
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Lane {
                    String value();
                }

                @Meta
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Smoke {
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
    void sharedResourcesAndGroupsConstrainTheNodesCarryingThem() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Tags", TAGS)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        # extended: true
                        @Browser
                        Feature: Shop
                          @ResourceLock("db")
                          Rule: Payments
                            @ResourceLock(value = "cache", mode = READ) @Lane("payments")
                            Scenario: Pay
                              Given a step

                            @ResourceLock("outline")
                            Scenario Outline: Refund <n>
                              Given a step
                              @Lane("refunds")
                              Examples:
                                | n |
                                | 1 |
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Container feature = (Container) compilation.plan().children().get(0);
        Container rule = (Container) feature.children().get(0);
        Container scenario = (Container) rule.children().get(0);
        Container outline = (Container) rule.children().get(1);
        Container examples = (Container) outline.children().get(0);
        Node row = examples.children().get(0);

        assertThat(feature.constraints()).containsExactly(new Permit("Browser", 2));
        assertThat(rule.constraints()).containsExactly(new Lock("db", Lock.Access.WRITE));
        assertThat(scenario.constraints()).containsExactly(new Lock("cache", Lock.Access.READ),
                new Permit("payments", 1));
        assertThat(outline.constraints()).containsExactly(new Lock("outline", Lock.Access.WRITE));
        assertThat(examples.constraints()).containsExactly(new Permit("refunds", 1));
        assertThat(row.constraints()).as("a row's tags are its outline's and Examples'").isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
    }

    @Test
    void tagsNamingOnePoolMustGiveItOneSize() {
        String pools = """
                package tags;

                import io.pickleflow.gherkin.model.tag.Meta;
                import io.pickleflow.processor.api.Group;
                import java.lang.annotation.*;

                public final class Pools {
                    private Pools() {
                    }

                    @Meta
                    @Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = 2)
                    @Retention(RetentionPolicy.RUNTIME)
                    public @interface Chrome {
                    }

                    @Meta
                    @Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = %d)
                    @Retention(RetentionPolicy.RUNTIME)
                    public @interface Firefox {
                    }
                }
                """;
        String feature = """
                Feature: Shop
                  @Chrome
                  Scenario: In Chrome
                    Given a step

                  @Firefox
                  Scenario: In Firefox
                    Given a step
                """;

        Compilation disagreeing = new Compilation(directory.resolve("disagreeing"))
                .source("tags.Pools", pools.formatted(3))
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", feature)
                .compile();
        Compilation agreeing = new Compilation(directory.resolve("agreeing"))
                .source("tags.Pools", pools.formatted(2))
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", feature)
                .compile();

        assertThat(disagreeing.success()).isFalse();
        assertThat(disagreeing.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .isEqualTo("PickleFlow: features/shop.feature:7: @Firefox gives pool 'browsers' 3 permits, but "
                        + "@Chrome gave it 2; every @Group naming a pool must give it the same size"
                        + " [jvm/TAG_CONSTRAINT_INVALID]");
        assertThat(agreeing.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(agreeing.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
    }

    @Test
    void aResourceWrittenAsAnExpressionFailsTheCompilation() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Tags", TAGS)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        # extended: true
                        Feature: Shop
                          @ResourceLock("${database}")
                          Scenario: Pay
                            Given a step
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/shop.feature:4", "must be a constant", "${database}");
    }

    @Test
    void tagsAreCheckedAgainstTheirMetaAnnotationsWhenCompiling() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Tags", TAGS)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        # extended: true
                        Feature: Shop
                          @ResourceLock(mode = WRITE)
                          Scenario: Pay
                            Given a step
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/shop.feature:3", "META_TAG_ATTRIBUTE_MISSING");
    }

    @Test
    void aroundsWrapTheLifetimesOfTheirScopeOutermostFirst() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Tags", TAGS)
                .source("hooks.AroundScenario", """
                        package hooks;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.glue.annotation.api.Around;
                        import java.lang.annotation.*;

                        @Around(scope = "scenario")
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface AroundScenario {
                            @AliasFor(annotation = Around.class)
                            int order() default 0;
                        }
                        """)
                .source("hooks.Hooks", """
                        package hooks;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.processor.Calls;
                        import tags.Tags;

                        class Hooks {
                            @Around(scope = "feature")
                            static void feature(Execution feature) throws Throwable {
                                Calls.add("feature " + feature.node().descriptor().name());
                                feature.proceed();
                            }

                            @AroundScenario(order = 2)
                            void inner(Execution scenario) throws Throwable {
                                Calls.add("inner");
                                scenario.proceed();
                            }

                            @Around(scope = "scenario", order = 1)
                            void outer(Execution scenario) throws Throwable {
                                Calls.add("outer " + scenario.node().descriptor().name());
                                scenario.proceed();
                                Calls.add("outer done");
                            }

                            @Where("@db")
                            @Around(scope = "scenario", order = 3)
                            void database(Execution scenario) throws Throwable {
                                Calls.add("database");
                                scenario.proceed();
                            }

                            @Tags.Smoke
                            @Around(scope = "scenario", order = 4)
                            void smoke(Execution scenario) throws Throwable {
                                Calls.add("smoke");
                                scenario.proceed();
                            }
                        }
                        """)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        Feature: Shop
                          @db
                          Scenario: With database
                            Given a step

                          @Smoke
                          Scenario: Smoke only
                            Given a step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("feature Shop",
                "outer With database", "inner", "database", "step", "outer done",
                "outer Smoke only", "inner", "smoke", "step", "outer done");
    }

    @Test
    void whereNarrowsWhichStepDefinitionAScenarioRuns() {
        Compilation compilation = new Compilation(directory)
                .source("shop.WebSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        @Where("@web")
                        class WebSteps {
                            @Given("the shopper pays")
                            void pay() {
                                Calls.add("web");
                            }
                        }
                        """)
                .source("shop.ApiSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class ApiSteps {
                            @Where("not @web and not @manual")
                            @Given("the shopper pays")
                            void pay() {
                                Calls.add("api");
                            }
                        }
                        """)
                .feature("features/pay.feature", """
                        Feature: Paying
                          @web
                          Scenario: In the browser
                            Given the shopper pays

                          Scenario: Through the API
                            Given the shopper pays

                          @manual
                          Scenario: By hand
                            Given the shopper pays
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        // checked as editors check it: no definition its filters leave in matches the step
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/pay.feature:11", "STEP_FILTERED_OUT");
        Result result = compilation.run(Map.of(), new ArrayList<>());
        assertThat(result.status()).as("the scenario run by hand is pending").isEqualTo(Status.PENDING);
        assertThat(Calls.take()).containsExactly("web", "api");
    }

    @Test
    void aNarrowedStepSpecializesOneThatAppliesEverywhere() {
        Compilation compilation = new Compilation(directory)
                .source("shop.PaySteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class PaySteps {
                            @Where("@web")
                            @Given("the shopper pays")
                            void inTheBrowser() {
                                Calls.add("browser");
                            }

                            @Given("the shopper pays")
                            void anyway() {
                                Calls.add("anyway");
                            }
                        }
                        """)
                .feature("features/pay.feature", """
                        Feature: Paying
                          @web
                          Scenario: In the browser
                            Given the shopper pays
                          Scenario: Elsewhere
                            Given the shopper pays
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("browser", "anyway");
    }

    @Test
    void stepsTheirFiltersBothNarrowToAScenarioAreStillAmbiguous() {
        Compilation compilation = new Compilation(directory)
                .source("shop.WebSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class WebSteps {
                            @Where("@web")
                            @Given("the shopper pays")
                            void pay() {
                            }

                            @Where("not @mobile")
                            @Given("the shopper pays")
                            void anyway() {
                            }
                        }
                        """)
                .feature("features/pay.feature", """
                        Feature: Paying
                          @web
                          Scenario: In the browser
                            Given the shopper pays
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/pay.feature:4", "more than one step definition");
    }

    @Test
    void aroundsThatCannotWrapAreErrorsOnTheirMethods() {
        Compilation compilation = new Compilation(directory)
                .source("hooks.Hooks", """
                        package hooks;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Execution;

                        class Hooks {
                            @Around(scope = "step")
                            void step(Execution step) {
                            }

                            @Around(scope = "scenario")
                            void nothing() {
                            }

                            @Where("@a and")
                            @Around(scope = "scenario")
                            void broken(Execution scenario) {
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        List<String> errors = compilation.messages(Diagnostic.Kind.ERROR);
        assertThat(errors).hasSize(3);
        assertThat(errors.get(0)).isEqualTo(
                "PickleFlow: no node opens the scope 'step'; the scopes are run, feature, rule and scenario");
        assertThat(errors.get(1)).isEqualTo(
                "PickleFlow: an around method takes the wrapped run, an io.pickleflow.platform.api.Execution");
        assertThat(errors.get(2)).startsWith("PickleFlow: @Where(\"@a and\") cannot be read");
    }

    @Test
    void featuresMissingRequiredMetaTagFailCompilation() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Owner", """
                        package tags;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.*;

                        @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, required = MetaTarget.FEATURE)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {
                            String value();
                        }
                        """)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        # extended: true
                        Feature: Shop
                          Scenario: Pay
                            Given a step
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/shop.feature:2:", "@Owner is required on every feature", "[gherkin/META_TAG_MISSING]");
        assertThat(compilation.generated()).noneMatch(name -> name.startsWith(SpecificationWriter.PACKAGE + "."));
    }

    @Test
    void scenarioRequiredMetaTagCanBeCarriedOrInherited() {
        String priority = """
                package tags;

                import io.pickleflow.gherkin.model.tag.Meta;
                import io.pickleflow.gherkin.model.tag.MetaTarget;
                import java.lang.annotation.*;

                @Meta(required = MetaTarget.SCENARIO)
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Priority {
                }
                """;
        Compilation missing = new Compilation(directory.resolve("missing"))
                .source("tags.Priority", priority)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        Feature: Shop
                          Scenario: Pay
                            Given a step
                        """)
                .compile();
        Compilation inherited = new Compilation(directory.resolve("inherited"))
                .source("tags.Priority", priority)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        Feature: Shop
                          @Priority
                          Rule: Payments
                            Scenario: Inherited
                              Given a step

                          @Priority
                          Scenario: Direct
                            Given a step
                        """)
                .compile();

        assertThat(missing.success()).isFalse();
        assertThat(missing.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/shop.feature:2:", "@Priority is required on every scenario", "[gherkin/META_TAG_MISSING]");
        assertThat(inherited.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(inherited.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
    }

    @Test
    void reportsMultipleRuntimeBindingErrorsInASingleCompilation() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Tags", TAGS)
                .source("shop.Steps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class Steps {
                            @Given("first")
                            void first() {
                            }
                        }
                        """)
                .feature("features/shop.feature", """
                        # extended: true
                        Feature: Errors
                          @ResourceLock("${bad_lock}")
                          Scenario: Dynamic lock
                            Given first

                          @ResourceLock("${bad_lock_2}")
                          Scenario: Second dynamic lock
                            Given first
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).hasSize(2);
    }

    private static final String LEVEL_TAG = """
            package tags;

            import io.pickleflow.gherkin.model.tag.Meta;
            import io.pickleflow.gherkin.model.tag.MetaTarget;
            import java.lang.annotation.*;

            @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
            @Retention(RetentionPolicy.RUNTIME)
            @Target({ElementType.TYPE, ElementType.METHOD})
            public @interface Level {
                int value();
            }
            """;

    private static final String LEVEL_HOOKS = """
            package shop;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.platform.api.Execution;
            import io.pickleflow.processor.Calls;
            import tags.Level;

            class LevelHooks {
                @Level(2)
                @Around(scope = "scenario")
                void levelTwo(Execution scenario) throws Throwable {
                    Calls.add("two " + scenario.node().descriptor().name());
                    scenario.proceed();
                }

                @Where("@Level(value >= 3)")
                @Around(scope = "scenario")
                void atLeastThree(Execution scenario) throws Throwable {
                    Calls.add("three+ " + scenario.node().descriptor().name());
                    scenario.proceed();
                }

                @Given("a step")
                void step() {
                    Calls.add("step");
                }
            }
            """;

    private static final String LEVEL_FEATURE = """
            # extended: true
            @Level(2)
            Feature: Levels
              Scenario: Inherits
                Given a step
              @Level("${lvl}")
              Scenario: Configured
                Given a step
            """;

    @Test
    void theNearestTagDecidesGlueFiltersAndTheirPlaceholdersAreReadFromTheConfiguration() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Level", LEVEL_TAG)
                .source("shop.LevelHooks", LEVEL_HOOKS)
                .feature("features/levels.feature", LEVEL_FEATURE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of("lvl", "3"), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        // the scenario's own @Level(3) hides the feature's @Level(2), and its placeholder is read before filtering
        assertThat(Calls.take()).containsExactly("two Inherits", "step", "three+ Configured", "step");
    }

    @Test
    void aScenarioWithAnInvalidTagFailsAloneAndTheOthersRun() {
        Compilation compilation = new Compilation(directory)
                .source("tags.Level", LEVEL_TAG)
                .source("shop.LevelHooks", LEVEL_HOOKS)
                .feature("features/levels.feature", LEVEL_FEATURE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(Map.of("lvl", "high"), events);

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(Calls.take()).containsExactly("two Inherits", "step");
        assertThat(events).filteredOn(event -> event instanceof Finished finished
                        && finished.node().descriptor().kind() == Descriptor.Kind.SCENARIO)
                .extracting(event -> event.node().descriptor().name() + " "
                        + ((Finished) event).result().status())
                .containsExactly("Inherits PASSED", "Configured FAILED");
    }
}
