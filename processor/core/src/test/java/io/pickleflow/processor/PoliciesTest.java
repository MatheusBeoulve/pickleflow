package io.pickleflow.processor;

import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Event;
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
 * Tag policies: a {@code @Meta} annotation carrying {@code @PolicyBy} wraps every scenario carrying its tag, the policy
 * constructed with the tag as an instance of the annotation.
 */
class PoliciesTest {

    private static final String RETRY = """
            package policy;

            import io.pickleflow.gherkin.model.tag.Meta;
            import io.pickleflow.gherkin.model.tag.MetaTarget;
            import io.pickleflow.processor.api.PolicyBy;
            import java.lang.annotation.*;

            @Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO})
            @PolicyBy(value = RetryPolicy.class, order = 2)
            @Retention(RetentionPolicy.RUNTIME)
            public @interface Retry {
                int maxAttempts() default 3;

                String reason() default "";

                String[] labels() default {};
            }
            """;

    private static final String RETRY_POLICY = """
            package policy;

            import io.pickleflow.platform.api.Execution;
            import io.pickleflow.platform.api.Middleware;
            import io.pickleflow.processor.Calls;

            public final class RetryPolicy implements Middleware {
                private final Retry retry;

                public RetryPolicy(Retry retry) {
                    this.retry = retry;
                }

                @Override
                public void execute(Execution execution) throws Throwable {
                    for (int attempt = 1; ; attempt++) {
                        Calls.add("attempt " + execution.attempt() + " of " + retry.maxAttempts());
                        try {
                            execution.proceed();
                            return;
                        } catch (AssertionError e) {
                            if (attempt >= retry.maxAttempts()) {
                                throw e;
                            }
                        }
                    }
                }
            }
            """;

    private static final String FLAKY_STEPS = """
            package shop;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.processor.Calls;

            class FlakySteps {
                static int runs;

                @Given("a flaky step")
                void flaky() {
                    if (runs++ == 0) {
                        throw new AssertionError("first run");
                    }
                    Calls.add("passed");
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
    void aPolicyWrapsEveryScenarioCarryingItsTagByInheritance() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("shop.FlakySteps", FLAKY_STEPS)
                .feature("features/flaky.feature", """
                        # extended: true
                        @Retry(maxAttempts = 2)
                        Feature: Flaky
                          Scenario: Second time lucky
                            Given a flaky step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generated()).contains("policy.Retry__Tag");
        List<Event> events = new ArrayList<>();

        Result result = compilation.run(Map.of(), events);

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("attempt 1 of 2", "attempt 2 of 2", "passed");
        Completed scenario = events.stream()
                .filter(event -> event instanceof Completed completed
                        && completed.node().descriptor().name().equals("Second time lucky"))
                .map(Completed.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(scenario.attempts()).isEqualTo(2);
        assertThat(scenario.result().status()).isEqualTo(Status.PASSED);
    }

    @Test
    void policiesWrapInTheirOrder() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("policy.Inspect", """
                        package policy;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Meta
                        @PolicyBy(value = Inspect.Policy.class, order = 1)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Inspect {
                            final class Policy implements Middleware {
                                public Policy(Inspect inspect) {
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Calls.add("inspect");
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/order.feature", """
                        # extended: true
                        Feature: Order
                          @Retry(maxAttempts = 4) @Inspect
                          Scenario: Ordered
                            Given a flaky step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).as("@Inspect (order 1) wraps @Retry (order 2)")
                .containsExactly("inspect", "attempt 1 of 4", "passed");
        assertThat(compilation.generatedSource("policy.Retry__Tag"))
                .contains("public final class Retry__Tag implements Retry",
                        "return other instanceof Retry that && maxAttempts == that.maxAttempts()");
    }

    @Test
    void aGeneratedTagEqualsAndHashesAsTheAnnotationReflectionGives() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", RETRY.replace("@PolicyBy(value = RetryPolicy.class, order = 2)",
                        "@PolicyBy(CompareTag.Policy.class)"))
                .source("policy.Reflected", """
                        package policy;

                        @Retry(maxAttempts = 4, reason = "flaky", labels = {"a", "b"})
                        public final class Reflected {
                        }
                        """)
                .source("policy.Compare", """
                        package policy;

                        import io.pickleflow.processor.Calls;

                        public final class Compare {
                            private Compare() {
                            }

                            public static void compare(Retry generated) {
                                Retry reflected = Reflected.class.getAnnotation(Retry.class);
                                Calls.add("equal " + generated.equals(reflected) + " " + reflected.equals(generated));
                                Calls.add("hash " + (generated.hashCode() == reflected.hashCode()));
                                Calls.add("type " + generated.annotationType().getSimpleName());
                            }
                        }
                        """)
                .source("policy.CompareTag", """
                        package policy;

                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;

                        public final class CompareTag {
                            private CompareTag() {
                            }

                            public static final class Policy implements Middleware {
                                private final Retry retry;

                                public Policy(Retry retry) {
                                    this.retry = retry;
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Compare.compare(retry);
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/same.feature", """
                        # extended: true
                        Feature: Same
                          @Retry(maxAttempts = 4, reason = "flaky", labels = ["a", "b"])
                          Scenario: Compared
                            Given a flaky step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("equal true true", "hash true", "type Retry", "passed");
    }

    @Test
    void aValueWrittenAsAPlaceholderIsReadWhenThePolicyRuns() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("shop.FlakySteps", FLAKY_STEPS)
                .feature("features/flaky.feature", """
                        # extended: true
                        Feature: Flaky
                          @Retry(maxAttempts = "${attempts}")
                          Scenario: Configured
                            Given a flaky step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of("attempts", 5), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("attempt 1 of 5", "attempt 2 of 5", "passed");
    }

    @Test
    void dynamicExpressionsWorkInArrayAndNestedAnnotationAttributes() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Outer", """
                        package policy;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Meta
                        @PolicyBy(Outer.Policy.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Outer {
                            String[] labels() default {};

                            Inner detail() default @Inner(name = "none");

                            @Meta
                            @Retention(RetentionPolicy.RUNTIME)
                            @interface Inner {
                                String name();
                            }

                            final class Policy implements Middleware {
                                private final Outer outer;

                                public Policy(Outer outer) {
                                    this.outer = outer;
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Calls.add(String.join(",", outer.labels()) + " " + outer.detail().name());
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/dynamic.feature", """
                        # extended: true
                        Feature: Dynamic
                          @Outer(labels = ["${env}", "fixed"], detail = { name = "${target}" })
                          Scenario: Configured
                            Given a flaky step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of("env", "prod", "target", "eu"), new ArrayList<>()).status())
                .isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("prod,fixed eu", "passed");
    }

    @Test
    void dynamicEnumValuesNormalizeAndInvalidDynamicCharsFailTheirScenario() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Level", """
                        package policy;

                        public enum Level { LOW, WARN, HIGH }
                        """)
                .source("policy.Alert", """
                        package policy;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Meta
                        @PolicyBy(Alert.Policy.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Alert {
                            Level level();

                            char mark() default '!';

                            final class Policy implements Middleware {
                                private final Alert alert;

                                public Policy(Alert alert) {
                                    this.alert = alert;
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Calls.add(alert.mark() + ":" + alert.level());
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/alert.feature", """
                        # extended: true
                        Feature: Alert
                          @Alert(level = "${lvl}", mark = "${mark}")
                          Scenario: One
                            Given a flaky step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of("lvl", "warn", "mark", "*"), new ArrayList<>()).status())
                .isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("*:WARN", "passed");

        assertThat(compilation.run(Map.of("lvl", "Level.HIGH", "mark", "?"), new ArrayList<>()).status())
                .isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("?:HIGH", "passed");

        Result badChar = compilation.run(Map.of("lvl", "HIGH", "mark", "ab"), new ArrayList<>());
        assertThat(badChar.status()).isEqualTo(Status.FAILED);
        // read when the run starts, the value is validated as one written in the file: its scenario fails
        assertThat(badChar.failure().getCause()).isInstanceOf(AssertionError.class)
                .hasMessageContaining("expected single character, got 'ab'");
    }

    @Test
    void markerAnnotationsAndPrimitiveAndArrayClassAttributesCompileAndRun() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Marker", """
                        package policy;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Meta
                        @PolicyBy(Marker.Policy.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Marker {
                            final class Policy implements Middleware {
                                private final Marker marker;

                                public Policy(Marker marker) {
                                    this.marker = marker;
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Calls.add("marker " + marker.equals(marker));
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("policy.TypesTag", """
                        package policy;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Meta
                        @PolicyBy(TypesTag.Policy.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface TypesTag {
                            Class<?> primitive();

                            Class<?> array();

                            Class<? extends Number> number();

                            final class Policy implements Middleware {
                                private final TypesTag tag;

                                public Policy(TypesTag tag) {
                                    this.tag = tag;
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Calls.add(tag.primitive().getName() + " " + tag.array().isArray() + " "
                                            + tag.number().getName());
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/types.feature", """
                        # extended: true
                        Feature: Types
                          @Marker
                          @TypesTag(primitive = "int", array = "java.lang.String[]", number = "java.lang.Integer")
                          Scenario: Tagged
                            Given a flaky step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactlyInAnyOrder("marker true", "int true java.lang.Integer", "passed");
    }

    @Test
    void aPolicyClassThatCannotTakeTheTagIsAnErrorOnTheAnnotation() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", """
                        package policy;

                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;

                        public final class RetryPolicy implements Middleware {
                            public RetryPolicy() {
                            }

                            @Override
                            public void execute(Execution execution) throws Throwable {
                                execution.proceed();
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).containsExactly("PickleFlow: @PolicyBy(RetryPolicy"
                + ".class) needs a public, concrete Middleware class with a public constructor taking a @Retry");
    }

    @Test
    void aTagThatIsNotRepeatableCountsOnceAsTheNodeNearestTheScenarioWritesIt() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/nearest.feature", """
                        # extended: true
                        @Retry(maxAttempts = 2)
                        Feature: Nearest
                          @Retry(maxAttempts = 5)
                          Scenario: Own
                            Given a flaky step

                          Scenario: Inherited
                            Given a flaky step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("attempt 1 of 5", "passed", "attempt 1 of 2", "passed");
    }

    @Test
    void aRepeatableTagGivesAPolicyEachTimeItIsWritten() {
        Compilation compilation = new Compilation(directory)
                .source("policy.Note", """
                        package policy;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Meta(repeatable = true, targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                        @PolicyBy(Note.Policy.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Note {
                            String value();

                            char mark() default '-';

                            final class Policy implements Middleware {
                                private final Note note;

                                public Policy(Note note) {
                                    this.note = note;
                                }

                                @Override
                                public void execute(Execution execution) throws Throwable {
                                    Calls.add(note.mark() + note.value());
                                    execution.proceed();
                                }
                            }
                        }
                        """)
                .source("shop.FlakySteps", FLAKY_STEPS.replace("runs++ == 0", "false"))
                .feature("features/notes.feature", """
                        # extended: true
                        @Note("feature")
                        Feature: Notes
                          @Note(value = "quote", mark = "'") @Note(value = "backslash", mark = "\\\\")
                          Scenario: Noted
                            Given a flaky step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("-feature", "'quote", "\\backslash", "passed");
    }

    @Test
    void aTagImplementationAnotherCompilationHoldsIsNotWrittenAgain() {
        Compilation main = new Compilation(directory.resolve("main"))
                .option("-Apickleflow.project=shop")
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("shop.FlakySteps", FLAKY_STEPS)
                .feature("features/main.feature", """
                        # extended: true
                        Feature: Main
                          @Retry(maxAttempts = 2)
                          Scenario: Main
                            Given a flaky step
                        """)
                .compile();
        Compilation tests = new Compilation(directory.resolve("tests"))
                .option("-Apickleflow.project=shop")
                .dependsOn(main)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/tests.feature", """
                        # extended: true
                        Feature: Tests
                          @Retry(maxAttempts = 3)
                          Scenario: Tests
                            Given a flaky step
                        """)
                .compile();
        assertThat(main.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(tests.messages(Diagnostic.Kind.ERROR)).isEmpty();

        assertThat(main.generated()).contains("policy.Retry__Tag");
        assertThat(tests.generated()).doesNotContain("policy.Retry__Tag");
        assertThat(tests.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
    }

    @Test
    void aTagImplementationAnEarlierBuildLeftInTheOutputIsWrittenAgain() {
        Compilation first = compileRetried();
        assertThat(first.generated()).contains("policy.Retry__Tag");

        Compilation again = compileRetried();

        assertThat(again.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(again.messages(Diagnostic.Kind.WARNING)).isEmpty();
        assertThat(again.generated()).contains("policy.Retry__Tag");
        assertThat(again.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
    }

    @Test
    void aWhereFilterOnTheTagNarrowsItsPolicyToMatchingScenarios() {
        String filtered = RETRY.replace("@PolicyBy(value = RetryPolicy.class, order = 2)",
                "@PolicyBy(value = RetryPolicy.class, order = 2)\n"
                        + "@io.pickleflow.glue.annotation.api.Where(\"@smoke\")");
        Compilation compilation = new Compilation(directory)
                .source("policy.Retry", filtered)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("shop.SimpleSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class SimpleSteps {
                            @Given("a step")
                            void step() {
                                Calls.add("step");
                            }
                        }
                        """)
                .feature("features/where.feature", """
                        # extended: true
                        @Retry(maxAttempts = 2)
                        Feature: Filtered
                          @smoke
                          Scenario: Smoked
                            Given a step
                          Scenario: Plain
                            Given a step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("attempt 1 of 2", "step", "step");
    }

    /** A compilation into the same output each time, as builds without a clean are. */
    private Compilation compileRetried() {
        return new Compilation(directory)
                .source("policy.Retry", RETRY)
                .source("policy.RetryPolicy", RETRY_POLICY)
                .source("shop.FlakySteps", FLAKY_STEPS)
                .feature("features/flaky.feature", """
                        # extended: true
                        Feature: Flaky
                          @Retry(maxAttempts = 2)
                          Scenario: Retried
                            Given a flaky step
                        """)
                .compile();
    }

}
