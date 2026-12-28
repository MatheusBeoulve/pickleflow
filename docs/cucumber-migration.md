# Migrating from Cucumber-JVM

Move an existing `cucumber-java` test suite onto PickleFlow's JUnit Platform engine in about five minutes—most step
definitions, hooks, and `.feature` files run unchanged. See [Known limits](#known-limits) for the constructs that
need a regular expression or annotation change first.

The `pickleflow-compat-cucumber-runtime` module bridges `io.cucumber.java` annotations and parameter/table types directly into PickleFlow's polyglot Jandex+ASM bytecode indexer and runtime: its Cucumber glue dialect (`pickleflow-compat-cucumber-glue`, which it brings along) reads Cucumber glue through the same rules as PickleFlow's own, and its adapters run it.

**Supported versions:** PickleFlow's defaults remain **JUnit 5** (`5.10.2`) and **Cucumber 7** (`7.20.1`), and CI also verifies compatibility against **JUnit 6** (`6.1.3`) and **Cucumber 8** (`8.1.0`) using the same modules and runner (`pickleflow-runner-junit5`). No separate compatibility artifacts are needed—override `org.junit:junit-bom` and `io.cucumber:cucumber-bom` in your build if you use JUnit 6 and Cucumber 8.

---

## What works out of the box

* **Step definitions**: `@Given`, `@When`, `@Then`, `@And`, `@But`, and localized annotations marked with `@StepDefinitionAnnotation` / `@StepDefinitionAnnotations`.
  Glue compiled in a dependency module is picked up without a PickleFlow `@Glue` annotation.
* **Lifecycle hooks**: `@Before`, `@After`, `@BeforeStep`, `@AfterStep`, `@BeforeAll`, and `@AfterAll` (including tag
  filter expressions and order). As in Cucumber, `@After` hooks run whatever `@Before` hooks do, and a scenario
  without steps runs no hooks.
* **Converters & transformers**: `@ParameterType`, `@DataTableType`, `@DocStringType`, `@DefaultParameterTransformer`, `@DefaultDataTableEntryTransformer`, `@DefaultDataTableCellTransformer`, and `@Transpose`.
* **Cucumber types**: `io.cucumber.java.Scenario`, `io.cucumber.datatable.DataTable`, and `io.cucumber.docstring.DocString` step/hook parameters.
* **Standard Gherkin**: all existing `.feature` files run unchanged without adding `# extended: true`.
* **cucumber-spring**: the `@CucumberContextConfiguration` class configures every scenario, as in Cucumber: each
  scenario runs as a Spring test in the context it describes (`@SpringBootTest`, `@AutoConfigureMockMvc`, and so on,
  with Spring's test execution listeners), and glue classes are Spring beans of the scenario: `@Autowired` fields,
  `@Value`, `BeanFactoryAware` and the other `Aware` interfaces, glue injecting glue, and `@ScenarioScope` beans.
* **cucumber-guice**: the class implementing `InjectorSource` gives the injector every scenario's glue comes from, as in
  Cucumber, inside Cucumber's scenario scope: `@ScenarioScoped` glue and objects live for the scenario, unscoped ones
  are made each time they are provided, and the module's singletons are the injector's. Without an `InjectorSource`,
  `@ScenarioScoped` keeps to PickleFlow's scenario.
* **cucumber-jakarta-cdi**: each scenario's glue comes from a CDI SE container of its own, started for the scenario
  and closed when it ends, as in Cucumber: `@ApplicationScoped` beans live for the scenario, glue classes that are no
  beans are added as beans, and a class that is no bean at all is made unmanaged, once for the scenario.
* **State shared through constructors, as with PicoContainer**: glue classes taking the same class in their
  constructors (a `World`, a `TestContext`) share one instance for the scenario, and a new one the next; an
  `AutoCloseable` one is closed when the scenario ends.

For example, the bookstore checkout of the [README](https://github.com/MatheusBeoulve/pickleflow#readme) runs with its Cucumber glue as it is:

```gherkin
Feature: Checking out

  Scenario: Paying for the cart
    When I add 2 copies of "The Hobbit" to my cart
    And I check out
    Then my order of 21.00 is confirmed
```

```java
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CheckoutSteps {

    private final Bookstore store = new Bookstore();

    @When("I add {int} copies of {string} to my cart")
    public void addCopies(int copies, String title) {
        store.addToCart(title, copies);
    }

    @When("I check out")
    public void checkOut() {
        store.checkOut();
    }

    @Then("my order of {bigdecimal} is confirmed")
    public void orderIsConfirmed(BigDecimal total) {
        assertEquals(total, store.lastOrder().total());
    }
}
```

---

## 1. Update build dependencies

> **Pre-release:** PickleFlow isn't published to Maven Central or the Gradle Plugin Portal yet. Until the first alpha, clone the repository and publish `0.1.0-SNAPSHOT` locally first (`git clone https://github.com/MatheusBeoulve/pickleflow.git && cd pickleflow && ./gradlew publishToMavenLocal`). Maven reads `~/.m2/repository` automatically; Gradle projects also need `mavenLocal()` in `settings.gradle.kts` (`pluginManagement` and `dependencyResolutionManagement`).

Keep `io.cucumber:cucumber-java` on your test classpath so your existing annotations compile as before, swap out the Cucumber runner/engine dependencies for PickleFlow, apply the PickleFlow Gradle or Maven plugin, and add `pickleflow-compat-cucumber-runtime` to the indexer classpath.

### Gradle (Kotlin DSL)

**Before**

```kotlin
dependencies {
    testImplementation("io.cucumber:cucumber-java:7.20.1")
    testImplementation("io.cucumber:cucumber-junit-platform-engine:7.20.1")
    testImplementation("org.junit.platform:junit-platform-suite")
}

tasks.test {
    useJUnitPlatform()
}
```

**After**

```kotlin
plugins {
    java
    id("io.github.pickleflow") version "0.1.0-SNAPSHOT"
}

dependencies {
    testImplementation(platform("io.github.pickleflow:pickleflow-bom:0.1.0-SNAPSHOT"))
    testImplementation("io.github.pickleflow:pickleflow-starter-standalone-junit5")
    testImplementation("io.github.pickleflow:pickleflow-compat-cucumber-runtime")
    testImplementation("io.cucumber:cucumber-java:7.20.1")

    pickleflowIndexer(platform("io.github.pickleflow:pickleflow-bom:0.1.0-SNAPSHOT"))
    pickleflowIndexer("io.github.pickleflow:pickleflow-compat-cucumber-runtime")
}

tasks.test {
    useJUnitPlatform {
        includeEngines("pickleflow")
    }
}
```

Using cucumber-spring? Keep `io.cucumber:cucumber-spring` and add `pickleflow-starter-spring-boot-test`, which runs
the `@CucumberContextConfiguration` class; it needs Spring Boot 3.4 or later. Using cucumber-guice? Add
`pickleflow-compat-cucumber-guice`, which runs the `InjectorSource` and brings `io.cucumber:cucumber-guice`. Using
cucumber-picocontainer? Drop it: PickleFlow shares constructor dependencies as it does. Using cucumber-jakarta-cdi?
Replace it and `pickleflow-starter-standalone-junit5` with `pickleflow-starter-cdi-junit5`, keeping your CDI
implementation, such as `org.jboss.weld.se:weld-se-core`, on the test class path. Using Spring Boot without it? Replace `pickleflow-starter-standalone-junit5` with `pickleflow-starter-spring-boot-junit5` (add `pickleflow-starter-spring-boot-test` for `@SpringBootTest`, `@WebMvcTest`, `@DataJpaTest`, and `@DirtiesContext`). Using Micronaut? Replace it with `pickleflow-starter-micronaut-junit5` and add `io.micronaut:micronaut-inject-java` as a `testAnnotationProcessor` (add `pickleflow-starter-micronaut-test` to run scenarios as tests of a `@MicronautTest` class, with its `@MockBean`s and test transactions).

### Maven (`pom.xml`)

**Before**

```xml
<dependencies>
    <dependency>
        <groupId>io.cucumber</groupId>
        <artifactId>cucumber-java</artifactId>
        <version>7.20.1</version>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>io.cucumber</groupId>
        <artifactId>cucumber-junit-platform-engine</artifactId>
        <version>7.20.1</version>
        <scope>test</scope>
    </dependency>
</dependencies>
```

**After**

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.pickleflow</groupId>
            <artifactId>pickleflow-bom</artifactId>
            <version>0.1.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.pickleflow</groupId>
        <artifactId>pickleflow-starter-standalone-junit5</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>io.github.pickleflow</groupId>
        <artifactId>pickleflow-compat-cucumber-runtime</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>io.cucumber</groupId>
        <artifactId>cucumber-java</artifactId>
        <version>7.20.1</version>
        <scope>test</scope>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>io.github.pickleflow</groupId>
            <artifactId>pickleflow-maven-plugin</artifactId>
            <version>0.1.0-SNAPSHOT</version>
            <executions>
                <execution>
                    <goals>
                        <goal>index</goal>
                    </goals>
                </execution>
            </executions>
            <dependencies>
                <dependency>
                    <groupId>io.github.pickleflow</groupId>
                    <artifactId>pickleflow-compat-cucumber-runtime</artifactId>
                    <version>0.1.0-SNAPSHOT</version>
                </dependency>
            </dependencies>
        </plugin>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-surefire-plugin</artifactId>
            <version>3.5.2</version>
        </plugin>
    </plugins>
</build>
```

---

## 2. Remove legacy runner boilerplate

Delete `@Suite` / `@SelectClasspathResource` JUnit 5 suite classes or JUnit 4 `@RunWith(Cucumber.class)` runner classes.

PickleFlow's Jandex+ASM indexer emits an `ExecutableSpecification` bytecode class registered via `META-INF/services`, and the `pickleflow` JUnit Platform `TestEngine` discovers and runs your `.feature` files automatically when you run `./gradlew test` or `mvn test`.

---

## 3. Configure `pickleflow.properties` (optional)

Add `src/test/resources/pickleflow.properties` to enable JUnit XML reporting or filter scenarios by tag query:

```properties
pickleflow.reporting.junit-xml.enabled=true
pickleflow.reporting.junit-xml.output-dir=build/test-results/pickleflow
```

### Cucumber's JSON report

Tools that read Cucumber's `cucumber.json` (HTML report generators, CI plugins, test management tools) keep working:
name the file and PickleFlow writes it when the run completes, in place of Cucumber's `json:` plugin.

```properties
pickleflow.reporting.cucumber-json.file=build/reports/cucumber.json
```

It is written from the run's events, with the ids, outline rows and timestamps Cucumber 7 and 8 write (and erased
parameter types in `match.location`, as Cucumber 8 writes, such as `java.util.List` rather than
`java.util.List<java.lang.String>`): keywords in the
feature file's language, descriptions, doc strings and data tables, tag places, the definition each step matched
(`match`), a step no definition matches as `undefined`, and each `@Before`, `@After`, `@BeforeStep` and `@AfterStep`
hook with its own result, time and what it attached or logged. Cucumber runs a scenario's `@After` hooks whatever its
`@Before` hooks do, and so does PickleFlow: an after hook wraps the scenario's before hooks. Hooks of one `order` run in
an order Cucumber leaves to reflection, and PickleFlow in the order it found them; give them orders of their own to
fix it. CI runs one suite on Cucumber and on PickleFlow and compares the two reports, holding the differences to
[the list of known ones](https://github.com/MatheusBeoulve/pickleflow/blob/main/jvm/integration-tests/cucumber-parity/src/test/resources/known-differences.txt).

---

## 4. Adopt Extended Gherkin incrementally

Once your suite passes on PickleFlow, you can adopt Extended Gherkin features one file or one step class at a time:

1. Opt into `# extended: true` at the top of individual `.feature` files to unlock typed `@Meta` tag attributes, nested tag objects and arrays, and DocString content types.
2. Model critical tags (such as the bookstore's `@Owner(team = "payments")` and `@Retry(maxAttempts = 3)`, or `@Jira`) as Java `@Meta` annotations so `javac` and the IntelliJ plugins validate tag names, types, targets, and required tags before tests even run.
3. Gradually migrate step classes from `io.cucumber.java.*` to `io.github.pickleflow.glue.annotation.api.*` (`@Given`, `@When`, `@Then`, `@Before`, `@After`, `@ParameterType`) and drop `cucumber-java` when ready.

---

## Known limits

* **Cucumber Expressions with optional text or alternatives** (`I add {int} book(s) to my cart`, `(paperback|hardcover)`) are rejected at
  compile time with an explicit message. PickleFlow step expressions have no optional text or alternatives; use an
  anchored regular expression (`^...$`) for those steps. Slash-delimited regular expressions (`/.../`) are accepted.
* **Default transformer signatures**: the two-parameter `(Object|String, Type)` and
  `(Object|Map<String, String>, Type)` forms of `@DefaultParameterTransformer`,
  `@DefaultDataTableEntryTransformer`, and `@DefaultDataTableCellTransformer` are supported, and the three annotations
  may be on separate methods or on one method. The three-argument entry transformer overload that also takes a
  `TableCellByTypeTransformer`, plus the `headersToProperties` and `replaceWithEmptyString` attributes, are not
  supported yet.
* **DataTable cell `@DataTableType` methods** (`String -> T`) convert the table's cells to `List<T>`; other table shapes
  use entry/row converters or a default cell transformer. A `@DataTableType` method may take Cucumber's `DataTable`, a
  `Map<String, String>` entry, a `List<String>` row, or a `String` cell. The built-in `List<Map<String, String>>`,
  `List<List<String>>`, `List<String>` and `Map<String, String>` step arguments are converted directly.
* **Regular-expression capture typing**: regex captures convert through a `@ParameterType` whose regexp equals the
  capture group, or through a default parameter transformer.
* **cucumber-spring**: scenarios run in parallel unless PickleFlow is told otherwise, so beans shared by scenarios,
  such as a database or a singleton holding state, must keep each scenario's data apart, as under Cucumber's parallel
  execution. Class-level `@Transactional` on the `@CucumberContextConfiguration` class opens a test transaction per
  scenario, rolled back when it ends, as on a JUnit test class; under Cucumber it does nothing, so remove it if your
  scenarios rely on what they commit. Glue classes are made by PickleFlow with a bean's life, not registered in the
  context: `@Autowired`, `@Value` and the post processors apply, but the context cannot look one up, and a `@Lookup`
  method on one is not overridden, so it runs its own body. Take an `ObjectProvider` instead, or mark the class
  `@Component`: a glue class carrying it, which Cucumber refuses, runs as the Spring bean the context holds when its
  component scan finds it, `@Lookup` methods included. With `@SpringScenarios` in place of
  `@CucumberContextConfiguration`, a `@Lookup` method on glue that is no bean is an error of the build.
* **cucumber-guice**: the `guice.injector-source` property, deprecated in Cucumber, is not read: implement
  `InjectorSource` in a glue class. An injector serves one scenario at a time, as under Cucumber it serves one
  thread's: scenarios running together each have their own, so its singletons are shared by the scenarios it serves
  one after another. Without an `InjectorSource`, a glue class carrying no scope lives for the scenario instead of
  being made for each step.
* **cucumber-jakarta-cdi**: CDI reads a bean archive from the class path entry holding `META-INF/beans.xml`, and
  Gradle puts test resources apart from test classes: give the classes the resources' place, as Maven does, with
  `sourceSets.test { output.setResourcesDir(java.classesDirectory) }`. Scenarios running together run containers
  together; with Weld, each container is given a name of its own. `cucumber-cdi2` and `cucumber-openejb` (and their
  Jakarta versions) are not supported.
* **cucumber-picocontainer**: PicoContainer's lifecycle (`Startable`, `Disposable`) and `@CucumberPicoProvider` are
  not called: implement `AutoCloseable` for what a scenario must release.
* `io.cucumber.java.Scenario` hooks expose the scenario status (`getStatus()`, `isFailed()`): `@Before` sees
  `UNDEFINED`, and `@After` sees the real outcome. What `attach(...)` and `log(...)` give reaches PickleFlow's reports
  as the scenario's attachments and logs.
* **Cucumber's `PendingException`**, or any exception Cucumber holds pending, leaves a step or hook pending, as in
  Cucumber, and is reported as thrown. An assumption that does not hold skips the scenario, as in Cucumber: JUnit's
  (`TestAbortedException`, JUnit 4's `AssumptionViolatedException`) with the JUnit runner, TestNG's `SkipException`
  with the TestNG runner.
