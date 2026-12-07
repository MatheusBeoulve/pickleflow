package io.pickleflow.processor;

import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which features glue applies to, as {@code @Glue} says, across compilations: each compilation indexes its glue and
 * bridges it, and a later one binds to the glue it sees.
 */
class VisibilityTest {

    private static final String LIBRARY = """
            package browser;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.platform.api.Execution;
            import io.pickleflow.processor.Calls;

            @Glue(visibility = Glue.Visibility.LIBRARY)
            public class BrowserSteps {
                @ParameterType(value = "{page}", regexps = "/\\\\w+")
                Page page(String path) {
                    return new Page(path);
                }

                @Given("the browser opens {page}")
                void open(Page page) {
                    Calls.add("open " + page.path());
                }

                @Around(scope = "scenario")
                void browser(Execution scenario) throws Throwable {
                    Calls.add("browser");
                    scenario.proceed();
                }
            }
            """;

    private static final String PAGE = """
            package browser;

            public record Page(String path) {
            }
            """;

    private static final String INTERNAL = """
            package browser;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.processor.Calls;

            class InternalSteps {
                @Given("an internal step")
                void internal() {
                    Calls.add("internal");
                }
            }
            """;

    private static final String SMOKE = """
            package browser;

            import io.pickleflow.gherkin.model.tag.Meta;
            import java.lang.annotation.*;

            @Meta
            @Retention(RetentionPolicy.RUNTIME)
            public @interface Smoke {
                int level();
            }
            """;

    @TempDir
    Path directory;

    @AfterEach
    void forgetCalls() {
        Calls.take();
    }

    private Compilation library() {
        Compilation library = new Compilation(directory.resolve("library"))
                .source("browser.BrowserSteps", LIBRARY)
                .source("browser.Page", PAGE)
                .source("browser.InternalSteps", INTERNAL)
                .source("browser.Smoke", SMOKE)
                .compile();
        assertThat(library.messages(Diagnostic.Kind.ERROR)).isEmpty();
        return library;
    }

    @Test
    void aCompilationIndexesAndBridgesItsGlueWithoutFeatures() {
        Compilation library = library();

        assertThat(library.generated()).containsExactly("browser.BrowserSteps__PickleFlow",
                "browser.InternalSteps__PickleFlow");
        String index = library.generatedSource(library.generatedWithIndex().stream()
                .filter(name -> name.startsWith(Index.PACKAGE + "."))
                .findFirst()
                .orElseThrow());
        assertThat(index).contains("\"browser.BrowserSteps,browser.InternalSteps\"", "\"browser.Smoke\"",
                directory.resolve("library").toString());
    }

    @Test
    void libraryGlueAndTagTypesApplyInAnotherProject() {
        Compilation library = library();
        Compilation application = new Compilation(directory.resolve("application"))
                .dependsOn(library)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/shop.feature", """
                        # extended: true
                        Feature: Shop
                          @Smoke(level = 1)
                          Scenario: Home
                            Given the browser opens /home
                        """)
                .compile();
        assertThat(application.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(application.messages(Diagnostic.Kind.WARNING)).isEmpty();
        assertThat(application.generated()).as("the library's bridge is the library's")
                .containsExactly("features.ShopSpecification");

        assertThat(application.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("browser", "open /home");
    }

    @Test
    void tagTypesOfAnotherProjectAreCheckedWhenCompiling() {
        Compilation library = library();
        Compilation application = new Compilation(directory.resolve("application"))
                .dependsOn(library)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/shop.feature", """
                        # extended: true
                        Feature: Shop
                          @Smoke
                          Scenario: Home
                            Given the browser opens /home
                        """)
                .compile();

        assertThat(application.success()).isFalse();
        assertThat(application.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .contains("features/shop.feature:3", "META_TAG_ATTRIBUTE_MISSING");
    }

    @Test
    void projectGlueStaysInItsProject() {
        Compilation library = library();
        Compilation application = new Compilation(directory.resolve("application"))
                .dependsOn(library)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/shop.feature", """
                        Feature: Shop
                          Scenario: Inside
                            Given an internal step
                        """)
                .compile();

        assertThat(application.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(application.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/shop.feature:3", "STEP_UNIMPLEMENTED");
    }

    @Test
    void theTestsOfAProjectSeeItsMainGlue() {
        Compilation main = new Compilation(directory.resolve("main"))
                .option("-Apickleflow.project=shop")
                .source("browser.InternalSteps", INTERNAL)
                .compile();
        Compilation tests = new Compilation(directory.resolve("tests"))
                .option("-Apickleflow.project=shop")
                .dependsOn(main)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/shop.feature", """
                        Feature: Shop
                          Scenario: Inside
                            Given an internal step
                        """)
                .compile();

        assertThat(tests.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(tests.messages(Diagnostic.Kind.WARNING)).isEmpty();
        assertThat(tests.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("internal");
    }

    @Test
    void theProjectDefaultsToTheBuildDirectoryOfTheClassOutput() {
        assertThat(Index.project(null, Path.of("/work/shop/target/test-classes")))
                .isEqualTo(Path.of("/work/shop/target").toString())
                .isEqualTo(Index.project(" ", Path.of("/work/shop/target/classes")));
        assertThat(Index.project(null, Path.of("/work/shop/build/classes/java/test")))
                .isEqualTo(Path.of("/work/shop/build").toString());
        assertThat(Index.project(null, Path.of("/work/shop/out"))).isEqualTo(Path.of("/work/shop").toString());
        assertThat(Index.project(" shop ", null)).isEqualTo("shop");
    }

    @Test
    void packageGlueAppliesToTheFeaturesOfItsPackage() {
        Compilation compilation = new Compilation(directory)
                .source("features.payments.PaymentSteps", """
                        package features.payments;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.processor.Calls;

                        @Glue(visibility = Glue.Visibility.PACKAGE)
                        class PaymentSteps {
                            @Given("a payment")
                            void pay() {
                                Calls.add("pay");
                            }

                            @Around(scope = "feature")
                            void payments(Execution feature) throws Throwable {
                                Calls.add("payments " + feature.node().descriptor().name());
                                feature.proceed();
                            }
                        }
                        """)
                .source("features.refunds.RefundSteps", """
                        package features.refunds;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;

                        @Glue(visibility = Glue.Visibility.PACKAGE)
                        class RefundSteps {
                            @Given("a payment")
                            void pay() {
                                Calls.add("refund's payment");
                            }
                        }
                        """)
                .source("shop.ProjectSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        class ProjectSteps {
                            @Given("a refund")
                            void refund() {
                            }
                        }
                        """)
                .feature("features/payments/pay.feature", """
                        Feature: Pay
                          Scenario: Once
                            Given a payment
                        """)
                .feature("features/refunds/refund.feature", """
                        Feature: Refund
                          Scenario: Once
                            Given a payment
                        """)
                .feature("features/other/other.feature", """
                        Feature: Other
                          Scenario: Once
                            Given a payment
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).as("no step is ambiguous: each package sees one")
                .isEmpty();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/other/other.feature:3", "STEP_UNIMPLEMENTED");
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).as("the other package's step is pending")
                .isEqualTo(Status.PENDING);
        assertThat(Calls.take()).containsExactly("payments Pay", "pay", "refund's payment");
    }

    @Test
    void packageConvertersDoNotClashOrLeakAcrossPackages() {
        Compilation compilation = new Compilation(directory)
                .source("features.payments.PaymentConverters", """
                        package features.payments;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;
                        import java.lang.reflect.Type;

                        @Glue(visibility = Glue.Visibility.PACKAGE)
                        class PaymentConverters {
                            record Amount(String value) {}
                            record Entry(String value) {}
                            record Payload(String body) {}

                            @ParameterType(value = "{amount}", regexps = "\\\\d+")
                            Amount amount(String raw) {
                                return new Amount("pay:" + raw);
                            }

                            @DataTableType
                            Entry entry(DataTable table) {
                                return new Entry("pay:" + table.cell(0, 0));
                            }

                            @DocStringType("json")
                            Payload json(String body) {
                                return new Payload("pay:" + body);
                            }

                            @DefaultConverter
                            Object any(Object value, Type wanted) {
                                return "pay:" + value;
                            }

                            @Given("an amount {amount}")
                            void givenAmount(Amount amount) {
                                Calls.add(amount.value());
                            }

                            @When("an entry:")
                            void whenEntry(Entry entry) {
                                Calls.add(entry.value());
                            }

                            @Then("a payload:")
                            void thenPayload(Payload payload) {
                                Calls.add(payload.body());
                            }

                            @Then("a defaulted {word}")
                            void thenDefaulted(CharSequence text) {
                                Calls.add(text.toString());
                            }
                        }
                        """)
                .source("features.refunds.RefundConverters", """
                        package features.refunds;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.processor.Calls;
                        import java.lang.reflect.Type;

                        @Glue(visibility = Glue.Visibility.PACKAGE)
                        class RefundConverters {
                            record Amount(String value) {}
                            record Entry(String value) {}
                            record Payload(String body) {}

                            @ParameterType(value = "{amount}", regexps = "[A-Z]+")
                            Amount amount(String raw) {
                                return new Amount("refund:" + raw);
                            }

                            @DataTableType
                            Entry entry(DataTable table) {
                                return new Entry("refund:" + table.cell(0, 0));
                            }

                            @DocStringType("json")
                            Payload json(String body) {
                                return new Payload("refund:" + body);
                            }

                            @DefaultConverter
                            Object any(Object value, Type wanted) {
                                return "refund:" + value;
                            }

                            @Given("an amount {amount}")
                            void givenAmount(Amount amount) {
                                Calls.add(amount.value());
                            }

                            @When("an entry:")
                            void whenEntry(Entry entry) {
                                Calls.add(entry.value());
                            }

                            @Then("a payload:")
                            void thenPayload(Payload payload) {
                                Calls.add(payload.body());
                            }

                            @Then("a defaulted {word}")
                            void thenDefaulted(CharSequence text) {
                                Calls.add(text.toString());
                            }
                        }
                        """)
                .feature("features/payments/pay.feature", """
                        Feature: Pay
                          Scenario: Converted
                            Given an amount 42
                            When an entry:
                              | card |
                            Then a payload:
                              \"\"\"json
                              ok
                              \"\"\"
                            And a defaulted note
                        """)
                .feature("features/refunds/refund.feature", """
                        Feature: Refund
                          Scenario: Converted
                            Given an amount USD
                            When an entry:
                              | cash |
                            Then a payload:
                              \"\"\"json
                              done
                              \"\"\"
                            And a defaulted memo
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly(
                "pay:42", "pay:card", "pay:ok", "pay:note",
                "refund:USD", "refund:cash", "refund:done", "refund:memo");
    }
}
