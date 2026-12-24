package io.github.pickleflow.indexer;

import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the indexer behaves in the layouts Gradle and Maven give it: where the features are, what a library ships,
 * what a second run leaves behind, and what it says about class path entries it cannot read.
 */
class IndexerBuildLayoutTest {

    private static final String CATALOG_STEPS = """
            package bookstore;

            import io.github.pickleflow.glue.annotation.api.Given;
            import io.github.pickleflow.glue.annotation.api.Then;
            import io.github.pickleflow.indexer.IndexerCalls;

            public class CatalogSteps {

                @Given("the catalog lists {string}")
                public void catalogLists(String title) {
                    IndexerCalls.add("listed " + title);
                }

                @Then("a reader can find {string}")
                public void readerFinds(String title) {
                    IndexerCalls.add("found " + title);
                }
            }
            """;

    private static final String BROWSE_FEATURE = """
            Feature: Browse the catalog

              Scenario: A listed book can be found
                Given the catalog lists "Dune"
                Then a reader can find "Dune"
            """;

    @TempDir
    Path dir;

    @AfterEach
    void clear() {
        IndexerCalls.take();
    }

    @Test
    void featuresAmongTheResourcesGiveTheSameSpecificationInEveryCheckout() throws Exception {
        Checkout alice = new Checkout(dir.resolve("home/alice/bookstore"));
        Checkout agent = new Checkout(dir.resolve("ci/agent-7/work/bookstore"));

        PickleFlowIndexer.Result fromAlice = alice.index();
        PickleFlowIndexer.Result fromAgent = agent.index();

        assertThat(fromAlice.errors()).isEmpty();
        assertThat(fromAgent.errors()).isEmpty();
        assertThat(fromAlice.specificationClass()).isNotNull().isEqualTo(fromAgent.specificationClass());
        byte[] aliceSpec = alice.specificationBytes(fromAlice);
        assertThat(aliceSpec).isEqualTo(agent.specificationBytes(fromAgent));
        assertThat(new String(aliceSpec, StandardCharsets.ISO_8859_1))
                .contains("features/catalog/browse.feature")
                .doesNotContain("alice")
                .doesNotContain(dir.toString());

        // A build cache would hand Alice's output to the agent: it reads the agent's own copy of the features.
        try (URLClassLoader loader = loader(alice.output, agent.classes, agent.resources)) {
            Result run = IndexerTestHarness.run(loader, new ArrayList<>());
            assertThat(run.status()).isEqualTo(Status.PASSED);
        }
        assertThat(IndexerCalls.take()).containsExactly("listed Dune", "found Dune");
    }

    @Test
    void anExplicitFeatureDirectoryIsReadFromWhereItIs() throws Exception {
        Checkout checkout = new Checkout(dir.resolve("bookstore"));
        Path specs = dir.resolve("bookstore/specs");
        write(specs.resolve("catalog/browse.feature"), BROWSE_FEATURE);

        PickleFlowIndexer.Result result = PickleFlowIndexer.run(PickleFlowIndexer.Options.of("bookstore",
                List.of(checkout.classes), checkout.output, IndexerTestHarness.testClasspath(), List.of(specs)));

        assertThat(result.errors()).isEmpty();
        assertThat(new String(checkout.specificationBytes(result), StandardCharsets.ISO_8859_1))
                .contains(specs.toUri().toString());
    }

    @Test
    void aRunRemovesWhatTheLastRunGeneratedButNoLongerDoes() throws Exception {
        // Maven writes the generated files into target/test-classes, next to the tests and the copied resources.
        Path project = dir.resolve("bookstore");
        Path testClasses = project.resolve("target/test-classes");
        Path sourceResources = project.resolve("src/test/resources");
        new IndexerTestHarness(project.resolve("compile"))
                .source("bookstore.CatalogSteps", CATALOG_STEPS)
                .compile();
        copyTree(project.resolve("compile/classes"), testClasses);
        write(sourceResources.resolve("features/catalog/browse.feature"), BROWSE_FEATURE);
        write(testClasses.resolve("features/catalog/browse.feature"), BROWSE_FEATURE);
        PickleFlowIndexer.Options maven = new PickleFlowIndexer.Options("com.example:bookstore",
                List.of(testClasses), testClasses, IndexerTestHarness.testClasspath(), List.of(), List.of(), true,
                List.of(), List.of(), List.of(sourceResources), false);
        Path services = testClasses.resolve(PickleFlowIndexer.SERVICES);
        Path bridge = testClasses.resolve("bookstore/CatalogSteps__PickleFlow.class");

        PickleFlowIndexer.Result first = PickleFlowIndexer.run(maven);
        assertThat(first.errors()).isEmpty();
        Path specification = testClasses.resolve(first.specificationClass().replace('.', '/') + ".class");
        assertThat(services).content().contains(first.specificationClass());
        assertThat(specification).isRegularFile();
        assertThat(bridge).isRegularFile();

        // The team deletes the last feature and runs `mvn test` again without `clean`.
        Files.delete(sourceResources.resolve("features/catalog/browse.feature"));
        Files.delete(testClasses.resolve("features/catalog/browse.feature"));
        PickleFlowIndexer.Result second = PickleFlowIndexer.run(maven);

        assertThat(second.errors()).isEmpty();
        assertThat(second.specificationClass()).isNull();
        assertThat(services).doesNotExist();
        assertThat(specification).doesNotExist();
        assertThat(testClasses.resolve("pickleflow")).as("the directories the specification was in").doesNotExist();
        assertThat(testClasses.resolve("META-INF/services")).doesNotExist();
        assertThat(bridge).isRegularFile();
        assertThat(testClasses.resolve("bookstore/CatalogSteps.class")).isRegularFile();

        // Then deletes the glue too: its bridge goes with it.
        Files.delete(testClasses.resolve("bookstore/CatalogSteps.class"));
        PickleFlowIndexer.Result third = PickleFlowIndexer.run(maven);

        assertThat(third.errors()).isEmpty();
        assertThat(bridge).doesNotExist();
        assertThat(testClasses.resolve(PickleFlowIndexer.JANDEX_INDEX)).isRegularFile();
    }

    @Test
    void aLibraryShipsItsGlueButNoSpecificationEvenWithExampleFeatures() throws Exception {
        IndexerTestHarness library = new IndexerTestHarness(dir.resolve("bookstore-steps"))
                .source("bookstore.CatalogSteps", CATALOG_STEPS.replace("public class CatalogSteps",
                        "@io.github.pickleflow.glue.annotation.api.Glue(visibility = "
                                + "io.github.pickleflow.glue.annotation.api.Glue.Visibility.LIBRARY)\npublic class CatalogSteps"))
                .compile();
        Path mainResources = dir.resolve("bookstore-steps/src/main/resources");
        write(mainResources.resolve("features/examples/browse.feature"), BROWSE_FEATURE);
        Path output = dir.resolve("bookstore-steps/indexed");

        PickleFlowIndexer.Result result = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                        "com.example:bookstore-steps:lib", List.of(library.classesDir()), output,
                        IndexerTestHarness.testClasspath(), List.of())
                .withResourceDirs(List.of(mainResources))
                .asLibrary());

        assertThat(result.errors()).isEmpty();
        assertThat(result.specificationClass()).isNull();
        assertThat(output.resolve(PickleFlowIndexer.SERVICES)).doesNotExist();
        assertThat(output.resolve("pickleflow/specification")).doesNotExist();
        assertThat(output.resolve(PickleFlowIndexer.JANDEX_INDEX)).isRegularFile();
        assertThat(output.resolve(PickleFlowIndexer.PROJECT_MARKER)).content()
                .isEqualToIgnoringNewLines("com.example:bookstore-steps:lib");
        assertThat(output.resolve("bookstore/CatalogSteps__PickleFlow.class")).isRegularFile();
        assertThat(output.resolve(PickleFlowIndexer.VOCABULARY)).content().contains("the catalog lists {string}");
    }

    @Test
    void aPickleFlowLibraryWhoseIndexCannotBeReadFailsTheBuild() throws Exception {
        Path library = jar(dir.resolve("libs/bookstore-steps-2.0.jar"), Map.of(
                PickleFlowIndexer.JANDEX_INDEX, indexFromTheFuture(),
                PickleFlowIndexer.PROJECT_MARKER, "com.example:bookstore-steps:lib\n".getBytes(StandardCharsets.UTF_8)));
        Checkout checkout = new Checkout(dir.resolve("bookstore"));

        PickleFlowIndexer.Result result = checkout.index(library);

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString()
                .contains("bookstore-steps-2.0.jar")
                .contains("Its glue is missing from this build")
                .contains("rebuild the library");
        assertThat(checkout.output.resolve(PickleFlowIndexer.DIAGNOSTICS)).content()
                .contains("jvm/LIBRARY_INDEX_UNREADABLE");
    }

    @Test
    void anotherJarWhoseIndexCannotBeReadIsAWarning() throws Exception {
        Path other = jar(dir.resolve("libs/persistence-1.0.jar"), Map.of(
                PickleFlowIndexer.JANDEX_INDEX, indexFromTheFuture()));
        Checkout checkout = new Checkout(dir.resolve("bookstore"));

        PickleFlowIndexer.Result result = checkout.index(other);

        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).singleElement().asString()
                .contains("persistence-1.0.jar")
                .contains("left out of the index");
        assertThat(checkout.output.resolve(PickleFlowIndexer.DIAGNOSTICS)).content()
                .contains("jvm/CLASSPATH_ENTRY_UNREADABLE");
    }

    @Test
    void tagsPoliciesAndConfigurersDeclaredInTheMainClassesApplyToTheTests() throws Exception {
        // An acceptance-test module keeps its tags and support code in src/main and its glue in src/test. Its main
        // classes are not indexed as a library, so the build indexes them with the tests.
        IndexerTestHarness main = new IndexerTestHarness(dir.resolve("main"))
                .source("bookstore.support.NeedsSearch", """
                        package bookstore.support;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                        import io.github.pickleflow.glue.annotation.api.PolicyBy;
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;

                        /** A scenario searching the catalog: the index is warmed first, and may still be slow. */
                        @Meta(targets = MetaTarget.SCENARIO)
                        @ConfiguredBy(WarmSearchIndex.class)
                        @PolicyBy(RetryWhileWarming.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface NeedsSearch {}
                        """)
                .source("bookstore.support.WarmSearchIndex", """
                        package bookstore.support;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.ConfigurationScope;
                        import io.github.pickleflow.platform.api.Configurer;

                        public final class WarmSearchIndex implements Configurer {

                            @Override
                            public void configure(ConfigurationScope scope) {
                                IndexerCalls.add("warmed the search index for " + scope.node().descriptor().name());
                            }
                        }
                        """)
                .source("bookstore.support.RetryWhileWarming", """
                        package bookstore.support;

                        import io.github.pickleflow.indexer.IndexerCalls;
                        import io.github.pickleflow.platform.api.Execution;
                        import io.github.pickleflow.platform.api.Middleware;

                        public final class RetryWhileWarming implements Middleware {

                            public RetryWhileWarming(NeedsSearch tag) {
                            }

                            @Override
                            public void execute(Execution scenario) throws Throwable {
                                try {
                                    scenario.proceed();
                                } catch (AssertionError stillWarming) {
                                    IndexerCalls.add("retried: " + stillWarming.getMessage());
                                    scenario.proceed();
                                }
                            }
                        }
                        """)
                .compile();
        IndexerTestHarness tests = new IndexerTestHarness(dir.resolve("test"))
                .dependsOn(main)
                .source("bookstore.SearchSteps", """
                        package bookstore;

                        import io.github.pickleflow.glue.annotation.api.Then;
                        import io.github.pickleflow.glue.annotation.api.When;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        public class SearchSteps {

                            private static int searches;

                            @When("a reader searches for {string}")
                            public void search(String title) {
                                if (++searches == 1) {
                                    throw new AssertionError("the search index is still warming up");
                                }
                                IndexerCalls.add("searched " + title);
                            }

                            @Then("the search finds it")
                            public void found() {
                                IndexerCalls.add("found");
                            }
                        }
                        """)
                .compile();
        Path features = dir.resolve("test/src/test/resources");
        write(features.resolve("features/search.feature"), """
                # extended: true
                Feature: Search

                  @NeedsSearch
                  Scenario: Find a book by its title
                    When a reader searches for "Dune"
                    Then the search finds it
                """);
        Path output = dir.resolve("test/indexed");

        PickleFlowIndexer.Result indexed = PickleFlowIndexer.run(PickleFlowIndexer.Options.of("bookstore-acceptance",
                        List.of(tests.classesDir(), main.classesDir()), output, IndexerTestHarness.testClasspath(),
                        List.of())
                .withResourceDirs(List.of(features)));

        assertThat(indexed.errors()).isEmpty();
        try (URLClassLoader loader = loader(output, tests.classesDir(), main.classesDir(), features)) {
            assertThat(IndexerTestHarness.run(loader, new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        }
        assertThat(IndexerCalls.take()).containsExactly(
                "warmed the search index for Find a book by its title",
                "retried: the search index is still warming up",
                "warmed the search index for Find a book by its title",
                "searched Dune",
                "found");
    }

    /** A project checked out at {@code root}, built the way Gradle lays it out. */
    private static final class Checkout {

        final Path classes;
        final Path resources;
        final Path output;

        Checkout(Path root) throws IOException {
            IndexerTestHarness compiler = new IndexerTestHarness(root.resolve("build/compile"))
                    .source("bookstore.CatalogSteps", CATALOG_STEPS)
                    .compile();
            this.classes = compiler.classesDir();
            this.resources = root.resolve("src/test/resources");
            this.output = root.resolve("build/generated/pickleflow/test");
            write(resources.resolve("features/catalog/browse.feature"), BROWSE_FEATURE);
        }

        PickleFlowIndexer.Result index(Path... extraClasspath) {
            List<Path> classpath = new ArrayList<>(List.of(extraClasspath));
            classpath.addAll(IndexerTestHarness.testClasspath());
            return PickleFlowIndexer.run(PickleFlowIndexer.Options.of("bookstore", List.of(classes), output,
                    classpath, List.of()).withResourceDirs(List.of(resources)));
        }

        byte[] specificationBytes(PickleFlowIndexer.Result result) throws IOException {
            assertThat(result.specificationClass()).isNotNull();
            return Files.readAllBytes(output.resolve(result.specificationClass().replace('.', '/') + ".class"));
        }
    }

    private static URLClassLoader loader(Path... entries) throws IOException {
        List<URL> urls = new ArrayList<>();
        for (Path entry : entries) {
            urls.add(entry.toUri().toURL());
        }
        return new URLClassLoader(urls.toArray(URL[]::new), IndexerBuildLayoutTest.class.getClassLoader());
    }

    /** A Jandex index of a format version this Jandex does not read yet. */
    private static byte[] indexFromTheFuture() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(0xBABE1F15);
            out.writeByte(99);
            out.write(new byte[64]);
        }
        return bytes.toByteArray();
    }

    private static Path jar(Path path, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(path.getParent());
        try (OutputStream file = Files.newOutputStream(path); JarOutputStream jar = new JarOutputStream(file)) {
            for (Map.Entry<String, byte[]> entry : new LinkedHashMap<>(entries).entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return path;
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (var walk = Files.walk(from)) {
            for (Path source : walk.toList()) {
                Path target = to.resolve(from.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target);
                }
            }
        }
    }
}
