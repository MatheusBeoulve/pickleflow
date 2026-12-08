package io.pickleflow.processor;

import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowProcessorTest {

    private static final String CART_STEPS = """
            package shop;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.processor.Calls;
            import java.math.BigDecimal;

            public class CartSteps {
                private int items;

                @Given("a cart with {int} items")
                void cart(int count) {
                    items = count;
                    Calls.add("cart " + count);
                }

                @When("the shopper adds {string} at {bigdecimal}")
                void add(String name, BigDecimal price) {
                    items++;
                    Calls.add("add " + name + " " + price);
                }

                @Then("the cart has {long} items")
                void total(long expected) {
                    Calls.add("total " + items);
                    if (items != expected) {
                        throw new AssertionError("expected " + expected + " items, not " + items);
                    }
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
    void aFeatureRunsTheStepsItsTextMatchesWithTheirArgumentsConverted() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/shop/cart.feature", """
                        Feature: Cart
                          Scenario: Add
                            Given a cart with 2 items
                            When the shopper adds "tea" at 3.50
                            Then the cart has 3 items
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).isEmpty();
        assertThat(compilation.success()).isTrue();
        assertThat(compilation.generated()).containsExactly(compilation.specification(),
                "shop.CartSteps__PickleFlow");
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(Map.of(), events);

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("cart 2", "add tea 3.50", "total 3");
        assertThat(completed(events)).allMatch(completed -> completed.result().status() == Status.PASSED);
    }

    @Test
    void theTreeMirrorsTheFeatureFile() throws Exception {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/shop/cart.feature", """
                        @shop
                        Feature: Cart
                          Background:
                            Given a cart with 1 items

                          Scenario: Add
                            Then the cart has 1 items

                          @refunds
                          Rule: Refunds
                            Scenario Outline: Refund <n>
                              Given a cart with <n> items
                              Examples: Small
                                | n |
                                | 1 |
                                | 2 |
                        """)
                .compile();
        assertThat(compilation.success()).isTrue();

        Container feature = (Container) compilation.plan().children().get(0);
        Container scenario = (Container) feature.children().get(0);
        Container rule = (Container) feature.children().get(1);
        Container outline = (Container) rule.children().get(0);
        Container examples = (Container) outline.children().get(0);
        Container row = (Container) examples.children().get(1);

        assertThat(feature.descriptor()).isEqualTo(new Descriptor("features/shop/cart.feature:2",
                Descriptor.Kind.FEATURE, "Cart", "feature", URI.create("classpath:features/shop/cart.feature"),
                feature.descriptor().location(), feature.descriptor().tags()));
        assertThat(feature.descriptor().tags()).extracting(tag -> tag.name()).containsExactly("@shop");
        assertThat(feature.onChildFailure()).isEqualTo(OnChildFailure.CONTINUE);
        assertThat(scenario.onChildFailure()).isEqualTo(OnChildFailure.STOP);
        assertThat(scenario.descriptor().scope()).isEqualTo("scenario");
        assertThat(scenario.children()).extracting(node -> node.descriptor().name())
                .as("the background's steps first").containsExactly("Given a cart with 1 items",
                        "Then the cart has 1 items");
        assertThat(scenario.children()).extracting(node -> node.descriptor().id())
                .containsExactly("features/shop/cart.feature:4@6", "features/shop/cart.feature:7@6");
        assertThat(rule.descriptor().kind()).isEqualTo(Descriptor.Kind.RULE);
        assertThat(rule.descriptor().scope()).isEqualTo("rule");
        assertThat(outline.descriptor().kind()).isEqualTo(Descriptor.Kind.OUTLINE);
        assertThat(outline.descriptor().scope()).isNull();
        assertThat(examples.descriptor().kind()).isEqualTo(Descriptor.Kind.EXAMPLES);
        assertThat(examples.descriptor().name()).isEqualTo("Small");
        assertThat(row.descriptor().kind()).isEqualTo(Descriptor.Kind.SCENARIO);
        assertThat(row.descriptor().name()).isEqualTo("Refund 2");
        assertThat(row.descriptor().id()).isEqualTo("features/shop/cart.feature:16");
        assertThat(row.descriptor().tags()).extracting(tag -> tag.name()).containsExactly("@shop", "@refunds");
        assertThat(row.children()).extracting(node -> node.descriptor().name())
                .containsExactly("Given a cart with 1 items", "Given a cart with 2 items");
        assertThat(row.children()).allMatch(Leaf.class::isInstance);
        assertThat(Files.readString(compilation.classes().resolve(
                "META-INF/services/io.pickleflow.platform.api.ExecutableSpecification")))
                .isEqualTo(compilation.specification() + "\n");
    }

    @Test
    void eachScenarioHasItsOwnGlueObject() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Background:
                            Given a cart with 1 items

                          Scenario: One more
                            When the shopper adds "tea" at 1
                            Then the cart has 2 items

                          Scenario: Untouched
                            Then the cart has 1 items
                        """)
                .compile();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("cart 1", "add tea 1", "total 2", "cart 1", "total 1");
    }

    @Test
    void anOutlineRunsEachRowWithItsValues() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Scenario Outline: <start> plus one
                            Given a cart with <start> items
                            When the shopper adds "tea" at 2
                            Then the cart has <end> items

                            Examples:
                              | start | end |
                              | 0     | 1   |
                              | 5     | 6   |
                        """)
                .compile();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("cart 0", "add tea 2", "total 1", "cart 5", "add tea 2",
                "total 6");
    }

    @Test
    void tablesDocStringsAndCapturedValuesAreResolvedAtRunTime() {
        Compilation compilation = new Compilation(directory)
                .source("shop.OrderSteps", """
                        package shop;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.gherkin.model.DocString;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class OrderSteps {
                            @Given("the shop on {word}")
                            void shop(String environment) {
                                Calls.add("shop " + environment);
                            }

                            @When("the shopper orders:")
                            void order(DataTable table) {
                                Calls.add("order " + table.rows());
                            }

                            @Then("the receipt reads:")
                            void receipt(DocString receipt) {
                                Calls.add("receipt " + receipt.contentType() + " " + receipt.content());
                            }
                        }
                        """)
                .feature("features/order.feature", """
                        Feature: Orders
                          Scenario: Order
                            Given the shop on ${env}
                            When the shopper orders:
                              | sku    | where  |
                              | SKU-1  | ${env} |
                            Then the receipt reads:
                              \"\"\"json
                              {"env": "${env}"}
                              \"\"\"
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of("env", "staging"), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("shop staging", "order [[sku, where], [SKU-1, staging]]",
                "receipt json {\"env\": \"staging\"}");
    }

    @Test
    void stepsContinueTheirKeywordAndComposedAnnotationsBind() {
        Compilation compilation = new Compilation(directory)
                .source("lights.Arrange", """
                        package lights;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.gherkin.model.step.StepType;
                        import io.pickleflow.glue.annotation.api.Step;
                        import java.lang.annotation.*;

                        @Step(kind = StepType.Kind.GIVEN)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface Arrange {
                            @AliasFor(annotation = Step.class)
                            String value();
                        }
                        """)
                .source("lights.LightSteps", """
                        package lights;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class LightSteps {
                            @Arrange("the light is on")
                            void switchOn() {
                                Calls.add("given on");
                            }

                            @Then("the light is on")
                            static void checkOn() {
                                Calls.add("then on");
                            }

                            @When("the switch flips")
                            void flip() {
                                Calls.add("flip");
                            }
                        }
                        """)
                .feature("features/lights.feature", """
                        Feature: Lights
                          Scenario: Flip
                            Given the light is on
                            When the switch flips
                            Then the light is on
                            And the light is on
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("given on", "flip", "then on", "then on");
    }

    @Test
    void aStepNoDefinitionMatchesWarnsAndRunsPending() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Scenario: Unknown
                            Given a cart with 1 items
                            When the shopper pays
                            Then the cart has 1 items
                        """)
                .compile();

        assertThat(compilation.success()).isTrue();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/cart.feature:4:", "the shopper pays", "STEP_UNIMPLEMENTED");
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(Map.of(), events);
        assertThat(result.status()).as("the run is pending, as its pending scenario is").isEqualTo(Status.PENDING);
        assertThat(Calls.take()).containsExactly("cart 1");
        assertThat(statusOf(events, "Unknown")).isEqualTo(Status.PENDING);
    }

    @Test
    void aStepMatchingOnlyADefinitionForAnotherKeywordWarnsAndRunsWithIt() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Scenario: Reused
                            Given a cart with 1 items
                            Then a cart with 2 items
                            And the cart has 2 items
                        """)
                .compile();

        assertThat(compilation.success()).isTrue();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/cart.feature:4:", "STEP_KEYWORD_MISMATCH",
                        "is for Given steps, but is used as a Then step");
        Result result = compilation.run(Map.of(), new ArrayList<>());
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("cart 1", "cart 2", "total 2");
    }

    @Test
    void anAmbiguousStepFailsTheCompilation() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .source("shop.OtherSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class OtherSteps {
                            @Given("a cart with {int} items")
                            void cart(int count) {
                            }
                        }
                        """)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Scenario: Twice
                            Given a cart with 1 items
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/cart.feature:3:", "STEP_AMBIGUOUS");
        assertThat(compilation.generated()).as("the glue's bridges, but no specification")
                .containsExactly("shop.CartSteps__PickleFlow", "shop.OtherSteps__PickleFlow");
    }

    @Test
    void aFeatureWithASyntaxErrorFailsTheCompilation() {
        Compilation compilation = new Compilation(directory)
                .feature("features/broken.feature", """
                        Feature: Broken
                          Scenario: Table
                            Given a table
                              | a |
                              | b | c |
                        """)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).anySatisfy(message ->
                assertThat(message).contains("features/broken.feature:5:", "ROW_WIDTH"));
        assertThat(compilation.generated()).isEmpty();
    }

    @Test
    void stepDefinitionsThatCannotBeCalledAreErrorsOnTheirMethods() {
        Compilation compilation = new Compilation(directory)
                .source("shop.BadSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import java.util.List;

                        class BadSteps {
                            @Given("a hidden step")
                            private void hidden() {
                            }

                            @Given("{int} things")
                            void things(List<String> things) {
                            }

                            @Given("two {int} values")
                            void values(int one, int two) {
                            }

                            @Given("")
                            void empty() {
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).containsExactly(
                "PickleFlow: a step method cannot be private",
                "PickleFlow: parameter 'things' is java.util.List<java.lang.String>, which {int} cannot become "
                        + "without a @DefaultConverter",
                "PickleFlow: its last parameter, of type int, is no capture of \"two {int} values\"; as a table or "
                        + "DocString it needs a @DataTableType, a @DocStringType or a @DefaultConverter, unless it is "
                        + "a DataTable or a DocString",
                "PickleFlow: a step definition needs a pattern");
    }

    @Test
    void theOptionNamesDirectoriesAndTheirFilesNameTheSpecifications() throws Exception {
        Path flows = directory.resolve("specs");
        Files.createDirectories(flows.resolve("my-flows"));
        Files.writeString(flows.resolve("my-flows/check-out.feature"), """
                Feature: Check out
                  Scenario: Pay
                    Given a cart with 1 items
                """);
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/ignored.feature", "Feature: Not read\n")
                .option("-Apickleflow.features=" + flows.toUri())
                .compile();

        assertThat(compilation.success()).isTrue();
        assertThat(compilation.generated()).containsExactly(compilation.specification(),
                "shop.CartSteps__PickleFlow");
        Container feature = (Container) compilation.plan().children().get(0);
        assertThat(feature.descriptor().id()).isEqualTo("my-flows/check-out.feature:1");
        assertThat(feature.descriptor().uri()).isEqualTo(flows.resolve("my-flows/check-out.feature").toUri());
    }

    @Test
    void aClasspathLocationReadsBelowTheClassOutput() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/a/cart.feature", "Feature: A\n  Scenario: S\n    Given a cart with 1 items\n")
                .feature("other/b.feature", "Feature: B\n")
                .option("-Apickleflow.features=classpath:features")
                .compile();

        assertThat(compilation.success()).isTrue();
        assertThat(compilation.generated()).containsExactly(compilation.specification(),
                "shop.CartSteps__PickleFlow");
        assertThat(compilation.plan().children()).extracting(node -> node.descriptor().id())
                .as("only the location's features").containsExactly("features/a/cart.feature:1");
    }

    @Test
    void aMissingLocationIsAnError() {
        Compilation compilation = new Compilation(directory)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .option("-Apickleflow.features=" + directory.resolve("nowhere").toUri())
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("no directory", "nowhere", "pickleflow.features");
    }

    @Test
    void aStaticStepRegistersNoGlue() {
        Compilation compilation = new Compilation(directory)
                .source("tools.Clock", """
                        package tools;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        final class Clock {
                            private Clock() {
                            }

                            @Given("the time is {int}:{int}")
                            static void time(int hours, int minutes) {
                                Calls.add(hours + "h" + minutes);
                            }
                        }
                        """)
                .feature("features/clock.feature", "Feature: Clock\n  Scenario: Noon\n    Given the time is 12:30\n")
                .compile();

        assertThat(compilation.launcher(Map.of(), new ArrayList<>()).glue()).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("12h30");
    }

    private static List<Completed> completed(List<Event> events) {
        return events.stream().filter(Completed.class::isInstance).map(Completed.class::cast).toList();
    }

    private static Status statusOf(List<Event> events, String name) {
        return completed(events).stream()
                .filter(completed -> completed.node().descriptor().name().equals(name))
                .map(completed -> completed.result().status())
                .findFirst()
                .orElseThrow();
    }

    @Test
    void typeAnnotationsOnGlueParametersLeaveTheirTypes() {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", """
                        package shop;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.processor.Calls;
                        import org.jspecify.annotations.Nullable;

                        class Steps {
                            @Given("{word} buys {int} items")
                            void buy(@Nullable String who, @Nullable Integer count, @Nullable DataTable items) {
                                Calls.add(who + " " + (count + 1) + " " + items.rows().size());
                            }

                            @Around(scope = "scenario")
                            void around(@Nullable Execution scenario) throws Throwable {
                                Calls.add("around");
                                scenario.proceed();
                            }
                        }
                        """)
                .feature("features/shop.feature", """
                        Feature: Shop
                          Scenario: Buy
                            Given Ann buys 2 items
                              | apple |
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("around", "Ann 3 1");
    }

    @Test
    void glueAnotherProcessorGeneratesInALaterRoundIsReportedUnbound() {
        Compilation compilation = new Compilation(directory)
                .processor(new GeneratingProcessor("shop.GeneratedSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        public class GeneratedSteps {
                            @Given("a generated step")
                            void step() {
                            }
                        }
                        """))
                .source("shop.Steps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class Steps {
                            @Given("a written step")
                            void step() {
                            }
                        }
                        """)
                .feature("features/shop.feature", """
                        Feature: Shop
                          Scenario: Both
                            Given a written step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .isEqualTo("PickleFlow: shop.GeneratedSteps is glue another annotation processor generated after "
                        + "PickleFlow read the glue, in the first round of annotation processing; its methods bind "
                        + "no step");
    }

    @Test
    void featuresInTheDialectsOfTheClassPathsDialectJarsCompileAndRun() {
        // the test class path holds pickleflow-gherkin-dialect-pt and -es, as a project adding them does
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/pt.feature", """
                        # language: pt
                        Funcionalidade: Carrinho
                          Cenário: Adicionar item
                            Dado a cart with 2 items
                            Quando the shopper adds "cafe" at 3
                            Então the cart has 3 items
                        """)
                .feature("features/es.feature", """
                        # language: es
                        Característica: Carrito
                          Escenario: Agregar artículo
                            Dado a cart with 1 items
                            Cuando the shopper adds "te" at 2
                            Entonces the cart has 2 items
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("cart 1", "add te 2", "total 2", "cart 2", "add cafe 3", "total 3");
    }

    @Test
    void aLanguageNoDialectJarHoldsIsAnError() {
        Compilation compilation = new Compilation(directory)
                .source("shop.CartSteps", CART_STEPS)
                .feature("features/fr.feature", """
                        # language: fr
                        Fonctionnalité: Panier
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).anySatisfy(message ->
                assertThat(message).contains("features/fr.feature:1:", "UNKNOWN_LANGUAGE"));
    }

    @Test
    void disambiguatesBetweenNoBlockAndAnyBlockArgument() {
        Compilation compilation = new Compilation(directory)
                .source("orders.OrderSteps", """
                        package orders;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class OrderSteps {
                            record Payload(String kind, String value) {}

                            @DataTableType
                            Payload table(DataTable table) {
                                return new Payload("table", table.cell(0, 0));
                            }

                            @DocStringType("json")
                            Payload json(String body) {
                                return new Payload("json", body);
                            }

                            @Given("send payload")
                            void empty() {
                                Calls.add("none");
                            }

                            @Given("send payload")
                            void withPayload(Payload payload) {
                                Calls.add(payload.kind() + ":" + payload.value());
                            }
                        }
                        """)
                .feature("features/orders.feature", """
                        Feature: Orders
                          Scenario: Payloads
                            Given send payload
                            Given send payload
                              | row |
                            Given send payload
                              \"\"\"json
                              ok
                              \"\"\"
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("none", "table:row", "json:ok");
    }

    @Test
    void packageAndAttributeMetaTagsAndComposedWhereAndDiamondStepAndLaterMetaWorkAsDesigned() {
        Compilation compilation = new Compilation(directory)
                .processor(new GeneratingProcessor("tags.LaterTag", """
                        package tags;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import java.lang.annotation.*;

                        @Meta
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface LaterTag {}
                        """))
                .source("tags.Env", """
                        package tags;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import java.lang.annotation.*;

                        @Meta
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Env {
                            String value();
                        }
                        """)
                .source("prod.package-info", """
                        @tags.Env("prod")
                        package prod;
                        """)
                .source("dev.package-info", """
                        @tags.Env("dev")
                        package dev;
                        """)
                .source("shop.BaseStep", """
                        package shop;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.gherkin.model.step.StepType;
                        import io.pickleflow.glue.annotation.api.Step;
                        import java.lang.annotation.*;

                        @Step(value = "base", kind = StepType.Kind.GIVEN)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface BaseStep {
                            @AliasFor(annotation = Step.class, attribute = "value")
                            String value() default "base";
                        }
                        """)
                .source("shop.MidStep", """
                        package shop;

                        import java.lang.annotation.*;

                        @BaseStep("mid")
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface MidStep {}
                        """)
                .source("shop.TwoHopStep", """
                        package shop;

                        import java.lang.annotation.*;

                        @MidStep
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface TwoHopStep {}
                        """)
                .source("shop.DiamondCarrier", """
                        package shop;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.glue.annotation.api.Step;
                        import java.lang.annotation.*;

                        @MidStep
                        @BaseStep("diamond-wins")
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface DiamondCarrier {
                            @AliasFor(annotation = Step.class, attribute = "value")
                            String value() default "diamond-wins";
                        }
                        """)
                .source("shop.OuterStep", """
                        package shop;

                        import io.pickleflow.annotation.api.AliasFor;
                        import io.pickleflow.glue.annotation.api.Step;
                        import java.lang.annotation.*;

                        @TwoHopStep
                        @DiamondCarrier("diamond-wins")
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface OuterStep {
                            @AliasFor(annotation = Step.class, attribute = "value")
                            String value() default "diamond-wins";
                        }
                        """)
                .source("prod.ProdSteps", """
                        package prod;

                        import io.pickleflow.processor.Calls;

                        class ProdSteps {
                            @shop.OuterStep("pkg step")
                            void matched() {
                                Calls.add("prod-pkg");
                            }
                        }
                        """)
                .source("dev.DevSteps", """
                        package dev;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class DevSteps {
                            @Given("pkg step")
                            void matched() {
                                Calls.add("dev-pkg");
                            }
                        }
                        """)
                .source("shop.EnvSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;
                        import tags.Env;

                        class EnvSteps {
                            @Env("dev")
                            @Given("env step")
                            void dev() {
                                Calls.add("dev");
                            }

                            @Env("prod")
                            @Given("env step")
                            void prod() {
                                Calls.add("prod");
                            }
                        }
                        """)
                .feature("features/meta.feature", """
                        # extended: true
                        Feature: Meta
                          @Env("prod")
                          Scenario: Prod
                            Given pkg step
                            Given env step

                          @Env("dev")
                          Scenario: Dev
                            Given pkg step
                            Given env step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("tags.LaterTag", "@Meta tag");
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("prod-pkg", "prod", "dev-pkg", "dev");

        Compilation invalidHooks = new Compilation(directory.resolve("invalid"))
                .source("hooks.SmokeWhere", """
                        package hooks;

                        import io.pickleflow.glue.annotation.api.Where;
                        import java.lang.annotation.*;

                        @Where("@smoke")
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface SmokeWhere {}
                        """)
                .source("hooks.BadHooks", """
                        package hooks;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Event;
                        import io.pickleflow.platform.api.Execution;

                        class BadHooks {
                            @SmokeWhere
                            @Observer
                            void obs(Event event) { }

                            @SmokeWhere
                            @Around(scope = "run")
                            void run(Execution exec) { }
                        }
                        """)
                .compile();

        assertThat(invalidHooks.success()).isFalse();
        assertThat(invalidHooks.messages(Diagnostic.Kind.ERROR)).containsExactly(
                "PickleFlow: a run around wraps the whole run: @Where does not apply to it",
                "PickleFlow: an observer sees the whole run: @Where does not apply to it");
    }

}
