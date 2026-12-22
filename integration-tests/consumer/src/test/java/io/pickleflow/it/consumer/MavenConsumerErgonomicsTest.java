package io.pickleflow.it.consumer;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class MavenConsumerErgonomicsTest {

    @Test
    void runsStandaloneProjectFromScratchWithMaven(@TempDir Path projectDir)
            throws IOException, InterruptedException {
        Assumptions.assumeTrue(isMavenAvailable(), "Maven (mvn) is not installed on PATH");

        String repoPath = System.getProperty("pickleflow.consumer.repo");
        String version = System.getProperty("pickleflow.version");
        String repoUri = Path.of(repoPath).toUri().toString();

        writeFile(projectDir.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                    <modelVersion>4.0.0</modelVersion>

                    <groupId>com.example</groupId>
                    <artifactId>consumer-maven-standalone</artifactId>
                    <version>1.0.0-SNAPSHOT</version>

                    <properties>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                        <maven.compiler.release>21</maven.compiler.release>
                    </properties>

                    <repositories>
                        <repository>
                            <id>pickleflow-consumer</id>
                            <url>%s</url>
                            <snapshots>
                                <enabled>true</enabled>
                            </snapshots>
                        </repository>
                    </repositories>

                    <pluginRepositories>
                        <pluginRepository>
                            <id>pickleflow-consumer</id>
                            <url>%s</url>
                            <snapshots>
                                <enabled>true</enabled>
                            </snapshots>
                        </pluginRepository>
                    </pluginRepositories>

                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>io.github.matheusbeoulve.pickleflow</groupId>
                                <artifactId>pickleflow-bom</artifactId>
                                <version>%s</version>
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
                    </dependencies>

                    <build>
                        <plugins>
                            <plugin>
                                <groupId>io.github.matheusbeoulve.pickleflow</groupId>
                                <artifactId>pickleflow-maven-plugin</artifactId>
                                <version>%s</version>
                                <executions>
                                    <execution>
                                        <goals>
                                            <goal>index</goal>
                                        </goals>
                                    </execution>
                                </executions>
                            </plugin>
                            <plugin>
                                <groupId>org.apache.maven.plugins</groupId>
                                <artifactId>maven-surefire-plugin</artifactId>
                                <version>3.5.2</version>
                            </plugin>
                        </plugins>
                    </build>
                </project>
                """.formatted(repoUri, repoUri, version, version));

        writeFile(projectDir.resolve("src/test/resources/junit-platform.properties"), """
                pickleflow.reporting.junit-xml.enabled=true
                """);

        writeFile(projectDir.resolve("src/test/resources/features/greeting.feature"), """
                # extended: true
                Feature: Maven Consumer Greeting

                  Scenario: Greets a user from Maven
                    Given the greeting prefix is "Hello"
                    Then the greeting is "Hello"
                """);

        writeFile(projectDir.resolve("src/test/java/com/example/MavenGreetingSteps.java"), """
                package com.example;

                import io.pickleflow.glue.annotation.api.Given;
                import io.pickleflow.glue.annotation.api.Then;

                public class MavenGreetingSteps {

                    private String prefix = "";

                    @Given("the greeting prefix is {string}")
                    public void theGreetingPrefixIs(String prefix) {
                        this.prefix = prefix;
                    }

                    @Then("the greeting is {string}")
                    public void theGreetingIs(String expected) {
                        if (!expected.equals(prefix)) {
                            throw new AssertionError("Expected '" + expected + "' but got '" + prefix + "'");
                        }
                    }
                }
                """);

        Path m2Cache = projectDir.resolve("m2-cache");
        Process process = new ProcessBuilder("mvn", "--batch-mode", "-Dmaven.repo.local=" + m2Cache, "test")
                .directory(projectDir.toFile())
                .redirectErrorStream(true)
                .start();

        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean finished = process.waitFor(5, TimeUnit.MINUTES);
        assertThat(finished).as("Maven test timed out:\n%s", output).isTrue();
        assertThat(process.exitValue()).as("Maven build failed:\n%s", output).isZero();

        Path surefireDir = projectDir.resolve("target/surefire-reports");
        assertThat(Files.isDirectory(surefireDir)).as("Expected surefire reports directory:\n%s", output).isTrue();
        StringBuilder surefireXml = new StringBuilder();
        try (Stream<Path> files = Files.list(surefireDir)) {
            List<Path> xmlFiles = files
                    .filter(p -> p.getFileName().toString().endsWith(".xml"))
                    .sorted()
                    .toList();
            assertThat(xmlFiles).as("Expected surefire XML reports:\n%s", output).isNotEmpty();
            for (Path xmlFile : xmlFiles) {
                surefireXml.append(Files.readString(xmlFile, StandardCharsets.UTF_8));
            }
        }
        assertThat(surefireXml.toString())
                .contains("Greets a user from Maven")
                .contains("failures=\"0\"")
                .contains("errors=\"0\"");
    }

    private static boolean isMavenAvailable() {
        try {
            Process process = new ProcessBuilder("mvn", "--version")
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().readAllBytes();
            return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    private static void writeFile(Path path, String content) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }
}
