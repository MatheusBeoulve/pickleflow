package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.testing.TestLifetime;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Attributed;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TreeBuilderTest {

    private static final URI SPEC_URI = URI.create("classpath:shop/orders.feature");
    private static final GherkinParser PARSER = new GherkinParser();

    public static final class DummyGlue {}

    private static TagType tagType(String name, List<String> aliases, List<MetaTarget> targets,
                                   boolean repeatable, List<TagAttribute> attributes) {
        return new TagType("test." + name, name, aliases, "", targets, repeatable, "", attributes);
    }

    @Test
    void buildsRulesWithBackgroundsOutlinesAndRuleScopedArounds() throws Throwable {
        List<String> trace = new ArrayList<>();
        StepType givenStep = new StepType("s1", StepType.Kind.GIVEN, "feature setup",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");
        StepType ruleBgStep = new StepType("s2", StepType.Kind.GIVEN, "rule setup",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");
        StepType whenStep = new StepType("s3", StepType.Kind.WHEN, "buying {word}",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");

        List<StepDefinition> steps = List.of(
                new StepDefinition(givenStep, GlueFilter.NONE, "shop", List.of(),
                        (lt, args, block) -> trace.add("feature-bg"), List.of(DummyGlue.class)),
                new StepDefinition(ruleBgStep, GlueFilter.NONE, "shop", List.of(),
                        (lt, args, block) -> trace.add("rule-bg"), List.of(DummyGlue.class)),
                new StepDefinition(whenStep, GlueFilter.NONE, "shop", List.of(),
                        (lt, args, block) -> trace.add("buy:" + args.get(0)), List.of(DummyGlue.class)));

        TagType tierTag = tagType("Tier", List.of("Level"), List.of(MetaTarget.FEATURE, MetaTarget.RULE),
                false, List.of(new TagAttribute("level", AttributeType.of(AttributeType.Kind.INT),
                        1, List.of("rank"))));
        GlueFilter.TagCondition tierFilter = new GlueFilter.TagCondition(tierTag, Map.of("level", 2));
        AroundDefinition ruleAround = new AroundDefinition("DummyGlue.ruleAround", "rule", 1,
                new GlueFilter(List.of("@Level(rank = 2)"), List.of(tierFilter)),
                "shop", execution -> {
                    trace.add("around-before");
                    execution.proceed();
                    trace.add("around-after");
                }, List.of(DummyGlue.class));
        AroundDefinition runAround = new AroundDefinition("DummyGlue.runAround", "run", 0, GlueFilter.NONE, null,
                Execution::proceed, List.of());

        List<Feature> parsed = PARSER.read("""
                # extended: true
                Feature: Orders
                  Background: Feature BG
                    Given feature setup

                  @Level(rank = 2)
                  Rule: VIP
                    Background: Rule BG
                      Given rule setup

                    Scenario Outline: Buy <item>
                      When buying <item>

                      @ex
                      Examples: Items
                        | item |
                        | book |
                """, SPEC_URI);

        TreeBuilder builder = new TreeBuilder(steps, List.of(), List.of(ruleAround, runAround), List.of());
        TreeBuilder.Built built = builder.build("shop/orders.feature", SPEC_URI, parsed, true);

        assertThat(built.errors()).isEmpty();
        assertThat(built.warnings()).isEmpty();
        assertThat(built.glue()).containsExactly(DummyGlue.class);

        Container featureNode = built.features().get(0);
        Container ruleNode = (Container) featureNode.children().get(0);
        assertThat(ruleNode.descriptor().kind()).isEqualTo(Descriptor.Kind.RULE);
        assertThat(ruleNode.arounds()).hasSize(1);

        Container outlineNode = (Container) ruleNode.children().get(0);
        assertThat(outlineNode.descriptor().kind()).isEqualTo(Descriptor.Kind.OUTLINE);
        Container examplesNode = (Container) outlineNode.children().get(0);
        assertThat(examplesNode.descriptor().kind()).isEqualTo(Descriptor.Kind.EXAMPLES);
        Container rowNode = (Container) examplesNode.children().get(0);
        assertThat(rowNode.children()).hasSize(3);

        TestLifetime lifetime = TestLifetime.root();
        for (Node node : rowNode.children()) {
            ((Leaf) node).action().run(lifetime);
        }
        assertThat(trace).containsExactly("feature-bg", "rule-bg", "buy:book");
    }

    @Test
    void handlesConstraintsPoolsAndValidationErrors() {
        TagType lockTag = tagType("DbLock", List.of(), List.of(MetaTarget.SCENARIO), false,
                List.of(
                        new TagAttribute("value", AttributeType.of(AttributeType.Kind.STRING), "", List.of()),
                        new TagAttribute("mode", AttributeType.of(AttributeType.Kind.STRING), "WRITE", List.of())));
        TagType poolTagA = tagType("Browser", List.of(), List.of(MetaTarget.FEATURE), false,
                List.of(new TagAttribute("value", AttributeType.of(AttributeType.Kind.STRING), "", List.of())));
        TagType poolTagB = tagType("BrowserAlt", List.of(), List.of(MetaTarget.SCENARIO), false, List.of());
        TagType conflictPool = tagType("ConflictPool", List.of(), List.of(MetaTarget.SCENARIO), false, List.of());

        List<TagDefinition> tags = List.of(
                new TagDefinition(lockTag, new TagDefinition.Resource("", Lock.Access.WRITE, "mode"), null, null),
                new TagDefinition(poolTagA, null, new TagDefinition.Pool("", 2), null),
                new TagDefinition(poolTagB, null, new TagDefinition.Pool("BrowserAlt", 3), null),
                new TagDefinition(conflictPool, null, new TagDefinition.Pool("browsers", 4), null));

        List<Feature> okFeatures = PARSER.read("""
                # extended: true
                @Browser("browsers")
                Feature: Ok
                  @DbLock(value = "users", mode = "read")
                  Scenario: Valid
                """, SPEC_URI);

        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), tags);
        TreeBuilder.Built validBuilt = builder.build("ok.feature", SPEC_URI, okFeatures, true);
        assertThat(validBuilt.errors()).isEmpty();
        Container fNode = validBuilt.features().get(0);
        assertThat(fNode.constraints()).containsExactly(new Permit("browsers", 2));
        Container sNode = (Container) fNode.children().get(0);
        assertThat(sNode.constraints()).containsExactly(new Lock("users", Lock.Access.READ));

        List<Feature> badFeatures = PARSER.read("""
                # extended: true
                Feature: Bad
                  @DbLock(value = " ")
                  @DbLock(value = "db", mode = "BOGUS")
                  @ConflictPool
                  Scenario: Invalid
                """, SPEC_URI);

        TreeBuilder.Built invalidBuilt = builder.build("bad.feature", SPEC_URI, badFeatures, true);
        assertThat(invalidBuilt.errors()).isEmpty();
        assertThat(invalidBuilt.failing()).hasSize(3);
        assertThat(invalidBuilt.failing().get(0)).contains("names no shared resource");
        assertThat(invalidBuilt.failing().get(1)).contains("not READ or WRITE");
        assertThat(invalidBuilt.failing().get(2)).contains("gave it 2");
    }

    @Test
    void buildsPoliciesRepeatablePoliciesAndPolicyErrors() throws Throwable {
        List<String> order = new ArrayList<>();
        TagType retryType = tagType("Retry", List.of(), List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false,
                List.of(new TagAttribute("count", AttributeType.of(AttributeType.Kind.INT), 1, List.of())));
        TagType noteType = tagType("Note", List.of(), List.of(MetaTarget.SCENARIO), true,
                List.of(new TagAttribute("labels", AttributeType.of(AttributeType.Kind.STRING).arrayOf(),
                        List.of(), List.of())));
        TagType brokenPolicyType = tagType("BrokenPolicy", List.of(), List.of(MetaTarget.SCENARIO), false, List.of());

        TagDefinition retryDef = new TagDefinition(retryType, null, null,
                new TagDefinition.Policy(10, tag -> new AttributedPolicy(execution -> {
                    order.add("retry:" + tag.attributes().get("count"));
                    execution.proceed();
                }, Map.of(Policy.RERUNS, new Value.Flag(true)))));
        TagDefinition noteDef = new TagDefinition(noteType, null, null,
                new TagDefinition.Policy(1, tag -> execution -> {
                    order.add("note:" + tag.attributes().get("labels"));
                    execution.proceed();
                }));
        TagDefinition brokenDef = new TagDefinition(brokenPolicyType, null, null,
                new TagDefinition.Policy(5, tag -> {
                    throw new IllegalStateException("bad policy");
                }));

        List<Feature> features = PARSER.read("""
                # extended: true
                @Retry(count = 1)
                Feature: Pol
                  @Retry(count = 5)
                  @Note(labels = ["prod", "static"])
                  Scenario: Pol
                """, SPEC_URI);

        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), List.of(retryDef, noteDef, brokenDef));
        TreeBuilder.Built built = builder.build("pol.feature", SPEC_URI, features, true);
        assertThat(built.errors()).isEmpty();
        Container scenarioNode = (Container) built.features().get(0).children().get(0);
        assertThat(scenarioNode.policies()).extracting(Policy::name).containsExactly("@Note", "@Retry");
        assertThat(scenarioNode.policies()).extracting(Policy::attributes)
                .as("what an Attributed policy declares of itself, nothing for another")
                .containsExactly(Map.of(), Map.of(Policy.RERUNS, new Value.Flag(true)));

        TestLifetime lifetime = TestLifetime.root();
        for (Policy policy : scenarioNode.policies()) {
            policy.middleware().execute(new TestExecution(scenarioNode, lifetime));
        }
        assertThat(order).containsExactly("note:[prod, static]", "retry:5");

        List<Feature> brokenFeatures = PARSER.read("""
                # extended: true
                Feature: B
                  @BrokenPolicy
                  Scenario: Broken
                """, SPEC_URI);
        TreeBuilder.Built brokenBuilt = builder.build("broken.feature", SPEC_URI, brokenFeatures, true);
        assertThat(brokenBuilt.failing()).singleElement().asString().contains("bad policy");
    }

    @Test
    void makesATagsConfigurerOnceWhenBuildingAndReportsOneThatCannotBeMade() throws Throwable {
        List<String> trace = new ArrayList<>();
        TagType setupType = tagType("Setup", List.of(), List.of(MetaTarget.SCENARIO), false,
                List.of(new TagAttribute("env", AttributeType.of(AttributeType.Kind.STRING), "", List.of())));
        TagType brokenType = tagType("BrokenSetup", List.of(), List.of(MetaTarget.SCENARIO), false, List.of());
        TagDefinition setup = new TagDefinition(setupType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> {
                    trace.add("made:" + tag.attributes().get("env"));
                    return scope -> trace.add("configured");
                })));
        TagDefinition broken = new TagDefinition(brokenType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> {
                    throw new IllegalStateException("bad configurer");
                })));
        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), List.of(setup, broken));

        TreeBuilder.Built built = builder.build("setup.feature", SPEC_URI, PARSER.read("""
                # extended: true
                Feature: Setup
                  @Setup(env = "prod")
                  Scenario: Configured
                    Given a step
                """, SPEC_URI), true);
        assertThat(built.errors()).isEmpty();
        assertThat(built.failing()).isEmpty();
        assertThat(trace).as("made while building, before anything runs").containsExactly("made:prod");

        Container scenarioNode = (Container) built.features().get(0).children().get(0);
        Middleware configurer = scenarioNode.arounds().get(0).middleware();
        TestLifetime lifetime = TestLifetime.root();
        configurer.execute(new TestExecution(scenarioNode, lifetime));
        configurer.execute(new TestExecution(scenarioNode, lifetime));
        assertThat(trace).as("one configurer for every attempt")
                .containsExactly("made:prod", "configured", "configured");

        TreeBuilder.Built brokenBuilt = builder.build("broken-setup.feature", SPEC_URI, PARSER.read("""
                # extended: true
                Feature: Broken
                  @BrokenSetup
                  Scenario: Broken
                    Given a step
                """, SPEC_URI), true);
        assertThat(brokenBuilt.failing()).singleElement().asString()
                .startsWith("broken-setup.feature:3: ").contains("bad configurer");
    }

    @Test
    void aScenarioWithoutStepsRunsNoConfigurerYetOneThatCannotBeMadeIsStillTold() {
        TagType setupType = tagType("Setup", List.of(), List.of(MetaTarget.SCENARIO), false, List.of());
        TagType brokenType = tagType("BrokenSetup", List.of(), List.of(MetaTarget.SCENARIO), false, List.of());
        TagDefinition setup = new TagDefinition(setupType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> scope -> { })));
        TagDefinition broken = new TagDefinition(brokenType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> {
                    throw new IllegalStateException("bad configurer");
                })));
        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), List.of(setup, broken));

        TreeBuilder.Built built = builder.build("empty.feature", SPEC_URI, PARSER.read("""
                # extended: true
                Feature: Empty
                  @Setup
                  Scenario: Nothing to run
                  @BrokenSetup
                  Scenario: Nothing to run either
                """, SPEC_URI), true);

        List<Node> scenarios = built.features().get(0).children();
        assertThat(((Container) scenarios.get(0)).arounds()).as("nothing wraps what runs nothing").isEmpty();
        assertThat(built.failing()).singleElement().asString().contains("bad configurer");
        assertThat(((Container) scenarios.get(1)).arounds()).as("what is wrong fails the scenario all the same")
                .extracting(Around::name).containsExactly("build problems");
    }

    @Test
    void makesAQuerySelectedConfigurerOnceWhenBuildingAndReportsOneThatCannotBeMade() throws Throwable {
        List<String> trace = new ArrayList<>();
        ConfigurerDefinition selected = new ConfigurerDefinition(0, GlueFilter.NONE, () -> {
            trace.add("made");
            return scope -> trace.add("configured");
        });
        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), List.of(), List.of(selected));

        TreeBuilder.Built built = builder.build("selected.feature", SPEC_URI, PARSER.read("""
                Feature: Selected
                  Scenario: Configured
                    Given a step
                """, SPEC_URI), true);
        assertThat(built.errors()).isEmpty();
        assertThat(built.failing()).isEmpty();
        assertThat(trace).as("made while building, before anything runs").containsExactly("made");

        Container scenarioNode = (Container) built.features().get(0).children().get(0);
        Middleware configurer = scenarioNode.arounds().get(0).middleware();
        TestLifetime lifetime = TestLifetime.root();
        configurer.execute(new TestExecution(scenarioNode, lifetime));
        configurer.execute(new TestExecution(scenarioNode, lifetime));
        assertThat(trace).as("one configurer for every attempt").containsExactly("made", "configured", "configured");

        ConfigurerDefinition broken = new ConfigurerDefinition(0, GlueFilter.NONE, () -> {
            throw new IllegalStateException("bad configurer");
        });
        TreeBuilder.Built brokenBuilt = new TreeBuilder(List.of(), List.of(), List.of(), List.of(), List.of(broken))
                .build("broken-selected.feature", SPEC_URI, PARSER.read("""
                        Feature: Broken
                          Scenario: Broken
                            Given a step
                        """, SPEC_URI), true);
        assertThat(brokenBuilt.failing()).singleElement().asString()
                .startsWith("broken-selected.feature:2: ").contains("bad configurer");
    }

    @Test
    void aScenarioRunsWithOneContextANarrowedOneOverOneForEveryScenario() {
        ConfigurerDefinition everywhere = new ConfigurerDefinition(0, GlueFilter.NONE, EverywhereContext::new);
        ConfigurerDefinition orders = new ConfigurerDefinition(0, ordersOnly(), OrdersContext::new);
        ConfigurerDefinition audit = new ConfigurerDefinition(1, GlueFilter.NONE, Audit::new);
        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), List.of(),
                List.of(everywhere, orders, audit));

        TreeBuilder.Built built = builder.build("contexts.feature", SPEC_URI, PARSER.read("""
                Feature: Contexts
                  @orders
                  Scenario: An order
                    Given a step
                  Scenario: Anything else
                    Given a step
                """, SPEC_URI), true);

        assertThat(built.errors()).isEmpty();
        assertThat(built.failing()).isEmpty();
        List<Node> scenarios = built.features().get(0).children();
        assertThat(((Container) scenarios.get(0)).arounds()).extracting(Around::name)
                .as("the narrowed context, and what adds to it")
                .containsExactly("OrdersContext", "Audit");
        assertThat(((Container) scenarios.get(1)).arounds()).extracting(Around::name)
                .as("the context of every scenario where none is narrowed to it")
                .containsExactly("EverywhereContext", "Audit");
    }

    @Test
    void twoContextsNarrowedToAScenarioOrTwoForEveryScenarioAreAnErrorOfTheBuild() {
        ConfigurerDefinition orders = new ConfigurerDefinition(0, ordersOnly(), OrdersContext::new);
        ConfigurerDefinition alsoOrders = new ConfigurerDefinition(0, ordersOnly(), EverywhereContext::new);
        TreeBuilder.Built narrowed = new TreeBuilder(List.of(), List.of(), List.of(), List.of(),
                List.of(orders, alsoOrders)).build("narrowed.feature", SPEC_URI, PARSER.read("""
                        Feature: Narrowed
                          @orders
                          Scenario: An order
                            Given a step
                          Scenario: Anything else
                            Given a step
                        """, SPEC_URI), true);
        assertThat(narrowed.failing()).singleElement().asString()
                .startsWith("narrowed.feature:3: ")
                .contains("one configurer, and 2 are narrowed to it: OrdersContext, EverywhereContext");

        ConfigurerDefinition everywhere = new ConfigurerDefinition(0, GlueFilter.NONE, EverywhereContext::new);
        ConfigurerDefinition alsoEverywhere = new ConfigurerDefinition(0, GlueFilter.NONE, OrdersContext::new);
        TreeBuilder.Built both = new TreeBuilder(List.of(), List.of(), List.of(), List.of(),
                List.of(everywhere, alsoEverywhere)).build("everywhere.feature", SPEC_URI, PARSER.read("""
                        Feature: Everywhere
                          Scenario: Anything
                            Given a step
                        """, SPEC_URI), true);
        assertThat(both.failing()).singleElement().asString()
                .startsWith("everywhere.feature:2: ").contains("2 apply to every scenario");
    }

    @Test
    void aFeaturesOrARulesTagGivesEachScenarioItsContextUnderTheOneContextRule() {
        TagType shopType = tagType("Shop", List.of(), List.of(MetaTarget.FEATURE, MetaTarget.RULE,
                MetaTarget.SCENARIO), false, List.of());
        TagType ordersType = tagType("Orders", List.of(), List.of(MetaTarget.FEATURE, MetaTarget.RULE,
                MetaTarget.SCENARIO), false, List.of());
        TagType auditType = tagType("Audited", List.of(), List.of(MetaTarget.FEATURE), false, List.of());
        TagDefinition shop = new TagDefinition(shopType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> new EverywhereContext())));
        TagDefinition orders = new TagDefinition(ordersType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> new OrdersContext())));
        TagDefinition audited = new TagDefinition(auditType, null, null, null, List.of(
                new TagDefinition.ConfigurerBinding(0, GlueFilter.NONE, tag -> new Audit())));
        TreeBuilder builder = new TreeBuilder(List.of(), List.of(), List.of(), List.of(shop, orders, audited));

        TreeBuilder.Built built = builder.build("shop.feature", SPEC_URI, PARSER.read("""
                # extended: true
                @Shop @Audited
                Feature: Shop
                  Scenario: Browsing
                    Given a step
                  Rule: Ordering
                    Scenario: An order
                      Given a step
                """, SPEC_URI), true);

        assertThat(built.errors()).isEmpty();
        assertThat(built.failing()).isEmpty();
        Container feature = built.features().get(0);
        assertThat(feature.arounds()).extracting(Around::name)
                .as("the feature keeps what adds to a context, not the context")
                .containsExactly("@Audited");
        assertThat(((Container) feature.children().get(0)).arounds()).extracting(Around::name)
                .containsExactly("@Shop");
        Container rule = (Container) feature.children().get(1);
        assertThat(rule.arounds()).isEmpty();
        assertThat(((Container) rule.children().get(0)).arounds()).extracting(Around::name)
                .containsExactly("@Shop");

        TreeBuilder.Built twice = builder.build("twice.feature", SPEC_URI, PARSER.read("""
                # extended: true
                @Shop
                Feature: Twice
                  Rule: Ordering
                    @Orders
                    Scenario: An order
                      Given a step
                """, SPEC_URI), true);
        assertThat(twice.failing()).singleElement().asString()
                .startsWith("twice.feature:6: ")
                .contains("one configurer, and 2 are narrowed to it");
    }

    private static GlueFilter ordersOnly() {
        return new GlueFilter(List.of("@orders"), List.of());
    }

    /** A context for every scenario. */
    private static final class EverywhereContext implements ContextConfigurer {
        @Override
        public void configure(ConfigurationScope scope) {}
    }

    /** A context for the scenarios tagged @orders. */
    private static final class OrdersContext implements ContextConfigurer {
        @Override
        public void configure(ConfigurationScope scope) {}
    }

    /** Adds to whatever context a scenario has. */
    private static final class Audit implements Configurer {
        @Override
        public void configure(ConfigurationScope scope) {}
    }

    @Test
    void handlesStepBlocksDisambiguationNearMissesAndWarnings() throws Throwable {
        List<Object> receivedBlocks = new ArrayList<>();
        StepType skuStep = new StepType("sku", StepType.Kind.GIVEN, "item {sku}",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");
        StepType docBlock = new StepType("pay-doc", StepType.Kind.WHEN, "pay",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.DOC_STRING, "", "");
        StepType tableBlock = new StepType("pay-table", StepType.Kind.WHEN, "pay",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.DATA_TABLE, "", "");
        StepType narrowed = new StepType("only-smoke", StepType.Kind.THEN, "checked",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");
        StepType ambigA = new StepType("a1", StepType.Kind.THEN, "dup",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");
        StepType ambigB = new StepType("a2", StepType.Kind.THEN, "dup",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");

        ParameterTypeSchema skuSchema = new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}"), 0, "", "String",
                "", "AAA");
        List<StepDefinition> defs = List.of(
                new StepDefinition(skuStep, GlueFilter.NONE, null, List.of(), (lt, a, b) -> { }, List.of()),
                new StepDefinition(docBlock, GlueFilter.NONE, null, List.of("json"),
                        (lt, a, b) -> receivedBlocks.add(b), List.of()),
                new StepDefinition(tableBlock, GlueFilter.NONE, null, List.of(),
                        (lt, a, b) -> receivedBlocks.add(b), List.of()),
                new StepDefinition(narrowed, new GlueFilter(List.of("@smoke"), List.of()), null, List.of(),
                        (lt, a, b) -> { }, List.of()),
                new StepDefinition(ambigA, GlueFilter.NONE, null, List.of(), (lt, a, b) -> { }, List.of()),
                new StepDefinition(ambigB, GlueFilter.NONE, null, List.of(), (lt, a, b) -> { }, List.of()));

        List<Feature> okFeatures = PARSER.read("""
                # extended: true
                Feature: F
                  Scenario: S1
                    Then item AAA
                    Given item bad
                    When pay
                      | env    |
                      | prod   |
                    When pay
                      \"\"\"JSON
                      {"env":"prod"}
                      \"\"\"
                    Then checked
                    * never defined
                """, SPEC_URI);

        TreeBuilder builder = new TreeBuilder(defs,
                List.of(new ParameterTypeDefinition(skuSchema, null)), List.of(), List.of());
        TreeBuilder.Built okBuilt = builder.build("s.feature", SPEC_URI, okFeatures, false);
        assertThat(okBuilt.errors()).isEmpty();
        assertThat(okBuilt.warnings()).hasSize(4);

        Container s1 = (Container) okBuilt.features().get(0).children().get(0);
        TestLifetime lifetime = TestLifetime.root();
        ((Leaf) s1.children().get(2)).action().run(lifetime);
        ((Leaf) s1.children().get(3)).action().run(lifetime);
        assertThat(receivedBlocks.get(0)).isEqualTo(DataTable.of(List.of(List.of("env"), List.of("prod"))));
        assertThat(receivedBlocks.get(1)).isEqualTo(new DocString("JSON", "{\"env\":\"prod\"}", "\"\"\"", 10));
        assertThatThrownBy(() -> ((Leaf) s1.children().get(1)).action().run(lifetime))
                .isInstanceOf(PendingException.class);

        List<Feature> errFeatures = PARSER.read("""
                # extended: true
                Feature: E
                  Scenario: Err
                    When pay
                      \"\"\"xml
                      <a/>
                      \"\"\"
                    Then dup
                """, SPEC_URI);
        TreeBuilder.Built errBuilt = builder.build("e.feature", SPEC_URI, errFeatures, true);
        assertThat(errBuilt.errors()).isEmpty();
        assertThat(errBuilt.failing()).hasSize(2);
    }

    private record AttributedPolicy(Middleware wrapped, Map<String, Value> attributes)
            implements Middleware, Attributed {
        @Override
        public void execute(Execution execution) throws Throwable {
            wrapped.execute(execution);
        }
    }

    private record TestExecution(Node node, Lifetime lifetime) implements Execution {
        @Override
        public void onRunEnd(AutoCloseable resource) {
            // run directly, with no run to end
        }

        @Override
        public void publish(String type, Map<String, Value> data, @Nullable Content content) {
            // run directly, with no one to tell
        }

        @Override
        public void proceed() {
        }

        @Override
        public void proceed(Lifetime lifetime) {
        }
    }
}
