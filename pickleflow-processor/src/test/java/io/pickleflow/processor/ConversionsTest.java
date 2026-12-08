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
 * How step arguments are converted: {@code @ParameterType}, {@code @DataTableType}, {@code @DocStringType},
 * {@code @DefaultConverter} and {@code @Transpose}.
 */
class ConversionsTest {

    @TempDir
    Path directory;

    @AfterEach
    void forgetCalls() {
        Calls.take();
    }

    @Test
    void aParameterTypeConvertsItsCapturesAndReplacesABuiltInOne() {
        Compilation compilation = new Compilation(directory)
                .source("shop.Catalog", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class Catalog {
                            record Product(String code) {}

                            @ParameterType(value = "{sku}", regexps = "SKU-(\\\\w+)", valueGroup = 1)
                            Product sku(String code) {
                                return new Product(code);
                            }

                            @ParameterType(value = "{int}", regexps = "\\\\d+")
                            static Integer doubled(String value) {
                                return Integer.parseInt(value) * 2;
                            }
                        }
                        """)
                .source("shop.PriceSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class PriceSteps {
                            @Given("{sku} costs {int}")
                            void price(Catalog.Product product, int cents) {
                                Calls.add(product + " " + cents);
                            }

                            @Given("the code of {sku}")
                            void code(String code) {
                                Calls.add("code " + code);
                            }
                        }
                        """)
                .feature("features/prices.feature", """
                        Feature: Prices
                          Scenario: Price
                            Given SKU-tea costs 21
                            And the code of SKU-mug
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("Product[code=tea] 42", "code mug");
    }

    @Test
    void aValueItsParameterTypeRejectsIsNamedInTheWarningAndThePendingStep() {
        Compilation compilation = new Compilation(directory)
                .source("shop.Catalog", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class Catalog {
                            record Product(String code) {}

                            @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                            Product sku(String code) {
                                return new Product(code);
                            }

                            @Given("I add {sku} to the cart")
                            void add(Product product) {
                            }
                        }
                        """)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Scenario: Add
                            Given I add ab-12 to the cart
                        """)
                .compile();

        assertThat(compilation.success()).isTrue();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/cart.feature:3:", "STEP_ARGUMENT_INVALID",
                        "'ab-12' is not a {sku}: expected text matching [A-Z]{3}-\\d{4}, such as AAA-1111");
        List<Event> events = new ArrayList<>();
        assertThat(compilation.run(Map.of(), events).status()).isEqualTo(Status.PENDING);
        assertThat(events.stream().filter(Completed.class::isInstance).map(Completed.class::cast)
                .map(completed -> completed.result().failure())
                .filter(failure -> failure != null)
                .map(Throwable::getMessage))
                .contains("Step 'I add ab-12 to the cart' matches no step definition, but nearly matches 'I add {sku} to"
                        + " the cart': 'ab-12' is not a {sku}, which matches [A-Z]{3}-\\d{4}");
    }

    @Test
    void aParameterTypesExampleIsWhatAStepIsToldToWriteAndMustMatch() {
        Compilation compilation = new Compilation(directory)
                .source("shop.Catalog", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class Catalog {
                            @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", example = "TEA-0042")
                            String sku(String code) {
                                return code;
                            }

                            @Given("I add {sku} to the cart")
                            void add(String sku) {
                            }
                        }
                        """)
                .feature("features/cart.feature", """
                        Feature: Cart
                          Scenario: Add
                            Given I add tea to the cart
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("'tea' is not a {sku}: expected text matching [A-Z]{3}-\\d{4}, such as TEA-0042");

        Compilation wrong = new Compilation(directory.resolve("wrong"))
                .source("shop.Catalog", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class Catalog {
                            @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", example = "tea")
                            String sku(String code) {
                                return code;
                            }
                        }
                        """)
                .compile();
        assertThat(wrong.success()).isFalse();
        assertThat(wrong.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("the example 'tea' of parameter type {sku} matches none of its regexps");
    }

    @Test
    void aDataTableTypeConvertsTablesTransposedWhenAsked() {
        Compilation compilation = new Compilation(directory)
                .source("crm.Customers", """
                        package crm;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;
                        import java.util.List;

                        class Customers {
                            record Customer(String name, String email) {}

                            @DataTableType
                            List<Customer> customers(DataTable table) {
                                return table.asMaps().stream()
                                        .map(row -> new Customer(row.get("name"), row.get("email")))
                                        .toList();
                            }

                            @DataTableType
                            static Customer customer(DataTable table) {
                                return new Customer(table.cell(1, 0), table.cell(1, 1));
                            }

                            @Given("these customers:")
                            void known(List<Customer> customers) {
                                Calls.add("known " + customers);
                            }

                            @Given("a customer:")
                            void one(@Transpose Customer customer) {
                                Calls.add("one " + customer);
                            }

                            @Given("the raw table:")
                            void raw(@Transpose DataTable table) {
                                Calls.add("raw " + table.rows());
                            }
                        }
                        """)
                .feature("features/customers.feature", """
                        Feature: Customers
                          Scenario: Known
                            Given these customers:
                              | name | email        |
                              | Ana  | ana@shop.dev |
                            And a customer:
                              | name  | Bo          |
                              | email | bo@shop.dev |
                            And the raw table:
                              | a | b |
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("known [Customer[name=Ana, email=ana@shop.dev]]",
                "one Customer[name=Bo, email=bo@shop.dev]", "raw [[a], [b]]");
    }

    @Test
    void aDocStringTypeConvertsTheContentTypesItNames() {
        Compilation compilation = new Compilation(directory)
                .source("orders.Orders", """
                        package orders;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class Orders {
                            record Order(String how, String body) {}

                            @DocStringType({"json", "application/json"})
                            Order json(String body) {
                                return new Order("json", body);
                            }

                            @DocStringType
                            Order plain(String body) {
                                return new Order("plain", body);
                            }

                            @When("the shopper submits:")
                            void submit(Order order) {
                                Calls.add(order.toString());
                            }
                        }
                        """)
                .feature("features/orders.feature", """
                        Feature: Orders
                          Scenario: Submit
                            When the shopper submits:
                              \"\"\"JSON
                              {"sku": 1}
                              \"\"\"
                            And the shopper submits:
                              \"\"\"
                              one tea
                              \"\"\"
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("Order[how=json, body={\"sku\": 1}]", "Order[how=plain, body=one tea]");
    }

    @Test
    void aDocStringNoConverterTakesFailsTheCompilationAtItsStep() {
        Compilation compilation = new Compilation(directory)
                .source("orders.Orders", """
                        package orders;

                        import io.pickleflow.glue.annotation.api.*;

                        class Orders {
                            record Order(String body) {}

                            @DocStringType("json")
                            Order json(String body) {
                                return new Order(body);
                            }

                            @When("the shopper submits:")
                            void submit(Order order) {
                            }
                        }
                        """)
                .feature("features/orders.feature", """
                        Feature: Orders
                          Scenario: Submit
                            When the shopper submits:
                              \"\"\"xml
                              <order/>
                              \"\"\"
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/orders.feature:3", "type 'xml'", "@DocStringType");
    }

    @Test
    void aTypeBothATableAndADocStringConvertIntoTakesEither() {
        Compilation compilation = new Compilation(directory)
                .source("orders.Orders", """
                        package orders;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class Orders {
                            record Order(String from) {}

                            @DataTableType
                            Order table(DataTable table) {
                                return new Order("table " + table.cell(0, 0));
                            }

                            @DocStringType
                            Order text(String body) {
                                return new Order("text " + body);
                            }

                            @When("the shopper submits:")
                            void submit(Order order) {
                                Calls.add(order.from());
                            }
                        }
                        """)
                .feature("features/orders.feature", """
                        Feature: Orders
                          Scenario: Either
                            When the shopper submits:
                              | tea |
                            And the shopper submits:
                              \"\"\"
                              mug
                              \"\"\"
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("table tea", "text mug");
    }

    @Test
    void theDefaultConverterTakesWhatNoOtherConvertsWithTheTypeWanted() {
        Compilation compilation = new Compilation(directory)
                .source("support.Mapper", """
                        package support;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.gherkin.model.DocString;
                        import io.pickleflow.glue.annotation.api.*;
                        import java.lang.reflect.Type;
                        import java.time.Duration;

                        class Mapper {
                            @DefaultConverter
                            Object convert(Object from, Type to) {
                                if (to == Duration.class) {
                                    return Duration.ofMinutes(Long.parseLong((String) from));
                                }
                                if (from instanceof DataTable table) {
                                    return table.asMap();
                                }
                                if (from instanceof DocString docString) {
                                    return java.util.Map.of(docString.contentType(), docString.content());
                                }
                                return to.getTypeName() + ":" + from;
                            }
                        }
                        """)
                .source("shop.WaitSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;
                        import java.time.Duration;
                        import java.util.Map;

                        class WaitSteps {
                            @When("the shopper waits {} minutes")
                            void waits(Duration duration) {
                                Calls.add("waits " + duration);
                            }

                            @Then("the settings are:")
                            void settings(Map<String, String> settings) {
                                Calls.add("settings " + settings);
                            }
                        }
                        """)
                .feature("features/wait.feature", """
                        Feature: Waiting
                          Scenario: Wait
                            When the shopper waits 5 minutes
                            Then the settings are:
                              | mode | quiet |
                            And the settings are:
                              \"\"\"json
                              {}
                              \"\"\"
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("waits PT5M", "settings {mode=quiet}", "settings {json={}}");
    }

    @Test
    void convertersThatCannotWorkAreErrorsOnTheirMethods() {
        Compilation compilation = new Compilation(directory)
                .source("bad.Converters", """
                        package bad;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.gherkin.model.DocString;
                        import io.pickleflow.glue.annotation.api.*;
                        import java.lang.reflect.Type;

                        class Converters {
                            @ParameterType(value = "{code}", regexps = "\\\\w+")
                            String code(String value) {
                                return value;
                            }

                            @ParameterType(value = "{code}", regexps = "\\\\d+")
                            String again(String value) {
                                return value;
                            }

                            @ParameterType(value = "{count}", regexps = "\\\\d+")
                            int count(int value) {
                                return value;
                            }

                            @DataTableType
                            String first(DataTable table) {
                                return "";
                            }

                            @DataTableType
                            String second(DataTable table) {
                                return "";
                            }

                            @DocStringType({"json", "yaml"})
                            Integer json(String body) {
                                return 1;
                            }

                            @DocStringType("JSON")
                            Integer json2(String body) {
                                return 2;
                            }

                            @DefaultConverter
                            Object one(Object from, Type to) {
                                return from;
                            }

                            @DefaultConverter
                            Object two(Object from, Type to) {
                                return from;
                            }

                            @DataTableType
                            @DocStringType
                            String both(String body) {
                                return body;
                            }

                            @DocStringType
                            void nothing(String body) {
                            }

                            @Given("a document:")
                            void document(@Transpose DocString docString) {
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).containsExactly(
                "PickleFlow: parameter type {code} is declared twice, also by Converters.code",
                "PickleFlow: a @ParameterType method takes the captured value, a String",
                "PickleFlow: two @DataTableType methods convert into java.lang.String, also Converters.first",
                "PickleFlow: two @DocStringType methods convert the same content type into java.lang.Integer, also "
                        + "Converters.json",
                "PickleFlow: there is one @DefaultConverter, Converters.one",
                "PickleFlow: a method converts one way: it cannot be more than one of @ParameterType, "
                        + "@DataTableType, @DocStringType and @DefaultConverter",
                "PickleFlow: a converter returns what it converts into",
                "PickleFlow: @Transpose transposes a DataTable, not a DocString");
    }

    @Test
    void convertersInAnotherPackageAreReachedThroughTheirBridge() {
        Compilation compilation = new Compilation(directory)
                .source("units.Money", """
                        package units;

                        import io.pickleflow.glue.annotation.api.*;

                        class Money {
                            @ParameterType(value = "{money}", regexps = "\\\\$(\\\\d+)", valueGroup = 1)
                            Long cents(String dollars) {
                                return Long.parseLong(dollars) * 100;
                            }
                        }
                        """)
                .source("shop.PaySteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        class PaySteps {
                            @When("the shopper pays {money}")
                            void pay(long cents) {
                                Calls.add("pays " + cents);
                            }
                        }
                        """)
                .feature("features/pay.feature", """
                        Feature: Paying
                          Scenario: Pay
                            When the shopper pays $3
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generated()).contains("units.Money__PickleFlow", "shop.PaySteps__PickleFlow");

        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("pays 300");
    }

    @Test
    void optionalRegexCaptureGroupsPassNullAndScalarWideningWorksWithoutDefaultConverter() {
        Compilation compilation = new Compilation(directory)
                .source("shop.OptionalSteps", """
                        package shop;

                        import io.pickleflow.gherkin.model.step.StepType;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;
                        import org.jspecify.annotations.Nullable;
                        import java.math.BigDecimal;

                        class OptionalSteps {
                            @When(value = "^buy(?: (\\\\d+))? items(?: at (\\\\d+\\\\.\\\\d+))?$",
                                    patternKind = StepType.PatternKind.REGEX)
                            void buy(@Nullable Integer count, @Nullable BigDecimal price) {
                                Calls.add(count + "@" + price);
                            }

                            @When("pay {float} at {int}")
                            void pay(double amount, long count) {
                                Calls.add(amount + ":" + count);
                            }
                        }
                        """)
                .feature("features/optional.feature", """
                        Feature: Optional
                          Scenario: Missing and present captures
                            When buy items
                            And buy 3 items at 12.50
                            And pay 2.5 at 4
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generatedSource("shop.OptionalSteps__PickleFlow"))
                .contains("value0 == null ? null : Integer.valueOf(value0)")
                .contains("value1 == null ? null : new java.math.BigDecimal(value1)");
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("null@null", "3@12.50", "2.5:4");
    }
}
