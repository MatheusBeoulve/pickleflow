package io.github.pickleflow.compat.cucumber.runtime;

import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.tools.Diagnostic;

import static org.assertj.core.api.Assertions.assertThat;

class CucumberIndexerTest {

    @TempDir
    Path temp;

    @Test
    void runsEnglishAndLocalizedStepAnnotationsWithExpressionsRegexAndRepeats() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/cukes.feature", """
                        Feature: Cukes
                          Scenario: Eat cukes
                            Given I have 5 cukes
                            And I say "hello"
                            When I eat 2 cukes
                            But I do not drop any
                            Then I have 3 cukes left
                        """)
                .feature("features/pt.feature", """
                        # language: pt
                        Funcionalidade: Frutas
                          Cenario: Contar
                            Dado que tenho 4 mangas
                            Entao restam 4 mangas
                        """)
                .source("cukes.StepDefs", """
                        package cukes;

                        import io.cucumber.java.en.And;
                        import io.cucumber.java.en.But;
                        import io.cucumber.java.en.Given;
                        import io.cucumber.java.en.Then;
                        import io.cucumber.java.en.When;
                        import io.cucumber.java.pt.Dado;
                        import io.cucumber.java.pt.Entao;

                        import java.util.ArrayList;
                        import java.util.List;

                        public class StepDefs {
                            public static final List<String> LOG = new ArrayList<>();
                            private int count;

                            @Given("I have {int} cukes")
                            public void have(int n) {
                                count = n;
                                LOG.add("given:" + n);
                            }

                            @And("I say {string}")
                            public void say(String word) {
                                LOG.add("say:" + word);
                            }

                            @When("^I eat (\\\\d+) cukes$")
                            public void eat(int n) {
                                count -= n;
                                LOG.add("eat:" + n);
                            }

                            @But("I do not drop any")
                            @But("I keep them safe")
                            public void keepSafe() {
                                LOG.add("safe");
                            }

                            @Then("I have {int} cukes left")
                            public void left(int expected) {
                                if (count != expected) {
                                    throw new AssertionError("expected " + expected + " got " + count);
                                }
                                LOG.add("left:" + expected);
                            }

                            @Dado("que tenho {int} mangas")
                            public void tenho(int n) {
                                count = n;
                                LOG.add("pt-given:" + n);
                            }

                            @Entao("restam {int} mangas")
                            public void restam(int expected) {
                                if (count != expected) {
                                    throw new AssertionError("expected " + expected + " got " + count);
                                }
                                LOG.add("pt-then:" + expected);
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();

        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);

        Class<?> stepDefs = compilation.loader().loadClass("cukes.StepDefs");
        @SuppressWarnings("unchecked")
        List<String> log = (List<String>) stepDefs.getField("LOG").get(null);
        assertThat(log).containsExactly(
                "given:5", "say:hello", "eat:2", "safe", "left:3",
                "pt-given:4", "pt-then:4");
    }

    @Test
    void runsLifecycleHooksWithOrderTagsScenarioAndRunScope() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/hooks.feature", """
                        Feature: Hooks
                          @smoke
                          Scenario: Passing smoke
                            Given step "ok"

                          @smoke @wip
                          Scenario: Excluded wip
                            Given step "wip"

                          @smoke @boom
                          Scenario: Failing smoke
                            Given step "fail"
                        """)
                .source("hooks.HookDefs", """
                        package hooks;

                        import io.cucumber.java.After;
                        import io.cucumber.java.AfterAll;
                        import io.cucumber.java.Before;
                        import io.cucumber.java.BeforeAll;
                        import io.cucumber.java.Scenario;
                        import io.cucumber.java.en.Given;

                        import java.util.ArrayList;
                        import java.util.List;

                        public class HookDefs {
                            public static final List<String> LOG = new ArrayList<>();

                            @BeforeAll(order = 1)
                            public static void beforeAll() {
                                LOG.add("beforeAll");
                            }

                            @AfterAll(order = 1)
                            public static void afterAll() {
                                LOG.add("afterAll");
                            }

                            @Before(value = "@smoke and not @wip", order = 1)
                            public void beforeFirst(Scenario scenario) {
                                LOG.add("before1:" + scenario.getName() + ":" + scenario.getSourceTagNames()
                                        + ":" + scenario.getStatus());
                            }

                            @Before(value = "@smoke and not @wip", order = 2)
                            public void beforeSecond() {
                                LOG.add("before2");
                            }

                            @After(value = "@smoke and not @wip", order = 1)
                            public void afterOuter(Scenario scenario) {
                                LOG.add("after1:" + scenario.getName() + ":failed=" + scenario.isFailed()
                                        + ":status=" + scenario.getStatus());
                            }

                            @After(value = "@smoke and not @wip", order = 2)
                            public void afterInner() {
                                LOG.add("after2");
                            }

                            @Given("step {string}")
                            public void step(String mode) {
                                LOG.add("step:" + mode);
                                if ("fail".equals(mode)) {
                                    throw new IllegalStateException("boom");
                                }
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();

        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).isEqualTo(Status.FAILED);

        Class<?> hookDefs = compilation.loader().loadClass("hooks.HookDefs");
        @SuppressWarnings("unchecked")
        List<String> log = (List<String>) hookDefs.getField("LOG").get(null);
        assertThat(log).containsExactly(
                "beforeAll",
                "before1:Passing smoke:[@smoke]:UNDEFINED",
                "before2",
                "step:ok",
                "after2",
                "after1:Passing smoke:failed=false:status=PASSED",
                "step:wip",
                "before1:Failing smoke:[@smoke, @boom]:UNDEFINED",
                "before2",
                "step:fail",
                "after2",
                "after1:Failing smoke:failed=true:status=FAILED",
                "afterAll");
    }

    @Test
    void convertsParameterTypesDataTablesDocStringsAndTransposedTables() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/convert.feature", """
                        Feature: Converters
                          Scenario: All converters
                            Given the color is red and the shade is blue
                            And a catalog table:
                              | name | count |
                              | pen  | 3     |
                              | book | 7     |
                            And authors by entry:
                              | name  |
                              | Alice |
                              | Bob   |
                            And numbers by row:
                              | 10 |
                              | 20 |
                            And a payload:
                              \"\"\"json
                              {"ok":true}
                              \"\"\"
                            And a transposed key-value table:
                              | a | b |
                              | 1 | 2 |
                        """)
                .source("convert.ConverterDefs", """
                        package convert;

                        import io.cucumber.datatable.DataTable;
                        import io.cucumber.java.DataTableType;
                        import io.cucumber.java.DocStringType;
                        import io.cucumber.java.ParameterType;
                        import io.cucumber.java.Transpose;
                        import io.cucumber.java.en.Given;

                        import java.util.ArrayList;
                        import java.util.List;
                        import java.util.Map;

                        public class ConverterDefs {
                            public static final List<String> LOG = new ArrayList<>();

                            public record Color(String name) {}
                            public record Catalog(int totalRows) {}
                            public record Author(String name) {}
                            public record JsonBody(String raw) {}

                            @ParameterType("red|green|blue")
                            public Color color(String value) {
                                return new Color(value);
                            }

                            @ParameterType(name = "shade", value = "red|green|blue")
                            public String shadeType(String value) {
                                return value.toUpperCase();
                            }

                            @DataTableType
                            public Catalog toCatalog(DataTable table) {
                                return new Catalog(table.height());
                            }

                            @DataTableType
                            public Author toAuthor(Map<String, String> entry) {
                                return new Author(entry.get("name"));
                            }

                            @DataTableType
                            public Integer toRowNumber(List<String> row) {
                                return Integer.parseInt(row.get(0));
                            }

                            @DocStringType
                            public JsonBody json(String body) {
                                return new JsonBody(body.strip());
                            }

                            @Given("the color is {color} and the shade is {shade}")
                            public void colors(Color color, String shade) {
                                LOG.add("colors:" + color.name() + "," + shade);
                            }

                            @Given("a catalog table:")
                            public void catalog(Catalog catalog) {
                                LOG.add("catalog:" + catalog.totalRows());
                            }

                            @Given("authors by entry:")
                            public void authors(List<Author> authors) {
                                LOG.add("authors:" + authors.stream().map(Author::name).toList());
                            }

                            @Given("numbers by row:")
                            public void numbers(List<Integer> numbers) {
                                LOG.add("numbers:" + numbers);
                            }

                            @Given("a payload:")
                            public void payload(JsonBody body) {
                                LOG.add("json:" + body.raw());
                            }

                            @Given("a transposed key-value table:")
                            public void transposed(@Transpose Catalog catalog) {
                                LOG.add("transposed:" + catalog.totalRows());
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();

        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);

        Class<?> defs = compilation.loader().loadClass("convert.ConverterDefs");
        @SuppressWarnings("unchecked")
        List<String> log = (List<String>) defs.getField("LOG").get(null);
        assertThat(log).containsExactly(
                "colors:red,BLUE",
                "catalog:3",
                "authors:[Alice, Bob]",
                "numbers:[10, 20]",
                "json:{\"ok\":true}",
                "transposed:2");
    }

    @Test
    void passesCucumberDataTableAndDocStringDirectlyIncludingTransposeAndADocStringsText() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/direct.feature", """
                        Feature: Direct blocks
                          Scenario: Direct table and docString
                            Given a table:
                              | k1 | k2 |
                              | v1 | v2 |
                            And a doc:
                              \"\"\"yaml
                              key: value
                              \"\"\"
                            And a text:
                              \"\"\"yaml
                              plain: text
                              \"\"\"
                        """)
                .source("direct.DirectDefs", """
                        package direct;

                        import io.cucumber.datatable.DataTable;
                        import io.cucumber.docstring.DocString;
                        import io.cucumber.java.Transpose;
                        import io.cucumber.java.en.Given;

                        import java.util.ArrayList;
                        import java.util.List;

                        public class DirectDefs {
                            public static final List<String> LOG = new ArrayList<>();

                            @Given("a table:")
                            public void table(@Transpose DataTable table) {
                                LOG.add("rows=" + table.asLists());
                            }

                            @Given("a doc:")
                            public void doc(DocString doc) {
                                LOG.add("doc=" + doc.getContentType() + ":" + doc.getContent().strip());
                            }

                            @Given("a text:")
                            public void text(String text) {
                                LOG.add("text=" + text.strip());
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();

        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);

        Class<?> defs = compilation.loader().loadClass("direct.DirectDefs");
        @SuppressWarnings("unchecked")
        List<String> log = (List<String>) defs.getField("LOG").get(null);
        assertThat(log).containsExactly(
                "rows=[[k1, v1], [k2, v2]]",
                "doc=yaml:key: value",
                "text=plain: text");
    }

    @Test
    void supportsMixedCucumberAndPickleFlowGlueInSameCompilation() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/mixed.feature", """
                        Feature: Mixed
                          Scenario: Gradual migration
                            Given cucumber setup with 10
                            When pickleflow adds 5
                            Then total is 15
                        """)
                .source("mixed.MixedDefs", """
                        package mixed;

                        import io.cucumber.java.en.Given;
                        import io.cucumber.java.en.Then;
                        import io.github.pickleflow.glue.annotation.api.When;

                        public class MixedDefs {
                            private int total;

                            @Given("cucumber setup with {int}")
                            public void setup(int value) {
                                total = value;
                            }

                            @When("pickleflow adds {int}")
                            public void add(int delta) {
                                total += delta;
                            }

                            @Then("total is {int}")
                            public void verify(int expected) {
                                if (total != expected) {
                                    throw new AssertionError("expected " + expected + " got " + total);
                                }
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();

        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void reportsDiagnosticsForInvalidCucumberHooksAndConverters() {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("invalid.BadGlue", """
                        package invalid;

                        import io.cucumber.java.Before;
                        import io.cucumber.java.BeforeAll;
                        import io.cucumber.java.DataTableType;

                        public class BadGlue {

                            @BeforeAll
                            public void nonStaticBeforeAll() {}

                            @BeforeAll
                            public static void beforeAllWithParam(String bad) {}

                            @Before
                            public void badBeforeParam(String bad) {}

                            @DataTableType
                            public String badTableParam(Integer bad) {
                                return "";
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR))
                .anyMatch(msg -> msg.contains("@BeforeAll method must be static"))
                .anyMatch(msg -> msg.contains("@BeforeAll takes no parameters"))
                .anyMatch(msg -> msg.contains("@Before takes no parameters or a single io.cucumber.java.Scenario"))
                .anyMatch(msg -> msg.contains("unsupported @DataTableType parameter type"));
    }

    @Test
    void reportsItsProblemsUnderItsOwnCodesAndShipsTheirCatalog() throws IOException {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("invalid.BadGlue", """
                        package invalid;

                        import io.cucumber.java.BeforeAll;
                        import io.cucumber.java.DocStringType;

                        public class BadGlue {

                            @BeforeAll
                            public void nonStaticBeforeAll() {}

                            @DocStringType
                            public void nothing(String body) {}
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        String report = Files.readString(compilation.classes().resolve("META-INF/pickleflow/diagnostics.json"));
        assertThat(report).containsPattern("\"code\"\\s*:\\s*\"cucumber/HOOK_SIGNATURE_INVALID\"")
                .containsPattern("\"annotation\"\\s*:\\s*\"@BeforeAll\"")
                .containsPattern("\"code\"\\s*:\\s*\"cucumber/CONVERTER_RETURNS_NOTHING\"")
                .doesNotContain("jvm/GLUE_SOURCE_ERROR");
        String catalog = Files.readString(compilation.classes().resolve("META-INF/pickleflow/catalogs/cucumber.json"));
        assertThat(catalog).containsPattern("\"owner\"\\s*:\\s*\"cucumber\"")
                .contains("EXPRESSION_UNSUPPORTED", "HOOK_SIGNATURE_INVALID", "CONVERTER_SIGNATURE_INVALID",
                        "CONVERTER_RETURNS_NOTHING", "PARAMETER_TYPE_INVALID");
    }

    @Test
    void aCucumberContextConfigurationClassNeedsTheSpringTestStarterThatRunsIt() throws IOException {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("spring.ContextConfiguration", """
                        package spring;

                        import io.cucumber.spring.CucumberContextConfiguration;

                        @CucumberContextConfiguration
                        class ContextConfiguration {}
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        String report = Files.readString(compilation.classes().resolve("META-INF/pickleflow/diagnostics.json"));
        assertThat(report).containsPattern("\"code\"\\s*:\\s*\"cucumber-spring/CONFIGURER_MISSING\"")
                .contains("pickleflow-starter-spring-boot-test");
        String catalog = Files.readString(
                compilation.classes().resolve("META-INF/pickleflow/catalogs/cucumber-spring.json"));
        assertThat(catalog).contains("CONFIGURER_MISSING", "CONTEXT_CONFIGURATION_AMBIGUOUS");
    }

    @Test
    void onlyOneClassConfiguresTheRun() throws IOException {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("spring.FirstConfiguration", """
                        package spring;

                        @io.cucumber.spring.CucumberContextConfiguration
                        public class FirstConfiguration {}
                        """)
                .source("spring.SecondConfiguration", """
                        package spring;

                        @io.cucumber.spring.CucumberContextConfiguration
                        public class SecondConfiguration {}
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        String report = Files.readString(compilation.classes().resolve("META-INF/pickleflow/diagnostics.json"));
        assertThat(report).containsPattern("\"code\"\\s*:\\s*\"cucumber-spring/CONTEXT_CONFIGURATION_AMBIGUOUS\"")
                .contains("spring.FirstConfiguration", "spring.SecondConfiguration")
                .doesNotContain("CONFIGURER_MISSING");
    }

    @Test
    void anInjectorSourceNeedsTheCucumberGuiceModuleThatRunsIt() throws IOException {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("guice.BaseSource", """
                        package guice;

                        public abstract class BaseSource implements io.cucumber.guice.InjectorSource {}
                        """)
                .source("guice.YourInjectorSource", """
                        package guice;

                        import com.google.inject.Guice;
                        import com.google.inject.Injector;
                        import io.cucumber.guice.CucumberModules;

                        public class YourInjectorSource extends BaseSource {
                            @Override
                            public Injector getInjector() {
                                return Guice.createInjector(CucumberModules.createScenarioModule());
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        String report = Files.readString(compilation.classes().resolve("META-INF/pickleflow/diagnostics.json"));
        assertThat(report).containsPattern("\"code\"\\s*:\\s*\"cucumber-guice/CONFIGURER_MISSING\"")
                .contains("YourInjectorSource", "pickleflow-compat-cucumber-guice")
                .doesNotContain("BaseSource");
        String catalog = Files.readString(
                compilation.classes().resolve("META-INF/pickleflow/catalogs/cucumber-guice.json"));
        assertThat(catalog).contains("CONFIGURER_MISSING", "INJECTOR_SOURCE_AMBIGUOUS");
    }

    @Test
    void onlyOneClassGivesTheRunItsInjector() throws IOException {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("guice.FirstSource", """
                        package guice;

                        public class FirstSource implements io.cucumber.guice.InjectorSource {
                            @Override
                            public com.google.inject.Injector getInjector() {
                                return com.google.inject.Guice.createInjector();
                            }
                        }
                        """)
                .source("guice.SecondSource", """
                        package guice;

                        public class SecondSource implements io.cucumber.guice.InjectorSource {
                            @Override
                            public com.google.inject.Injector getInjector() {
                                return com.google.inject.Guice.createInjector();
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        String report = Files.readString(compilation.classes().resolve("META-INF/pickleflow/diagnostics.json"));
        assertThat(report).containsPattern("\"code\"\\s*:\\s*\"cucumber-guice/INJECTOR_SOURCE_AMBIGUOUS\"")
                .contains("guice.FirstSource", "guice.SecondSource")
                .doesNotContain("CONFIGURER_MISSING");
    }

    @Test
    void runsMultiCaptureParameterTypeAndDefaultTransformers() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/defaults.feature", """
                        Feature: Defaults
                          Scenario: Multi-capture and default conversions
                            Given today is 2024-05-10
                            And the items:
                              | name  | qty |
                              | apple | 2   |
                              | pear  | 3   |
                            When I pay 15
                            Then date is 2024-05-10, qty 5, paid 15.0
                        """)
                .source("defaults.DefaultsGlue", """
                        package defaults;

                        import io.cucumber.java.DefaultDataTableCellTransformer;
                        import io.cucumber.java.DefaultDataTableEntryTransformer;
                        import io.cucumber.java.DefaultParameterTransformer;
                        import io.cucumber.java.ParameterType;
                        import io.cucumber.java.en.Given;
                        import io.cucumber.java.en.Then;
                        import io.cucumber.java.en.When;

                        import java.lang.reflect.Type;
                        import java.time.LocalDate;
                        import java.util.List;
                        import java.util.Map;

                        public class DefaultsGlue {
                            private LocalDate currentDate;
                            private int totalQty;
                            private double paid;

                            @ParameterType("([0-9]{4})-([0-9]{2})-([0-9]{2})")
                            public LocalDate iso8601Date(String year, String month, String day) {
                                return LocalDate.of(
                                        Integer.parseInt(year),
                                        Integer.parseInt(month),
                                        Integer.parseInt(day));
                            }

                            @DefaultParameterTransformer
                            @DefaultDataTableEntryTransformer
                            @DefaultDataTableCellTransformer
                            public Object transformer(Object fromValue, Type toValueType) {
                                if (toValueType == LocalDate.class) {
                                    return LocalDate.parse(String.valueOf(fromValue));
                                }
                                if (toValueType == double.class || toValueType == Double.class) {
                                    return Double.parseDouble(String.valueOf(fromValue));
                                }
                                // Cucumber gives the transformer every regex group, an int's too
                                if (toValueType == int.class || toValueType == Integer.class) {
                                    return Integer.parseInt(String.valueOf(fromValue));
                                }
                                if (toValueType == Item.class && fromValue instanceof Map<?, ?> row) {
                                    return new Item(
                                            String.valueOf(row.get("name")),
                                            Integer.parseInt(String.valueOf(row.get("qty"))));
                                }
                                throw new IllegalArgumentException("Unsupported: " + toValueType);
                            }

                            @Given("today is {iso8601Date}")
                            public void todayIs(LocalDate date) {
                                currentDate = date;
                            }

                            @Given("the items:")
                            public void theItems(List<Item> items) {
                                totalQty = items.stream().mapToInt(Item::qty).sum();
                            }

                            @When("I pay {}")
                            public void iPay(double amount) {
                                paid = amount;
                            }

                            @Then("^date is ([0-9]{4}-[0-9]{2}-[0-9]{2}), qty (\\\\d+), paid (\\\\d+\\\\.\\\\d+)$")
                            public void verify(LocalDate date, int qty, double expectedPaid) {
                                if (!date.equals(currentDate) || qty != totalQty || Double.compare(paid, expectedPaid) != 0) {
                                    throw new AssertionError("mismatch");
                                }
                            }

                            public record Item(String name, int qty) {}
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();

        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void singleCaptureParameterTypeReceivesTheFirstCaptureGroupValue() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/width.feature", """
                        Feature: Width
                          Scenario: Parse a width
                            Given the width is 10px
                        """)
                .source("width.WidthGlue", """
                        package width;

                        import io.cucumber.java.ParameterType;
                        import io.cucumber.java.en.Given;
                        import java.util.ArrayList;
                        import java.util.List;

                        public class WidthGlue {
                            public static final List<Integer> SEEN = new ArrayList<>();

                            @ParameterType("(\\\\d+)px")
                            public int px(String value) {
                                return Integer.parseInt(value);
                            }

                            @Given("the width is {px}")
                            public void width(int width) {
                                SEEN.add(width);
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void reportsCucumberExpressionOptionalTextAndAlternativesInsteadOfMismatchingSilently() {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .source("optional.OptionalGlue", """
                        package optional;

                        import io.cucumber.java.en.Given;

                        public class OptionalGlue {
                            @Given("I have {int} cucumber(s)")
                            public void cucumbers(int count) {}

                            @Given("I see (red|blue) lights")
                            public void lights(String color) {}
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR))
                .anyMatch(msg -> msg.contains("I have {int} cucumber(s)")
                        && msg.contains("optional text"))
                .anyMatch(msg -> msg.contains("I see (red|blue) lights")
                        && msg.contains("alternatives"));
    }

    @Test
    void recognizesCucumberSlashDelimitedRegularExpressions() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/slash.feature", """
                        Feature: Slash regexp
                          Scenario: Slash delimited
                            Given I have 3 cukes
                        """)
                .source("slash.SlashGlue", """
                        package slash;

                        import io.cucumber.java.en.Given;

                        public class SlashGlue {
                            public static int seen;

                            @Given("/^I have (\\\\d+) cukes$/")
                            public void cukes(int count) {
                                seen = count;
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void runsSeparateDefaultTransformersWithTheirDocumentedSignatures() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/split-defaults.feature", """
                        Feature: Separate defaults
                          Scenario: Defaults by role
                            Given today is 2024-05-10
                            And the items:
                              | name  | qty |
                              | apple | 2   |
                              | pear  | 3   |
                            And the scores:
                              | a | b |
                              | 1 | 2 |
                            And the prices:
                              | apple | 2 |
                              | pear  | 3 |
                            And the stock:
                              | 7 | 9 |
                            When I pay 1500
                            Then the totals are 5 and 1500 and 2024-05-10
                        """)
                .source("split.SplitGlue", """
                        package split;

                        import io.cucumber.java.DefaultDataTableCellTransformer;
                        import io.cucumber.java.DefaultDataTableEntryTransformer;
                        import io.cucumber.java.DefaultParameterTransformer;
                        import io.cucumber.java.en.Given;
                        import io.cucumber.java.en.Then;
                        import io.cucumber.java.en.When;

                        import java.lang.reflect.Type;
                        import java.time.LocalDate;
                        import java.util.List;
                        import java.util.Map;

                        public class SplitGlue {
                            private LocalDate currentDate;
                            private int totalQty;
                            private Money paid;

                            public record Item(String name, int qty) {}
                            public record Money(String value) {}

                            @DefaultParameterTransformer
                            public Object parameter(String from, Type to) {
                                if (to == LocalDate.class) {
                                    return LocalDate.parse(from);
                                }
                                if (to == Money.class) {
                                    return new Money(from);
                                }
                                // Cucumber gives the transformer every regex group, an int's too
                                if (to == int.class) {
                                    return Integer.parseInt(from);
                                }
                                throw new IllegalArgumentException("parameter " + to);
                            }

                            @DefaultDataTableEntryTransformer
                            public Object entry(Map<String, String> row, Type to) {
                                if (to == Item.class) {
                                    return new Item(row.get("name"), Integer.parseInt(row.get("qty")));
                                }
                                throw new IllegalArgumentException("entry " + to);
                            }

                            @DefaultDataTableCellTransformer
                            public Object cell(String from, Type to) {
                                if (to == Integer.class || to == int.class) {
                                    return Integer.parseInt(from);
                                }
                                throw new IllegalArgumentException("cell " + to);
                            }

                            @Given("^today is ([0-9]{4}-[0-9]{2}-[0-9]{2})$")
                            public void today(LocalDate date) {
                                currentDate = date;
                            }

                            @Given("the items:")
                            public void items(List<Item> items) {
                                totalQty = items.stream().mapToInt(Item::qty).sum();
                            }

                            @Given("the scores:")
                            public void scores(List<Map<String, Integer>> scores) {
                                if (scores.size() != 1
                                        || scores.get(0).get("a") != 1
                                        || scores.get(0).get("b") != 2) {
                                    throw new AssertionError("scores: " + scores);
                                }
                            }

                            @Given("the prices:")
                            public void prices(Map<String, Integer> prices) {
                                if (!prices.equals(Map.of("apple", 2, "pear", 3))) {
                                    throw new AssertionError("prices: " + prices);
                                }
                            }

                            @Given("the stock:")
                            public void stock(Map<Integer, Integer> stock) {
                                if (!stock.equals(Map.of(7, 9))) {
                                    throw new AssertionError("stock: " + stock);
                                }
                            }

                            @When("I pay {}")
                            public void pay(Money money) {
                                paid = money;
                            }

                            @Then("^the totals are ([0-9]+) and ([0-9]+) and "
                                    + "([0-9]{4}-[0-9]{2}-[0-9]{2})$")
                            public void totals(int qty, int paidCents, LocalDate date) {
                                if (totalQty != qty
                                        || !paid.value().equals(String.valueOf(paidCents))
                                        || !currentDate.equals(date)) {
                                    throw new AssertionError("totals did not match");
                                }
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void convertsBuiltInCucumberDataTableShapes() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/builtin-tables.feature", """
                        Feature: Built-in tables
                          Scenario: Built-in table shapes
                            Given string maps:
                              | name  | qty |
                              | apple | 2   |
                            And string lists:
                              | a | b |
                              | c | d |
                            And a string list:
                              | x |
                              | y |
                        """)
                .source("builtin.BuiltinGlue", """
                        package builtin;

                        import io.cucumber.java.en.Given;

                        import java.util.List;
                        import java.util.Map;

                        public class BuiltinGlue {
                            @Given("string maps:")
                            public void maps(List<Map<String, String>> rows) {
                                if (rows.size() != 1
                                        || !"apple".equals(rows.get(0).get("name"))
                                        || !"2".equals(rows.get(0).get("qty"))) {
                                    throw new AssertionError("maps: " + rows);
                                }
                            }

                            @Given("string lists:")
                            public void lists(List<List<String>> rows) {
                                if (!rows.equals(List.of(List.of("a", "b"), List.of("c", "d")))) {
                                    throw new AssertionError("lists: " + rows);
                                }
                            }

                            @Given("a string list:")
                            public void list(List<String> values) {
                                if (!values.equals(List.of("x", "y"))) {
                                    throw new AssertionError("list: " + values);
                                }
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void regexStepCapturesResolveRegisteredParameterTypesByRegexp() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/regex-type.feature", """
                        Feature: Regex parameter type
                          Scenario: Regex capture converted by a parameter type
                            Given the chosen color is blue
                        """)
                .source("regexcolor.RegexColorGlue", """
                        package regexcolor;

                        import io.cucumber.java.ParameterType;
                        import io.cucumber.java.en.Given;

                        public class RegexColorGlue {
                            public record Color(String value) {}
                            public static Color seen;

                            @ParameterType("red|blue")
                            public Color color(String value) {
                                return new Color(value);
                            }

                            @Given("^the chosen color is (red|blue)$")
                            public void chosen(Color color) {
                                seen = color;
                                if (!"blue".equals(color.value())) {
                                    throw new AssertionError("color: " + color);
                                }
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void dataTableTypeWithStringParameterConvertsEveryCell() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/cell-types.feature", """
                        Feature: Cell types
                          Scenario: Cells converted by a data table type
                            Given the colors:
                              | red  |
                              | blue |
                        """)
                .source("celltype.CellGlue", """
                        package celltype;

                        import io.cucumber.java.DataTableType;
                        import io.cucumber.java.en.Given;

                        import java.util.List;

                        public class CellGlue {
                            public record Color(String value) {}
                            public static List<Color> seen;

                            @DataTableType
                            public Color color(String value) {
                                return new Color(value);
                            }

                            @Given("the colors:")
                            public void colors(List<Color> colors) {
                                seen = colors;
                                if (!colors.equals(List.of(new Color("red"), new Color("blue")))) {
                                    throw new AssertionError("colors: " + colors);
                                }
                            }
                        }
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void cucumberGlueInADependencyModuleAppliesWithoutAPickleFlowGlueAnnotation() throws Exception {
        CucumberCompilation library = new CucumberCompilation(temp.resolve("library"))
                .source("library.SharedSteps", """
                        package library;

                        import io.cucumber.java.en.Given;

                        public class SharedSteps {
                            public static boolean ran;

                            @Given("a shared step")
                            public void shared() {
                                ran = true;
                            }
                        }
                        """)
                .compile();
        assertThat(library.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(library.success()).isTrue();

        CucumberCompilation application = new CucumberCompilation(temp.resolve("app"))
                .dependsOn(library)
                .source("app.Nothing", "package app; class Nothing {}")
                .feature("features/shared.feature", """
                        Feature: Shared
                          Scenario: Uses library glue
                            Given a shared step
                        """)
                .compile();

        assertThat(application.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(application.success()).isTrue();
        List<Event> events = new ArrayList<>();
        Result result = application.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
    }

    @Test
    void reportsErrorForUnsupportedCucumberExpressionAlternation() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp.resolve("alt"))
                .source("alt.PetSteps", """
                        package alt;

                        import io.cucumber.java.en.Given;

                        public class PetSteps {
                            @Given("I have a cat/dog")
                            public void pet() {}
                        }
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isNotEmpty();
    }

    @Test
    void capturesOutermostGroupsForMultiParameterCucumberParameterType() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp.resolve("nested-param"))
                .feature("features/vehicle.feature", """
                        Feature: Vehicles
                          Scenario: Drive
                            Given a blue car
                        """)
                .source("vehicle.Steps", """
                        package vehicle;

                        import io.cucumber.java.ParameterType;
                        import io.cucumber.java.en.Given;

                        public class Steps {
                            public static String last;

                            @ParameterType("((red|blue)) (car|truck)")
                            public String vehicle(String color, String kind) {
                                return color + ":" + kind;
                            }

                            @Given("a {vehicle}")
                            public void aVehicle(String vehicle) {
                                last = vehicle;
                            }
                        }
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
        Class<?> steps = Class.forName("vehicle.Steps", true, compilation.loader());
        assertThat(steps.getField("last").get(null)).isEqualTo("blue:car");
    }

    @Test
    void appliesTheDefaultParameterTransformerToAnonymousParametersOnlyAsCucumberDoes() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp)
                .feature("features/waits.feature", """
                        Feature: Waits
                          Scenario: A named parameter type is no anonymous one
                            Given a wait of 30 seconds
                        """)
                .source("waits.WaitSteps", """
                        package waits;

                        import io.cucumber.java.DefaultParameterTransformer;
                        import io.cucumber.java.en.Given;

                        import java.lang.reflect.Type;
                        import java.time.Duration;

                        public class WaitSteps {
                            @DefaultParameterTransformer
                            public Object transform(String value, Type to) {
                                return Duration.ofSeconds(Long.parseLong(value));
                            }

                            @Given("a wait of {word} seconds")
                            public void waitFor(Duration wait) {
                            }
                        }
                        """)
                .compile();

        // Cucumber fails the step when it runs: {word} makes a String, which it does not transform
        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR))
                .anyMatch(msg -> msg.contains("parameter 'wait' is java.time.Duration, which {word} cannot become")
                        && msg.contains("converts only anonymous ones, such as {}"));
    }

    @Test
    void passesCucumbersOwnTableOrDocStringToABlockOfTypeObject() throws Exception {
        CucumberCompilation compilation = new CucumberCompilation(temp.resolve("object-block"))
                .feature("features/blocks.feature", """
                        Feature: Blocks
                          Scenario: Either block
                            Given a block:
                              | a | |
                            And a block:
                              \"""
                              text
                              \"""
                        """)
                .source("blocks.Steps", """
                        package blocks;

                        import io.cucumber.datatable.DataTable;
                        import io.cucumber.docstring.DocString;
                        import io.cucumber.java.en.Given;

                        import java.util.ArrayList;
                        import java.util.List;

                        public class Steps {
                            public static final List<String> RECEIVED = new ArrayList<>();

                            @Given("a block:")
                            public void block(Object block) {
                                RECEIVED.add(block instanceof DataTable table ? "table " + table.cells()
                                        : block instanceof DocString docString ? "doc " + docString.getContent()
                                        : String.valueOf(block));
                            }
                        }
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        List<Event> events = new ArrayList<>();
        Result result = compilation.run(events);
        assertThat(result.status()).as("events=%s", events).isEqualTo(Status.PASSED);
        Class<?> steps = Class.forName("blocks.Steps", true, compilation.loader());
        // an empty cell is null, as Cucumber's runner makes it
        assertThat(steps.getField("RECEIVED").get(null)).hasToString("[table [[a, null]], doc text]");
    }
}
