# Migrating from Cucumber-JVM

Move an existing `cucumber-java` test suite onto PickleFlow's JUnit Platform engine in about five minutes—without rewriting step definitions, hooks, or `.feature` files.

The `pickleflow-processor-cucumber` module bridges `io.cucumber.java` annotations and parameter/table types directly into PickleFlow's compile-time index and runtime.

---

## What works out of the box

* **Step definitions**: `@Given`, `@When`, `@Then`, `@And`, `@But`, and localized annotations marked with `@StepDefinitionAnnotation` / `@StepDefinitionAnnotations`.
* **Lifecycle hooks**: `@Before`, `@After`, `@BeforeAll`, and `@AfterAll` (including tag filter expressions and order).
* **Converters & transformers**: `@ParameterType`, `@DataTableType`, `@DocStringType`, `@DefaultParameterTransformer`, `@DefaultDataTableEntryTransformer`, `@DefaultDataTableCellTransformer`, and `@Transpose`.
* **Cucumber types**: `io.cucumber.java.Scenario`, `io.cucumber.datatable.DataTable`, and `io.cucumber.docstring.DocString` step/hook parameters.
* **Standard Gherkin**: all existing `.feature` files run unchanged without adding `# extended: true`.

---

## 1. Update build dependencies

Keep `io.cucumber:cucumber-java` on your test classpath so your existing annotations compile as before, swap out the Cucumber runner/engine dependencies for PickleFlow, and add `pickleflow-processor` + `pickleflow-processor-cucumber` as annotation processors.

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
dependencies {
    testImplementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:0.1.0-SNAPSHOT"))
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-starter-standalone")
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-processor-cucumber")
    testImplementation("io.cucumber:cucumber-java:7.20.1")

    testAnnotationProcessor(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:0.1.0-SNAPSHOT"))
    testAnnotationProcessor("io.github.matheusbeoulve.pickleflow:pickleflow-processor")
    testAnnotationProcessor("io.github.matheusbeoulve.pickleflow:pickleflow-processor-cucumber")
}

tasks.test {
    useJUnitPlatform {
        includeEngines("pickleflow")
    }
}
```

Using Spring Boot? Replace `pickleflow-starter-standalone` with `pickleflow-starter-spring-boot`.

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
            <groupId>io.github.matheusbeoulve.pickleflow</groupId>
            <artifactId>pickleflow-bom</artifactId>
            <version>0.1.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.matheusbeoulve.pickleflow</groupId>
        <artifactId>pickleflow-starter-standalone</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>io.github.matheusbeoulve.pickleflow</groupId>
        <artifactId>pickleflow-processor-cucumber</artifactId>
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
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-compiler-plugin</artifactId>
            <version>3.13.0</version>
            <configuration>
                <annotationProcessorPaths>
                    <path>
                        <groupId>io.github.matheusbeoulve.pickleflow</groupId>
                        <artifactId>pickleflow-processor</artifactId>
                        <version>0.1.0-SNAPSHOT</version>
                    </path>
                    <path>
                        <groupId>io.github.matheusbeoulve.pickleflow</groupId>
                        <artifactId>pickleflow-processor-cucumber</artifactId>
                        <version>0.1.0-SNAPSHOT</version>
                    </path>
                </annotationProcessorPaths>
            </configuration>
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

PickleFlow's annotation processor compiles an `ExecutableSpecification` registered via `META-INF/services`, and the `pickleflow` JUnit Platform `TestEngine` discovers and runs your `.feature` files automatically when you run `./gradlew test` or `mvn test`.

---

## 3. Configure `junit-platform.properties` (optional)

Add `src/test/resources/junit-platform.properties` to enable JUnit XML reporting or filter scenarios by tag query:

```properties
pickleflow.reporting.junit-xml.enabled=true
pickleflow.reporting.junit-xml.output-dir=build/test-results/pickleflow
```

---

## 4. Adopt Extended Gherkin incrementally

Once your suite passes on PickleFlow, you can adopt Extended Gherkin features one file or one step class at a time:

1. Opt into `# extended: true` at the top of individual `.feature` files to unlock typed `@Meta` tag attributes, placeholders (`${config.key:default}`), and runtime expressions (`#{#scenario.name}`).
2. Model critical tags (such as `@Owner`, `@Retry`, or `@Jira`) as Java `@Meta` annotations so `javac` and the IntelliJ plugins validate tag names, types, targets, and required tags before tests even run.
3. Gradually migrate step classes from `io.cucumber.java.*` to `io.pickleflow.glue.annotation.api.*` (`@Given`, `@When`, `@Then`, `@Before`, `@After`, `@ParameterType`) and drop `cucumber-java` when ready.
