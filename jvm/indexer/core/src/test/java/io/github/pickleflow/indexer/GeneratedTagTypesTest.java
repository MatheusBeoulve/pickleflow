package io.github.pickleflow.indexer;

import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tag classes the indexer generates for {@code @Meta} annotations, as the policy a tag gives receives them: each
 * attribute kind read from the feature file or from its default, and the annotation contract ({@code equals},
 * {@code hashCode}, {@code annotationType}) a policy may rely on.
 */
class GeneratedTagTypesTest {

    @TempDir
    Path dir;

    @AfterEach
    void clearCalls() {
        IndexerCalls.take();
    }

    @Test
    void readsLongFloatAndDoubleAttributesGivenAndDefaulted() {
        IndexerTestHarness harness = policyTag("Limits", """
                        long budget() default 9000000000L;
                        float ratio() default 0.5f;
                        double weight() default 2.25;
                        long[] ids() default {1L, 2L};
                        double[] scores() default {};
                        """, """
                        IndexerCalls.add("limits:" + tag.budget() + ":" + tag.ratio() + ":" + tag.weight() + ":"
                                + java.util.Arrays.toString(tag.ids()) + ":" + java.util.Arrays.toString(tag.scores()));
                        """)
                .feature("tags/limits.feature", """
                        # extended: true
                        Feature: Limits
                          @Limits
                          Scenario: Defaults
                            Given the tagged step runs

                          @Limits(budget = 12, ratio = 1.5, weight = 0.125, ids = [7, 8, 9], scores = [3.5])
                          Scenario: Given
                            Given the tagged step runs
                        """);

        assertThat(runPassing(harness)).containsExactly(
                "limits:9000000000:0.5:2.25:[1, 2]:[]",
                "limits:12:1.5:0.125:[7, 8, 9]:[3.5]");
    }

    @Test
    void readsBooleanIntAndEnumAttributes() {
        IndexerTestHarness harness = policyTag("Switches", """
                        boolean enabled() default true;
                        int count() default 3;
                        java.util.concurrent.TimeUnit unit() default java.util.concurrent.TimeUnit.SECONDS;
                        boolean[] flags() default {false, true};
                        """, """
                        IndexerCalls.add("switches:" + tag.enabled() + ":" + tag.count() + ":" + tag.unit() + ":"
                                + java.util.Arrays.toString(tag.flags()));
                        """)
                .feature("tags/switches.feature", """
                        # extended: true
                        Feature: Switches
                          @Switches
                          Scenario: Defaults
                            Given the tagged step runs

                          @Switches(enabled = FALSE, count = -4, unit = TimeUnit.minutes, flags = [true])
                          Scenario: Given
                            Given the tagged step runs
                        """);

        assertThat(runPassing(harness)).containsExactly(
                "switches:true:3:SECONDS:[false, true]",
                "switches:false:-4:MINUTES:[true]");
    }

    @Test
    void resolvesClassAttributesToPrimitivesArraysAndNamedClasses() {
        IndexerTestHarness harness = policyTag("Typed", """
                        Class<?> type() default String.class;
                        Class<?>[] more() default {};
                        """, """
                        StringBuilder more = new StringBuilder();
                        for (Class<?> type : tag.more()) {
                            more.append(type.getTypeName()).append(' ');
                        }
                        IndexerCalls.add("typed:" + tag.type().getTypeName() + ":" + more.toString().strip());
                        """)
                .feature("tags/typed.feature", """
                        # extended: true
                        Feature: Typed
                          @Typed
                          Scenario: Default
                            Given the tagged step runs

                          @Typed(type = "int[][]", more = [long, java.util.List, "java.lang.String[]", tags.TypedSteps])
                          Scenario: Given
                            Given the tagged step runs
                        """);

        assertThat(runPassing(harness)).containsExactly(
                "typed:java.lang.String:",
                "typed:int[][]:long java.util.List java.lang.String[] tags.TypedSteps");
    }

    @Test
    void buildsNestedAnnotationsFromObjects() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("tags.Owner", """
                        package tags;

                        import java.lang.annotation.*;

                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {
                            String name();
                            int level() default 1;
                        }
                        """);
        harness = policyTag(harness, "Team", """
                        Owner lead() default @Owner(name = "nobody");
                        Owner[] members() default {};
                        """, """
                        StringBuilder members = new StringBuilder();
                        for (Owner member : tag.members()) {
                            members.append(member.name()).append('/').append(member.level()).append(' ');
                        }
                        IndexerCalls.add("team:" + tag.lead().name() + "/" + tag.lead().level() + ":"
                                + members.toString().strip() + ":" + tag.lead().annotationType().getSimpleName());
                        """)
                .feature("tags/team.feature", """
                        # extended: true
                        Feature: Team
                          @Team
                          Scenario: Default
                            Given the tagged step runs

                          @Team(lead = { name = Ana, level = 3 }, members = [{ name = Bo }, { name = "Cy D", level = 2 }])
                          Scenario: Given
                            Given the tagged step runs
                        """);

        assertThat(runPassing(harness)).containsExactly(
                "team:nobody/1::Owner",
                "team:Ana/3:Bo/1 Cy D/2:Owner");
    }

    @Test
    void keepsTheAnnotationContractForEveryAttributeKind() {
        IndexerTestHarness harness = policyTag("Mixed", """
                        long big() default 1L;
                        float part() default 0.25f;
                        double whole() default 1.0;
                        String name() default "x";
                        int[] counts() default {1};
                        """, """
                        Mixed same = tag;
                        IndexerCalls.add("mixed:" + tag.annotationType().getSimpleName() + ":" + tag.equals(same)
                                + ":" + (tag.hashCode() == same.hashCode()) + ":" + tag.equals(null)
                                + ":" + tag.equals("Mixed") + ":" + RECEIVED.add(tag));
                        if (RECEIVED.size() == 3) {
                            Mixed[] seen = RECEIVED.toArray(new Mixed[0]);
                            IndexerCalls.add("equal-defaults:" + seen[0].equals(seen[1]) + ":"
                                    + (seen[0].hashCode() == seen[1].hashCode()));
                            IndexerCalls.add("different:" + seen[0].equals(seen[2]));
                        }
                        """)
                .feature("tags/mixed.feature", """
                        # extended: true
                        Feature: Mixed
                          @Mixed
                          Scenario: Defaults
                            Given the tagged step runs

                          @Mixed(big = 1, part = 0.25, whole = 1.0, name = x, counts = [1])
                          Scenario: Same values written out
                            Given the tagged step runs

                          @Mixed(whole = 1.5)
                          Scenario: Another value
                            Given the tagged step runs
                        """);

        assertThat(runPassing(harness)).containsExactly(
                "mixed:Mixed:true:true:false:false:true",
                "mixed:Mixed:true:true:false:false:true",
                "mixed:Mixed:true:true:false:false:true",
                "equal-defaults:true:true",
                "different:false");
    }

    private IndexerTestHarness policyTag(String name, String attributes, String body) {
        return policyTag(new IndexerTestHarness(dir), name, attributes, body);
    }

    /**
     * A {@code @Meta} tag {@code name} with {@code attributes}, whose policy runs {@code body} with the tag as
     * {@code tag}, and a glue class with the step {@code the tagged step runs}; scenarios run one after another.
     */
    private static IndexerTestHarness policyTag(IndexerTestHarness harness, String name, String attributes,
                                                String body) {
        return harness
                .source("tags." + name, """
                        package tags;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.platform.api.PolicyBy;
                        import java.lang.annotation.*;

                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.TYPE)
                        @Meta("%1$s")
                        @PolicyBy(%1$sPolicy.class)
                        public @interface %1$s {
                        %2$s
                        }
                        """.formatted(name, attributes.indent(4).stripTrailing()))
                .source("tags." + name + "Policy", """
                        package tags;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.Execution;
                        import io.github.pickleflow.platform.api.Middleware;

                        public class %1$sPolicy implements Middleware {
                            static final java.util.List<%1$s> RECEIVED = new java.util.ArrayList<>();
                            private final %1$s tag;

                            public %1$sPolicy(%1$s tag) {
                                this.tag = tag;
                            }

                            @Override
                            public void execute(Execution execution) throws Throwable {
                        %2$s
                                execution.proceed();
                            }
                        }
                        """.formatted(name, body.indent(8).stripTrailing()))
                .source("tags.TypedSteps", """
                        package tags;

                        import io.github.pickleflow.glue.annotation.api.*;

                        public class TypedSteps {
                            @Given("the tagged step runs")
                            public void run() {}
                        }
                        """);
    }

    private static List<String> runPassing(IndexerTestHarness harness) {
        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).as("errors").isEmpty();
        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        return IndexerCalls.take();
    }
}
