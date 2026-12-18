package io.pickleflow.runtime;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.parser.GherkinParser;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.StepAction;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import io.pickleflow.runtime.binding.TreeBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The features of {@link ExecutableSpecification}s, read when a run starts from where the compilation found them, and
 * bound to its glue.
 */
class SpecificationsTest {

    /** Resolves text as written. */
    private final ResolverFactory resolvers = path -> new Resolver() {
        @Override
        public String text(String raw) {
            return raw;
        }

        @Override
        public Object value(String raw) {
            return raw;
        }
    };
    private final DefaultEngine engine = new DefaultEngine(resolvers, 1, Clock.systemUTC());
    private final List<String> ran = Collections.synchronizedList(new ArrayList<>());

    @TempDir
    Path classes;

    @Test
    void aRunReadsTheFeaturesAsTheyAreWhenItStartsNewFilesIncluded() throws IOException {
        write("features/cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given a cart of 2 items
                """);
        ExecutableSpecification specification = specification(
                step("a cart of {int} items", (lifetime, values, argument) -> ran.add("cart " + values.get(0))));

        assertThat(run(specification).status()).isEqualTo(Status.PASSED);
        assertThat(ran).containsExactly("cart 2");

        write("features/cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given a cart of 5 items
                """);
        write("features/more.feature", """
                Feature: More
                  Scenario: Add more
                    Given a cart of 7 items
                """);
        ran.clear();

        assertThat(run(specification).status()).isEqualTo(Status.PASSED);
        assertThat(ran).as("the edit and the file added since compiling").containsExactly("cart 5", "cart 7");
    }

    @Test
    void aFileThatCannotBeReadOrBoundFailsAloneSayingWhy() throws IOException {
        write("features/broken.feature", """
                Feature: Broken
                  Scenario: S
                    Given a step
                      | a | b |
                      | c |
                """);
        write("features/twice.feature", """
                Feature: Twice
                  Scenario: S
                    Given a cart of 2 items
                """);
        write("features/fine.feature", """
                Feature: Fine
                  Scenario: S
                    Given nothing much
                """);
        List<Event> events = Collections.synchronizedList(new ArrayList<>());
        ExecutableSpecification specification = specification(
                step("a cart of {int} items", (lifetime, values, argument) -> { }),
                step("a cart of {} items", (lifetime, values, argument) -> { }),
                step("nothing much", (lifetime, values, argument) -> ran.add("fine")));

        Result result = launcher(specification).listener(events::add).build().run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(ran).containsExactly("fine");
        assertThat(completed(events, "features/broken.feature").result().failure())
                .hasMessageStartingWith("features/broken.feature cannot be read: ");
        // the scenario that cannot bind fails alone, in its feature
        assertThat(completed(events, "features/twice.feature:2").result().failure())
                .hasMessageContaining("features/twice.feature:3: step 'a cart of 2 items' matches more than one");
    }

    @Test
    void aFeatureIsReadInTheDialectItsHeaderNamesFromTheJarsOnTheClassPath() throws IOException {
        write("features/carrinho.feature", """
                # language: pt
                Funcionalidade: Carrinho
                  Cenário: Adicionar
                    Dado a cart of 3 items
                """);

        Result result = run(specification(
                step("a cart of {int} items", (lifetime, values, argument) -> ran.add("cart " + values.get(0)))));

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(ran).containsExactly("cart 3");
    }

    @Test
    void glueOfAPackageReachesOnlyTheFeaturesOfThatPackage() throws IOException {
        write("features/shop/cart.feature", """
                Feature: Shop
                  Scenario: S
                    Given a shop step
                """);
        write("features/admin/users.feature", """
                Feature: Admin
                  Scenario: S
                    Given a shop step
                """);
        StepDefinition shopOnly = new StepDefinition(type("a shop step"), GlueFilter.NONE, "features.shop", null,
                (lifetime, values, argument) -> ran.add("shop"), List.of());
        List<Event> events = Collections.synchronizedList(new ArrayList<>());

        Result result = launcher(new LauncherTest.Specification(List.of(location()), List.of(shopOnly), List.of(),
                List.of(), List.of())).listener(events::add).build().run();

        assertThat(result.status()).isEqualTo(Status.PENDING);
        assertThat(ran).containsExactly("shop");
        assertThat(events).filteredOn(event -> event instanceof Completed && event.node() instanceof Leaf)
                .extracting(event -> ((Completed) event).result().status())
                .containsExactlyInAnyOrder(Status.PASSED, Status.PENDING);
    }

    @Test
    void aRunValidatesMetaTagsOfLiveFeaturesIncludingRequiredAndPlainTags() throws IOException {
        write("features/missing.feature", """
                # extended: true
                Feature: Missing
                  Scenario: S
                    Given ok
                """);
        write("features/badattr.feature", """
                # extended: true
                @Owner("team") @Priority("high")
                Feature: Bad attribute
                  Scenario: S
                    Given ok
                """);
        write("features/valid.feature", """
                # extended: true
                @Owner("team") @Priority(2)
                Feature: Valid
                  Scenario: S
                    Given ok
                """);
        TagType owner = new TagType("tags.Owner", "Owner", List.of(), "",
                List.of(MetaTarget.FEATURE), false, "",
                List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)),
                List.of(MetaTarget.FEATURE));
        TagType priority = new TagType("tags.Priority", "Priority", List.of(), "",
                List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
                List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.INT), 1)),
                List.of());
        ExecutableSpecification specification = new LauncherTest.Specification(
                List.of(location()),
                List.of(step("ok", (lifetime, values, argument) -> ran.add("ok"))),
                List.of(),
                List.of(),
                List.of(
                        new TagDefinition(owner, null, null, null),
                        new TagDefinition(priority, null, null, null)));
        List<Event> events = Collections.synchronizedList(new ArrayList<>());

        Result result = launcher(specification).listener(events::add).build().run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(ran).containsExactly("ok");
        assertThat(completed(events, "features/missing.feature").result().failure())
                .hasMessageContaining("@Owner", "[gherkin/META_TAG_MISSING]");
        assertThat(completed(events, "features/badattr.feature").result().failure())
                .hasMessageContaining("@Priority", "[gherkin/META_TAG_INVALID]");
    }

    @Test
    void treeBuilderFailsEachBrokenScenarioAloneSayingWhy() {
        List<Feature> features = new GherkinParser().read("""
                Feature: Many errors
                  Scenario: First
                    Given ambiguous 1
                  Scenario: Second
                    Given needs table
                """, URI.create("classpath:features/many.feature"));
        StepDefinition one = new StepDefinition(type("ambiguous {int}"), GlueFilter.NONE, null, null,
                (lifetime, values, argument) -> { }, List.of());
        StepDefinition two = new StepDefinition(type("ambiguous {}"), GlueFilter.NONE, null, null,
                (lifetime, values, argument) -> { }, List.of());
        StepType tableType = new StepType("Glue#table", StepType.Kind.ANY, "needs table",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.DATA_TABLE, "", "", "");
        StepDefinition tableStep = new StepDefinition(tableType, GlueFilter.NONE, null, null,
                (lifetime, values, argument) -> { }, List.of());
        TreeBuilder builder = new TreeBuilder(List.of(one, two, tableStep), List.of(), List.of(), List.of());

        TreeBuilder.Built built = builder.build("features/many.feature",
                URI.create("classpath:features/many.feature"), features, true);

        assertThat(built.errors()).isEmpty();
        assertThat(built.failing()).hasSize(2);
        assertThat(built.failing().get(0)).contains("ambiguous 1", "matches more than one step definition");
        assertThat(built.failing().get(1)).contains("needs table", "needs a table");
        assertThat(built.features()).singleElement().satisfies(feature -> assertThat(feature.children())
                .extracting(node -> node.descriptor().name()).containsExactly("First", "Second"));
    }

    @Test
    void customValueSyntaxFromResolversAppliesToDynamicTagsAndConstraintChecks() throws IOException {
        ValueSyntax custom = ValueSyntax.builder()
                .placeholder("[[", "]]")
                .placeholderDefault("|")
                .expression("%(", ")")
                .build();
        InterpolatingResolvers customResolvers = new InterpolatingResolvers(
                DefaultInterpolator.of(custom, new ExpressionEngine() {
                    @Override
                    public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                        return Optional.of(clazz.cast(expression));
                    }
                }),
                new ExpressionContext() {
                    @Override
                    public Optional<Object> variable(String name) {
                        return "env".equals(name) ? Optional.of("staging") : Optional.empty();
                    }

                    @Override
                    public Optional<Object> bean(String name) {
                        return Optional.empty();
                    }

                    @Override
                    public boolean restricted() {
                        return false;
                    }
                });
        write("features/custom.feature", """
                # extended: true
                Feature: Custom syntax
                  @Policy("[[env]]")
                  Scenario: Uses custom placeholder
                    Given ok
                """);
        TagType policyType = new TagType("tags.Policy", "Policy", List.of(), "",
                List.of(MetaTarget.SCENARIO), false, "",
                List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));
        TagType lockType = new TagType("tags.Lock", "Lock", List.of(), "",
                List.of(MetaTarget.SCENARIO), false, "",
                List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));
        TagDefinition policyTag = new TagDefinition(policyType, null, null,
                new TagDefinition.Policy(0, tag -> execution -> {
                    ran.add("policy:" + tag.attributes().get("value"));
                    execution.proceed();
                }));
        ExecutableSpecification specification = new LauncherTest.Specification(
                List.of(location()),
                List.of(step("ok", (lifetime, values, argument) -> ran.add("ok"))),
                List.of(),
                List.of(),
                List.of(policyTag));
        URLClassLoader loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, getClass().getClassLoader());
        Result policyResult = Launcher.builder(
                        new DefaultEngine(customResolvers, 1, Clock.systemUTC()),
                        new TestObjectContainer(),
                        customResolvers)
                .discover(loader)
                .specifications(List.of(specification))
                .build()
                .run();

        assertThat(policyResult.status()).isEqualTo(Status.PASSED);
        assertThat(ran).containsExactly("policy:staging", "ok");

        List<Feature> dynamicLock = new GherkinParser().read("""
                # extended: true
                Feature: Dynamic lock
                  @Lock("[[db]]")
                  Scenario: Fails
                    Given ok
                """, URI.create("classpath:features/lock.feature"));
        TreeBuilder builder = new TreeBuilder(
                List.of(step("ok", (lifetime, values, argument) -> { })),
                List.of(),
                List.of(),
                List.of(new TagDefinition(lockType,
                        new TagDefinition.Resource("", Lock.Access.WRITE, ""), null, null)),
                custom);
        TreeBuilder.Built built = builder.build("features/lock.feature",
                URI.create("classpath:features/lock.feature"), dynamicLock, true);
        assertThat(built.failing()).singleElement().asString().contains("must be a constant", "[[db]]");
    }

    @Test
    void dynamicPolicyTagValuesSeeTheScenarioVariable() throws Exception {
        write("features/dynamic-policy.feature", """
                # extended: true
                Feature: Dynamic policy
                  @Note("${scenario.name}")
                  Scenario: Named scenario
                    Given ok
                """);
        TagType noteType = new TagType("tags.Note", "Note", List.of(), "",
                List.of(MetaTarget.SCENARIO), false, "",
                List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));
        List<String> seen = new ArrayList<>();
        TagDefinition note = new TagDefinition(noteType, null, null,
                new TagDefinition.Policy(0, tag -> execution -> {
                    seen.add(String.valueOf(tag.attributes().get("value")));
                    execution.proceed();
                }));
        ExecutableSpecification specification = new LauncherTest.Specification(
                List.of(location()), List.of(step("ok", (lifetime, values, argument) -> ran.add("ok"))),
                List.of(), List.of(), List.of(note));

        ExpressionContext context = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
        ResolverFactory dynamicResolvers = new InterpolatingResolvers(DefaultInterpolator.standard(), context);
        URLClassLoader loader = new URLClassLoader(
                new URL[]{classes.toUri().toURL()}, getClass().getClassLoader());
        Result result = Launcher.builder(
                        new DefaultEngine(dynamicResolvers, 1, Clock.systemUTC()),
                        new TestObjectContainer(),
                        dynamicResolvers)
                .discover(loader)
                .specifications(List.of(specification))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(seen).containsExactly("Named scenario");
        assertThat(ran).containsExactly("ok");
    }

    private Result run(ExecutableSpecification specification) {
        return launcher(specification).build().run();
    }

    private Launcher.Builder launcher(ExecutableSpecification specification) {
        URLClassLoader loader;
        try {
            loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, getClass().getClassLoader());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        // discovering through a loader with no specifications listed: its class path holds the features
        return Launcher.builder(engine, new TestObjectContainer(), resolvers)
                .discover(loader)
                .specifications(List.of(specification));
    }

    private ExecutableSpecification specification(StepDefinition... steps) {
        return new LauncherTest.Specification(List.of(location()), List.of(steps), List.of(), List.of(), List.of());
    }

    /** The class path's {@code features} directory, as the compilation found it. */
    private FeatureLocation location() {
        try (var files = Files.walk(classes.resolve("features"))) {
            return new FeatureLocation.Classpath("features", files.filter(Files::isRegularFile)
                    .map(file -> classes.relativize(file).toString().replace('\\', '/'))
                    .toList());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static StepDefinition step(String pattern, StepAction action) {
        return new StepDefinition(type(pattern), GlueFilter.NONE, null, null, action, List.of());
    }

    private static StepType type(String pattern) {
        return new StepType("Glue#" + pattern, StepType.Kind.ANY, pattern, StepType.PatternKind.EXPRESSION,
                List.of(), StepType.Argument.NONE, "", "", "");
    }

    private void write(String path, String text) throws IOException {
        Path file = classes.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static Completed completed(List<Event> events, String id) {
        return events.stream()
                .filter(event -> event instanceof Completed && event.node().descriptor().id().equals(id))
                .map(Completed.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no Completed for " + id));
    }
}
