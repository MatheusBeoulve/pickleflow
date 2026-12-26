package io.github.pickleflow.indexer;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class PickleFlowIndexerTest {

    @TempDir
    Path dir;

    @AfterEach
    void clear() {
        IndexerCalls.take();
    }

    @Test
    void runsStepsWithBuiltInScalarAndBigNumberConversions() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("shop.CartSteps", """
                        package shop;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;
                        import java.math.BigDecimal;
                        import java.math.BigInteger;

                        class CartSteps {
                            private int items;

                            @Given("a cart with {int} items and {long} points")
                            void cart(int count, Long points) {
                                items = count;
                                IndexerCalls.add("cart:" + count + ":" + points);
                            }

                            @When("the shopper adds {string} at {bigdecimal} and tax {double} qty {biginteger}")
                            void add(String name, BigDecimal price, double tax, BigInteger qty) {
                                items += qty.intValue();
                                IndexerCalls.add("add:" + name + ":" + price + ":" + tax + ":" + qty);
                            }

                            @Then("the cart has {int} items")
                            static void total(int expected) {
                                IndexerCalls.add("total:" + expected);
                            }
                        }
                        """)
                .feature("features/shop/cart.feature", """
                        Feature: Cart
                          Scenario: Add items
                            Given a cart with 2 items and 500 points
                            When the shopper adds "tea" at 3.50 and tax 0.15 qty 3
                            Then the cart has 5 items
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(indexed.warnings()).isEmpty();
        assertThat(indexed.success()).isTrue();
        assertThat(Files.isRegularFile(harness.outputDir().resolve(PickleFlowIndexer.JANDEX_INDEX))).isTrue();
        assertThat(Files.isRegularFile(harness.outputDir().resolve(PickleFlowIndexer.VOCABULARY))).isTrue();
        assertThat(Files.isRegularFile(harness.outputDir().resolve(PickleFlowIndexer.BINDINGS))).isTrue();
        assertThat(Files.isRegularFile(harness.outputDir().resolve(PickleFlowIndexer.DIAGNOSTICS))).isTrue();

        List<Event> events = new ArrayList<>();
        Result run = harness.run(events);
        assertThat(run.status()).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly(
                "cart:2:500",
                "add:tea:3.50:0.15:3",
                "total:5");
    }

    @Test
    void theVocabularyLimitsPackageGlueToItsPackagesFeatures() {
        IndexerTestHarness harness = new IndexerTestHarness(dir);
        for (String pkg : List.of("shop", "bank")) {
            String type = pkg.equals("shop") ? "Cents" : "Money";
            harness.source(pkg + ".package-info", """
                            @Glue(visibility = Glue.Visibility.PACKAGE)
                            package %s;

                            import io.github.pickleflow.glue.annotation.api.Glue;
                            """.formatted(pkg))
                    .source(pkg + ".PaySteps", """
                            package %1$s;

                            import io.github.pickleflow.glue.annotation.api.*;

                            public class PaySteps {
                                public record %2$s(long value) {}

                                @ParameterType(value = "{amount}", regexps = "[0-9]+")
                                public %2$s amount(String raw) {
                                    return new %2$s(Long.parseLong(raw));
                                }

                                @When("%1$s pays {amount}")
                                public void pay(%2$s amount) {}
                            }
                            """.formatted(pkg, type))
                    .feature(pkg + "/pay.feature", """
                            Feature: Pay
                              Scenario: Pay
                                When %s pays 12
                            """.formatted(pkg));
        }
        harness.source("common.CommonSteps", """
                package common;

                import io.github.pickleflow.glue.annotation.api.*;

                public class CommonSteps {
                    @Given("anything")
                    public void anything() {}
                }
                """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();

        Vocabularies.Reading reading = Vocabularies.read(JsonMapper.builder().build().readValue(
                harness.outputDir().resolve(PickleFlowIndexer.VOCABULARY).toFile(), Map.class));
        assertThat(reading.problems()).isEmpty();
        GherkinVocabulary vocabulary = reading.vocabulary();
        assertThat(vocabulary.stepTypes()).extracting(StepType::id, StepType::featureDirectories).containsOnly(
                tuple("shop.PaySteps#pay", List.of("shop")),
                tuple("bank.PaySteps#pay", List.of("bank")),
                tuple("common.CommonSteps#anything", List.of()));
        assertThat(vocabulary.parameterTypes()).filteredOn(type -> type.placeholder().equals("{amount}"))
                .extracting(ParameterTypeSchema::type, ParameterTypeSchema::featureDirectories).containsOnly(
                        tuple("Cents", List.of("shop")), tuple("Money", List.of("bank")));

        // the module's features are where its glue applies, named from where the vocabulary is
        Path written = harness.outputDir().resolve(PickleFlowIndexer.VOCABULARY);
        assertThat(Objects.requireNonNull(vocabulary.origin()).featureRoots()).singleElement()
                .satisfies(root -> assertThat(Path.of(written.toUri().resolve(root)))
                        .isEqualTo(dir.resolve("features").toAbsolutePath().normalize()));

        GherkinVocabulary bank = vocabulary.forFeature("src/test/resources/bank");
        assertThat(bank.stepTypes()).extracting(StepType::id)
                .containsOnly("bank.PaySteps#pay", "common.CommonSteps#anything");
        assertThat(bank.parameterType("{amount}")).get().extracting(ParameterTypeSchema::type).isEqualTo("Money");
    }

    @Test
    void supportsParameterDataTableDocStringDefaultAndTransposeConverters() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("conv.ConvSteps", """
                        package conv;

                        import io.github.pickleflow.gherkin.model.DataTable;
                        import io.github.pickleflow.gherkin.model.DocString;
                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;
                        import java.lang.reflect.Type;
                        import java.util.List;
                        import java.util.Map;

                        public class ConvSteps {
                            public record Sku(String code) {}
                            public record Payload(String body) {}
                            public record Order(List<Map<String, String>> rows) {}

                            @ParameterType(value = "{sku}", regexps = "SKU-([A-Z0-9]+)", valueGroup = 1)
                            public Sku sku(String code) {
                                return new Sku(code);
                            }

                            @DataTableType
                            public Order order(DataTable table) {
                                return new Order(table.asMaps());
                            }

                            @DocStringType({"json", "text/json"})
                            public Payload payload(String body) {
                                return new Payload(body.strip());
                            }

                            @DefaultConverter
                            public Object fallback(Object value, Type target) {
                                return "DEF:" + value + ":" + target.getTypeName();
                            }

                            @Given("product {sku} has {word}")
                            public void product(Sku sku, String label) {
                                IndexerCalls.add("sku:" + sku.code() + ":" + label);
                            }

                            @When("order is placed:")
                            public void place(@Transpose Order order) {
                                IndexerCalls.add("order:" + order.rows().size() + ":" + order.rows().get(0).get("sku"));
                            }

                            @When("payload arrives:")
                            public void arrive(Payload payload) {
                                IndexerCalls.add("doc:" + payload.body());
                            }

                            @Then("fallback receives {sku}")
                            public void checkFallback(String value) {
                                IndexerCalls.add("raw:" + value);
                            }
                        }
                        """)
                .feature("conv/all.feature", """
                        Feature: Converters
                          Scenario: All kinds
                            Given product SKU-ABC123 has mug
                            When order is placed:
                              | sku  | A1 |
                              | name | Cup |
                            And payload arrives:
                              \"\"\"json
                              {"ok":true}
                              \"\"\"
                            Then fallback receives SKU-Z9
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(indexed.success()).isTrue();

        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly(
                "sku:ABC123:mug",
                "order:1:A1",
                "doc:{\"ok\":true}",
                "raw:Z9");
    }

    @Test
    void supportsComposedStepAnnotationsAroundsObserversAndWhereFilters() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("hooks.DomainStep", """
                        package hooks;

                        import io.github.pickleflow.annotation.api.AliasFor;
                        import io.github.pickleflow.gherkin.model.step.StepType;
                        import io.github.pickleflow.glue.annotation.api.Step;
                        import java.lang.annotation.*;

                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        @Step(kind = StepType.Kind.GIVEN)
                        public @interface DomainStep {
                            @AliasFor(annotation = Step.class)
                            String value();
                        }
                        """)
                .source("hooks.HookSteps", """
                        package hooks;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.Completed;
                        import io.github.pickleflow.platform.api.Execution;

                        public class HookSteps {
                            @Around(scope = "run", order = 1)
                            public static void aroundRun(Execution execution) throws Throwable {
                                IndexerCalls.add("run:before");
                                execution.proceed();
                                IndexerCalls.add("run:after");
                            }

                            @Around(scope = "scenario", order = 1)
                            @Where("@special")
                            public void aroundScenario(Execution execution) throws Throwable {
                                IndexerCalls.add("scenario:before");
                                execution.proceed();
                                IndexerCalls.add("scenario:after");
                            }

                            @Observer(order = 1)
                            public void observe(Completed completed) {
                                if (completed.node().descriptor().kind().name().equals("SCENARIO")) {
                                    IndexerCalls.add("observed:" + completed.result().status());
                                }
                            }

                            @DomainStep("the system is ready")
                            public void ready() {
                                IndexerCalls.add("step:ready");
                            }
                        }
                        """)
                .feature("hooks/hooks.feature", """
                        Feature: Hooks
                          @special
                          Scenario: Special
                            Given the system is ready
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(indexed.success()).isTrue();

        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly(
                "run:before",
                "scenario:before",
                "step:ready",
                "scenario:after",
                "observed:PASSED",
                "run:after");
    }

    @Test
    void supportsMetaTagsWithPoliciesConfigurersResourcesAndPools() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("tags.Retry", """
                        package tags;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.platform.api.*;
                        import java.lang.annotation.*;

                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.TYPE)
                        @Meta("Retry")
                        @PolicyBy(RetryPolicy.class)
                        @ConfiguredBy(RetryConfigurer.class)
                        @Group(value = "db", strategy = Group.Strategy.POOL, concurrency = 2)
                        @SharedResource(value = "ledger", access = io.github.pickleflow.platform.api.Lock.Access.READ)
                        public @interface Retry {
                            int times() default 1;
                            Mode mode() default Mode.FAST;
                            enum Mode { FAST, SAFE }
                        }
                        """)
                .source("tags.RetryPolicy", """
                        package tags;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.Execution;
                        import io.github.pickleflow.platform.api.Middleware;

                        public class RetryPolicy implements Middleware {
                            private final Retry retry;
                            public RetryPolicy(Retry retry) { this.retry = retry; }

                            @Override
                            public void execute(Execution execution) throws Throwable {
                                IndexerCalls.add("policy:" + retry.times() + ":" + retry.mode());
                                execution.proceed();
                            }
                        }
                        """)
                .source("tags.RetryConfigurer", """
                        package tags;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.ConfigurationScope;
                        import io.github.pickleflow.platform.api.Configurer;

                        public class RetryConfigurer implements Configurer {
                            private final Retry retry;
                            public RetryConfigurer(Retry retry) { this.retry = retry; }

                            @Override
                            public void configure(ConfigurationScope scope) {
                                IndexerCalls.add("cfg:" + retry.times());
                            }
                        }
                        """)
                .source("tags.TagSteps", """
                        package tags;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        public class TagSteps {
                            @Given("tagged step runs")
                            public void run() {
                                IndexerCalls.add("step:run");
                            }
                        }
                        """)
                .feature("tags/tags.feature", """
                        # extended: true
                        Feature: Tags
                          @Retry(times = 3, mode = SAFE)
                          Scenario: Retried
                            Given tagged step runs
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(indexed.success()).isTrue();

        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly("policy:3:SAFE", "cfg:3", "step:run");
    }

    @Test
    void aClassCarryingAComposedConfiguredByMakesItsConfigurerAndANarrowedContextWins() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("contexts.ShopContext", """
                        package contexts;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.ConfigurationScope;
                        import io.github.pickleflow.platform.api.ContextConfigurer;

                        public final class ShopContext implements ContextConfigurer {
                            private final Class<?> described;
                            public ShopContext(Class<?> described) { this.described = described; }

                            @Override
                            public void configure(ConfigurationScope scope) {
                                IndexerCalls.add("context:" + described.getSimpleName());
                            }
                        }
                        """)
                .source("contexts.ShopScenarios", """
                        package contexts;

                        import io.github.pickleflow.platform.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @ConfiguredBy(ShopContext.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.TYPE)
                        public @interface ShopScenarios {}
                        """)
                .source("contexts.ShopApp", """
                        package contexts;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        @ShopScenarios
                        public class ShopApp {
                            @Given("anything")
                            public void anything() {
                                IndexerCalls.add("step:anything");
                            }
                        }
                        """)
                .source("contexts.OrderSteps", """
                        package contexts;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        @ShopScenarios
                        @Where("@orders")
                        public class OrderSteps {
                            @Given("an order")
                            public void order() {
                                IndexerCalls.add("step:order");
                            }
                        }
                        """)
                .feature("contexts/contexts.feature", """
                        Feature: Contexts
                          @orders
                          Scenario: An order
                            Given an order

                          Scenario: Anything else
                            Given anything
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(indexed.success()).isTrue();

        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly(
                "context:OrderSteps", "step:order", "context:ShopApp", "step:anything");
    }

    @Test
    void appliesCharByteAndShortMetaTagDefaults() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("tags.Sized", """
                        package tags;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.platform.api.*;
                        import java.lang.annotation.*;

                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.TYPE)
                        @Meta("Sized")
                        @PolicyBy(SizedPolicy.class)
                        public @interface Sized {
                            char grade() default 'A';
                            byte level() default 1;
                            short weight() default 300;
                            char[] marks() default {'x', 'y'};
                        }
                        """)
                .source("tags.SizedPolicy", """
                        package tags;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.Execution;
                        import io.github.pickleflow.platform.api.Middleware;

                        public class SizedPolicy implements Middleware {
                            private final Sized sized;
                            public SizedPolicy(Sized sized) { this.sized = sized; }

                            @Override
                            public void execute(Execution execution) throws Throwable {
                                IndexerCalls.add("sized:" + sized.grade() + ":" + sized.level() + ":"
                                        + sized.weight() + ":" + new String(sized.marks()));
                                execution.proceed();
                            }
                        }
                        """)
                .source("tags.SizedSteps", """
                        package tags;

                        import io.github.pickleflow.glue.annotation.api.*;

                        public class SizedSteps {
                            @Given("sized step runs")
                            public void run() {}
                        }
                        """)
                .feature("tags/sized.feature", """
                        # extended: true
                        Feature: Sized
                          @Sized
                          Scenario: Defaults
                            Given sized step runs

                          @Sized(grade = "B", level = 5, weight = 7)
                          Scenario: Given
                            Given sized step runs
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();

        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly("sized:A:1:300:xy", "sized:B:5:7:xy");
    }

    @Test
    void enforcesCrossModuleJandexVisibilityRules() {
        Path libDir = dir.resolve("lib");
        Path appDir = dir.resolve("app");

        IndexerTestHarness lib = new IndexerTestHarness(libDir, "lib-project")
                .source("lib.LibSteps", """
                        package lib;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        @Glue(visibility = Glue.Visibility.LIBRARY)
                        public class LibSteps {
                            @Given("library step runs")
                            public void libStep() {
                                IndexerCalls.add("lib:ran");
                            }
                        }
                        """)
                .source("lib.InternalSteps", """
                        package lib;

                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        @Glue(visibility = Glue.Visibility.PROJECT)
                        public class InternalSteps {
                            @Given("project only step")
                            public void internalStep() {
                                IndexerCalls.add("internal:ran");
                            }
                        }
                        """);
        assertThat(lib.build().success()).isTrue();

        IndexerTestHarness app = new IndexerTestHarness(appDir, "app-project")
                .dependsOn(lib)
                .feature("app/cross.feature", """
                        Feature: Cross Module
                          Scenario: Uses library glue only
                            Given library step runs
                            And project only step
                        """);

        PickleFlowIndexer.Result appResult = app.build();
        assertThat(appResult.success()).isTrue();
        assertThat(appResult.warnings()).anyMatch(w -> w.contains("project only step"));

        Result run = app.run(new ArrayList<>());
        assertThat(run.status()).isEqualTo(Status.PENDING);
        assertThat(IndexerCalls.take()).containsExactly("lib:ran");
    }

    @Test
    void supportsLocalizedDialectsAndParallelChunkedSpecifications() {
        StringBuilder stepsCode = new StringBuilder("""
                package bulk;
                import io.github.pickleflow.glue.annotation.api.*;
                import io.github.pickleflow.indexer.IndexerCalls;
                public class BulkSteps {
                """);
        for (int i = 0; i < 150; i++) {
            stepsCode.append("  @Given(\"bulk step ").append(i).append(" with {int}\")\n")
                    .append("  public void s").append(i).append("(int n) { IndexerCalls.add(\"s").append(i)
                    .append(":\" + n); }\n");
        }
        stepsCode.append("}\n");

        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("bulk.BulkSteps", stepsCode.toString())
                .feature("bulk/f1.feature", """
                        # language: pt
                        Funcionalidade: Compra
                          Cenário: Passos
                            Dado bulk step 0 with 10
                            E bulk step 149 with 20
                        """)
                .feature("bulk/f2.feature", """
                        # language: es
                        Característica: Pedido
                          Escenario: Pasos
                            Dado bulk step 64 with 30
                            Y bulk step 128 with 40
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(indexed.success()).isTrue();
        assertThat(indexed.stats().steps()).isEqualTo(150);

        Result run = harness.run(new ArrayList<>());
        assertThat(run.status()).as("run=%s", run).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactlyInAnyOrder("s0:10", "s149:20", "s64:30", "s128:40");
    }

    @Test
    void reportsGlueAndFeatureDiagnosticsCleanly() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("bad.BadSteps", """
                        package bad;

                        import io.github.pickleflow.glue.annotation.api.*;

                        public class BadSteps {
                            @Given("private step")
                            private void nope() {}

                            @Given("mismatch {int}")
                            public void wrongCount() {}

                            @Given("bad where")
                            @Where("(((broken")
                            public void badWhere() {}
                        }
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.success()).isFalse();
        assertThat(indexed.errors()).hasSizeGreaterThanOrEqualTo(3);
    }

    @Test
    void supportsAnyBlockDataTableAndDocStringDispatch() {
        IndexerTestHarness harness = new IndexerTestHarness(dir)
                .source("any.AnySteps", """
                        package any;

                        import io.github.pickleflow.gherkin.model.DataTable;
                        import io.github.pickleflow.glue.annotation.api.*;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        public class AnySteps {
                            public record Thing(String text) {}

                            @DataTableType
                            public Thing fromTable(DataTable table) {
                                return new Thing("T:" + table.asLists().get(0).get(0));
                            }

                            @DocStringType("text")
                            public Thing fromDoc(String body) {
                                return new Thing("D:" + body.strip());
                            }

                            @Given("a thing:")
                            public void thing(Thing thing) {
                                IndexerCalls.add(thing.text());
                            }
                        }
                        """)
                .feature("any/any.feature", """
                        Feature: Any Block
                          Scenario: Both
                            Given a thing:
                              | alpha |
                            And a thing:
                              \"\"\"text
                              beta
                              \"\"\"
                        """);

        PickleFlowIndexer.Result indexed = harness.build();
        assertThat(indexed.errors()).isEmpty();
        assertThat(harness.run(new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(IndexerCalls.take()).containsExactly("T:alpha", "D:beta");
    }
}
