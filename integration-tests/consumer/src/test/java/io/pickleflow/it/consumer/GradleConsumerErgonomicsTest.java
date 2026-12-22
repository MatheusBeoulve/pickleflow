package io.pickleflow.it.consumer;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.BuildTask;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class GradleConsumerErgonomicsTest {

    @Test
    void runsStandaloneProjectFromScratchWithoutBuildWorkarounds(@TempDir Path projectDir) throws IOException {
        writeFile(projectDir.resolve("settings.gradle.kts"), settingsGradleKts("consumer-standalone"));

        writeFile(projectDir.resolve("build.gradle.kts"), buildGradleKts("pickleflow-starter-standalone"));

        writeFile(projectDir.resolve("src/test/resources/junit-platform.properties"), """
                pickleflow.reporting.junit-xml.enabled=true
                """);

        writeFile(projectDir.resolve("src/test/resources/features/greeting.feature"), """
                # extended: true
                Feature: Consumer Greeting

                  Scenario: Greets a user
                    Given the greeting prefix is "Hello"
                    When I greet "World" for "Greets a user"
                    Then the greeting is "Hello, World!"
                """);

        writeFile(projectDir.resolve("src/test/java/com/example/GreetingState.java"), """
                package com.example;

                public class GreetingState {

                    private String prefix = "";
                    private String greeting = "";

                    public String getPrefix() {
                        return prefix;
                    }

                    public void setPrefix(String prefix) {
                        this.prefix = prefix;
                    }

                    public String getGreeting() {
                        return greeting;
                    }

                    public void setGreeting(String greeting) {
                        this.greeting = greeting;
                    }
                }
                """);

        writeFile(projectDir.resolve("src/test/java/com/example/GreetingSteps.java"), """
                package com.example;

                import io.pickleflow.glue.annotation.api.Given;
                import io.pickleflow.glue.annotation.api.Then;
                import io.pickleflow.glue.annotation.api.When;

                public class GreetingSteps {

                    private final GreetingState state;

                    public GreetingSteps(GreetingState state) {
                        this.state = state;
                    }

                    @Given("the greeting prefix is {string}")
                    public void theGreetingPrefixIs(String prefix) {
                        state.setPrefix(prefix);
                    }

                    @When("I greet {string} for {string}")
                    public void iGreetFor(String name, String scenarioName) {
                        if (!"Greets a user".equals(scenarioName)) {
                            throw new AssertionError("Unexpected scenario name: " + scenarioName);
                        }
                        state.setGreeting(state.getPrefix() + ", " + name + "!");
                    }

                    @Then("the greeting is {string}")
                    public void theGreetingIs(String expected) {
                        if (!expected.equals(state.getGreeting())) {
                            throw new AssertionError("Expected '" + expected + "' but got '" + state.getGreeting() + "'");
                        }
                    }
                }
                """);

        BuildResult successResult = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withArguments("test", "--stacktrace")
                .build();

        BuildTask testTask = successResult.task(":test");
        assertThat(testTask).isNotNull();
        assertThat(testTask.getOutcome()).isEqualTo(TaskOutcome.SUCCESS);

        String testXml = readGradleTestResults(projectDir.resolve("build/test-results/test"));
        assertThat(testXml)
                .contains("Greets a user")
                .contains("failures=\"0\"")
                .contains("errors=\"0\"");

        Path pickleflowXml = projectDir.resolve("build/test-results/pickleflow/TEST-pickleflow.xml");
        assertThat(Files.isRegularFile(pickleflowXml)).isTrue();
        assertThat(Files.readString(pickleflowXml, StandardCharsets.UTF_8))
                .contains("Greets a user")
                .contains("failures=\"0\"");

        writeFile(projectDir.resolve("src/test/resources/features/greeting.feature"), """
                # extended: true
                Feature: Consumer Greeting

                  Scenario: Greets a user
                    Given the greeting prefix is "Hello"
                    When I greet "World" for "Greets a user"
                    Then the greeting is "Goodbye, World!"
                """);

        BuildResult failureResult = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withArguments("test", "--stacktrace")
                .buildAndFail();

        BuildTask failedTestTask = failureResult.task(":test");
        assertThat(failedTestTask).isNotNull();
        assertThat(failedTestTask.getOutcome()).isEqualTo(TaskOutcome.FAILED);
    }

    @Test
    void runsSpringBootProjectFromScratchWithoutBuildWorkarounds(@TempDir Path projectDir) throws IOException {
        writeFile(projectDir.resolve("settings.gradle.kts"), settingsGradleKts("consumer-spring-boot"));

        writeFile(projectDir.resolve("build.gradle.kts"), buildGradleKts("pickleflow-starter-spring-boot"));

        writeFile(projectDir.resolve("src/test/resources/application.properties"), """
                greeting.prefix=Hola
                """);

        writeFile(projectDir.resolve("src/test/resources/junit-platform.properties"), """
                pickleflow.spring.classes=com.example.DemoApp
                pickleflow.reporting.junit-xml.enabled=true
                """);

        writeFile(projectDir.resolve("src/test/resources/features/shop.feature"), """
                # extended: true
                Feature: Spring Consumer Shop

                  Scenario: Calculates greeting via Spring bean
                    Given the greeting service formats "PickleFlow" for "Spring Consumer Shop"
                    Then the formatted greeting is "Hola, PickleFlow!"
                """);

        writeFile(projectDir.resolve("src/test/java/com/example/DemoApp.java"), """
                package com.example;

                import org.springframework.boot.autoconfigure.SpringBootApplication;

                @SpringBootApplication
                public class DemoApp {
                }
                """);

        writeFile(projectDir.resolve("src/test/java/com/example/GreetingService.java"), """
                package com.example;

                import org.springframework.beans.factory.annotation.Value;
                import org.springframework.stereotype.Service;

                @Service
                public class GreetingService {

                    private final String prefix;

                    public GreetingService(@Value("${greeting.prefix}") String prefix) {
                        this.prefix = prefix;
                    }

                    public String format(String target) {
                        return prefix + ", " + target + "!";
                    }
                }
                """);

        writeFile(projectDir.resolve("src/test/java/com/example/ShopSteps.java"), """
                package com.example;

                import io.pickleflow.glue.annotation.api.Given;
                import io.pickleflow.glue.annotation.api.Then;

                public class ShopSteps {

                    private final GreetingService service;
                    private String lastGreeting = "";

                    public ShopSteps(GreetingService service) {
                        this.service = service;
                    }

                    @Given("the greeting service formats {string} for {string}")
                    public void formatGreeting(String target, String featureName) {
                        if (!"Spring Consumer Shop".equals(featureName)) {
                            throw new AssertionError("Unexpected feature name: " + featureName);
                        }
                        this.lastGreeting = service.format(target);
                    }

                    @Then("the formatted greeting is {string}")
                    public void verifyGreeting(String expected) {
                        if (!expected.equals(lastGreeting)) {
                            throw new AssertionError("Expected '" + expected + "' but got '" + lastGreeting + "'");
                        }
                    }
                }
                """);

        BuildResult result = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withArguments("test", "--stacktrace")
                .build();

        BuildTask testTask = result.task(":test");
        assertThat(testTask).isNotNull();
        assertThat(testTask.getOutcome()).isEqualTo(TaskOutcome.SUCCESS);

        String testXml = readGradleTestResults(projectDir.resolve("build/test-results/test"));
        assertThat(testXml)
                .contains("Calculates greeting via Spring bean")
                .contains("failures=\"0\"")
                .contains("errors=\"0\"");

        Path pickleflowXml = projectDir.resolve("build/test-results/pickleflow/TEST-pickleflow.xml");
        assertThat(Files.isRegularFile(pickleflowXml)).isTrue();
        assertThat(Files.readString(pickleflowXml, StandardCharsets.UTF_8))
                .contains("Calculates greeting via Spring bean")
                .contains("failures=\"0\"");
    }

    private static String settingsGradleKts(String rootProjectName) {
        String repoPath = System.getProperty("pickleflow.consumer.repo");
        String repoUri = Path.of(repoPath).toUri().toString();
        return """
                pluginManagement {
                    repositories {
                        maven {
                            url = uri("%s")
                        }
                        gradlePluginPortal()
                        mavenCentral()
                    }
                }

                rootProject.name = "%s"
                """.formatted(repoUri, rootProjectName);
    }

    private static String buildGradleKts(String starterArtifact) {
        String repoPath = System.getProperty("pickleflow.consumer.repo");
        String version = System.getProperty("pickleflow.version");
        String repoUri = Path.of(repoPath).toUri().toString();
        return """
                plugins {
                    java
                    id("io.github.matheusbeoulve.pickleflow") version "%s"
                }

                java {
                    toolchain {
                        languageVersion.set(JavaLanguageVersion.of(21))
                    }
                }

                repositories {
                    maven {
                        url = uri("%s")
                    }
                    mavenCentral()
                }

                dependencies {
                    testImplementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:%s"))
                    testImplementation("io.github.matheusbeoulve.pickleflow:%s")
                    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
                }

                tasks.test {
                    useJUnitPlatform()
                }
                """.formatted(version, repoUri, version, starterArtifact);
    }

    private static String readGradleTestResults(Path resultsDir) throws IOException {
        assertThat(Files.isDirectory(resultsDir)).isTrue();
        StringBuilder combined = new StringBuilder();
        try (Stream<Path> files = Files.list(resultsDir)) {
            List<Path> xmlFiles = files
                    .filter(p -> p.getFileName().toString().endsWith(".xml"))
                    .sorted()
                    .toList();
            assertThat(xmlFiles).isNotEmpty();
            for (Path xmlFile : xmlFiles) {
                combined.append(Files.readString(xmlFile, StandardCharsets.UTF_8));
            }
        }
        return combined.toString();
    }

    private static void writeFile(Path path, String content) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    @Test
    void rootPublishedProjectsAndBomIncludeInterchangeRequiredByCli() throws IOException {
        Path repoRoot = Path.of("").toAbsolutePath().normalize();
        while (repoRoot != null && !Files.isRegularFile(repoRoot.resolve("settings.gradle.kts"))) {
            repoRoot = repoRoot.getParent();
        }
        assertThat(repoRoot).isNotNull();
        String rootBuild = Files.readString(repoRoot.resolve("build.gradle.kts"), StandardCharsets.UTF_8);
        String bomBuild = Files.readString(repoRoot.resolve("bom/build.gradle.kts"), StandardCharsets.UTF_8);

        assertThat(rootBuild).contains("\":pickleflow-interchange\"");
        assertThat(bomBuild).contains("project(\":pickleflow-interchange\")");
    }
}
