package io.pickleflow.gherkin;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.api.GherkinSyntaxException;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.jvm.TagBinder;
import io.pickleflow.gherkin.jvm.TagTypes;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.Word;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.MetaTagViolation.Kind;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.assertj.core.api.Assertions;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Checks, section by section and with its own examples, that the library does what {@code docs/extended-gherkin.md}
 * describes; what editors read of it is {@code ExtendedGherkinSyntaxDocTest} in {@code pickleflow-gherkin-syntax}. The
 * doc's built-in tags ({@code @Retry}, {@code @Timeout}, {@code @ResourceLock}) are declared by no module yet: the
 * schemas below stand in for them, as a project would declare its own.
 */
@DisplayName("docs/extended-gherkin.md")
class ExtendedGherkinDocTest {

    private static final Gherkin GHERKIN = DefaultGherkin.standard();

    private static ExpressionContext context(Map<String, Object> vars) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(vars.get(name));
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
    }

    private static  <T> Optional<T> testEngine(String expression, ExpressionContext ctx, Class<T> clazz) {
            String expr = expression.strip();
            Object result = switch (expr) {
                case "'}'" -> "}";
                case "'%>'" -> "%>";
                case "'https://staging' == 'https://staging'" -> true;
                case "#scenario.name" -> ctx.variable("scenario").map(s -> ((Scenario) s).name()).orElse(null);
                case "#feature.name" -> ctx.variable("feature").map(f -> ((Feature) f).name()).orElse(null);
                case "#rule.name" -> ctx.variable("rule").map(r -> ((Rule) r).name()).orElse(null);
                case "#status" -> ctx.variable("status").orElse(null);
                case "#cartTotal" -> ctx.variable("cartTotal").orElse(null);
                case "#timeoutMs" -> ctx.variable("timeoutMs").orElse(null);
                case "#isCI && #status == 'PASSED'" -> Boolean.TRUE.equals(ctx.variable("isCI").orElse(false))
                        && "PASSED".equals(ctx.variable("status").orElse(null));
                default -> throw new IllegalArgumentException("Unexpected test expression: " + expr);
            };
            return Optional.ofNullable(result).map(clazz::cast);
        }

    // ------------------------------------------------------------------------------------------------
    // Schemas the examples use
    // ------------------------------------------------------------------------------------------------

    @Meta(description = "The business epic a feature belongs to")
    @Retention(RetentionPolicy.RUNTIME)
    @interface Epic {
        String value();
    }

    @Meta(description = "The team owning a feature", targets = MetaTarget.FEATURE)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Owner {
        String team();

        String slack() default "";

        int tier() default 3;
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO}, aliases = {"TentarNovamente", "Reintentar"})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        @AliasFor(attribute = "maxAttempts")
        int value() default 3;

        @AliasFor(attribute = "value")
        int maxAttempts() default 3;

        long delayMs() default 0L;

        String reason() default "";
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Timeout {
        long value() default 10000L;
    }

    @Meta(repeatable = true)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Issue {
        String value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Issues {
        Issue[] value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Environments {
        String[] value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Jira {
        String value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface User {
        String id();

        String role();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Audit {
        User by();
    }

    @Meta(repeatable = true)
    @Retention(RetentionPolicy.RUNTIME)
    @interface ResourceLock {
        enum Mode { READ, WRITE }

        String value();

        Mode mode() default Mode.WRITE;
    }

    @Meta(deprecatedReason = "use @Owner")
    @Retention(RetentionPolicy.RUNTIME)
    @interface Team {
        String value();
    }

    private static final List<Class<? extends Annotation>> SCHEMAS = List.of(Epic.class, Owner.class, Retry.class,
            Timeout.class, Issue.class, Issues.class, Environments.class, Jira.class, User.class, Audit.class, Team.class,
            ResourceLock.class);

    private static Tag tag(String text) {
        return GHERKIN.parse("# extended: true\n" + text + "\nFeature: x\n", null).get(0).tags().get(0);
    }

    // ------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("File header")
    void fileHeader() {
        Feature feature = GHERKIN.parse("# extended: true\n# language: en\nFeature: Checkout\n", null).get(0);
        assertThat(feature.extended()).isTrue();
        assertThat(feature.language()).isEqualTo("en");
        assertThat(GHERKIN.parse("Feature: Checkout\n", null).get(0).extended()).isFalse();
        assertThat(GHERKIN.parse("# pickleflow: extended\nFeature: Checkout\n", null).get(0).extended()).isFalse();

        Feature late = GHERKIN.parse(
                "Feature: Checkout\n  # extended: true\n  @Retry(3)\n  Scenario: Pays\n    Given a cart\n", null).get(0);
        assertThat(late.extended()).isFalse();
        assertThat(late.scenarios().get(0).tags()).extracting(Tag::name).containsExactly("@Retry(3)");

        List<Feature> features = GHERKIN.parse(
                "Feature: A\n  Scenario: a\n    Given x\n\n# extended: true\n@Retry(\n  3\n)\nFeature: B\n", null);
        assertThat(features).extracting(Feature::extended).containsExactly(false, true);
        assertThat(features.get(1).tags()).containsExactly(Tag.of("Retry", 3));
    }

    @Nested
    @DisplayName("Extended tags")
    class ExtendedTags {

        @Test
        void everyFormOfTheTable() {
            assertThat(tag("@Smoke")).isEqualTo(Tag.of("Smoke"));
            assertThat(tag("@wip")).isEqualTo(Tag.of("wip"));
            assertThat(tag("@Epic(\"Payments\")")).isEqualTo(Tag.of("Epic", "Payments"));
            assertThat(tag("@Retry(3)")).isEqualTo(Tag.of("Retry", 3));
            assertThat(tag("@Retry(maxAttempts = 3, delayMs = 250)"))
                    .isEqualTo(Tag.of("Retry", Map.of("maxAttempts", 3, "delayMs", 250)));
            assertThat(tag("@Environments([\"staging\", \"prod\"])"))
                    .isEqualTo(Tag.of("Environments", List.of("staging", "prod")));
            assertThat(tag("@Issues([{ \"1\" }, { \"2\" }])"))
                    .isEqualTo(Tag.of("Issues", List.of(Map.of("value", "1"), Map.of("value", "2"))));
            assertThat(tag("@Audit(by = { id = U100, role = 'admin' })"))
                    .isEqualTo(Tag.of("Audit", Map.of("by", Map.of("id", new Word("U100"), "role", "admin"))));
            assertThatThrownBy(() -> tag("@Audit(by = @User(id = \"U100\", role = \"admin\"))"))
                    .isInstanceOf(GherkinSyntaxException.class);
            assertThat(tag("@Retry(reason = \"flaky \\\"external\\\" service\")").attribute("reason"))
                    .contains("flaky \"external\" service");
            Tag lock = tag("@ResourceLock(value = \"payments-db\", mode = READ)");
            assertThat(lock.attributes()).containsEntry("mode", new Word("READ"));
            assertThat(TagBinder.bind(ResourceLock.class, lock).mode()).isEqualTo(ResourceLock.Mode.READ);
            assertThat(tag("@Flags(on = true, ratio = 1.5)").attributes())
                    .containsEntry("on", true).containsEntry("ratio", new BigDecimal("1.5"));
        }

        @Test
        void onEveryKindOfElement() {
            Feature feature = GHERKIN.parse("""
                    # extended: true
                    @F(1)
                    Feature: x
                      @R(1)
                      Rule: r
                        @S(1)
                        Scenario Outline: o <a>
                          Given <a>
                          @E(1)
                          Examples:
                            | a |
                            | 1 |
                    """, null).get(0);
            Scenario outline = feature.rules().get(0).scenarios().get(0);
            assertThat(feature.tags()).containsExactly(Tag.of("F", 1));
            assertThat(feature.rules().get(0).tags()).containsExactly(Tag.of("R", 1));
            assertThat(outline.tags()).containsExactly(Tag.of("S", 1));
            assertThat(outline.examples().get(0).tags()).containsExactly(Tag.of("E", 1));
        }

        @Test
        void multilineTags() {
            Feature feature = GHERKIN.parse("""
                    # extended: true
                    @Owner(
                      team = "checkout-core",
                      slack = "#payments-alerts",
                      tier = 1
                    )
                    Feature: Resilient Card Checkout
                    """, null).get(0);
            assertThat(feature.tags()).containsExactly(
                    Tag.of("Owner", Map.of("team", "checkout-core", "slack", "#payments-alerts", "tier", 1)));

            Feature commented = GHERKIN.parse("""
                    # extended: true
                    @Owner(
                      team = "checkout-core", # owns the payment flow
                      slack = "#payments-alerts"
                    )
                    Feature: Resilient Card Checkout
                    """, null).get(0);
            assertThat(commented.tags()).containsExactly(
                    Tag.of("Owner", Map.of("team", "checkout-core", "slack", "#payments-alerts")));
        }
    }

    @Nested
    @DisplayName("Tag schemas")
    class TagSchemas {

        @Test
        void declareNameDescriptionAttributesTargetsRepeatsAndDeprecation() {
            assertThat(TagTypes.of(Owner.class).name()).isEqualTo("Owner");
            assertThat(TagTypes.of(Owner.class).description())
                    .isEqualTo("The team owning a feature");

            Owner owner = TagBinder.bind(Owner.class, tag("@Owner(team = \"core\")"));
            assertThat(owner.team()).isEqualTo("core");
            assertThat(owner.tier()).isEqualTo(3);
            assertThat(owner.slack()).isEmpty();
        }

        @Test
        void reportEveryKindOfMisuse() {
            Feature feature = GHERKIN.parse("""
                    # extended: true
                    @Owner(team = "core", colour = "red") @Team("core")
                    Feature: Checkout
                      @Owner(team = "core") @Epic @Issue("1") @Issue("2") @Jira("A") @Jira("B")
                      Scenario: Pays
                        Given a cart
                      @Owner(team = "core", tier = "high")
                      Scenario: Refunds
                        Given a payment
                    """, null).get(0);

            assertThat(MetaTagValidator.of(SCHEMAS.stream().map(TagTypes::of).toList()).validate(feature))
                    .extracting(MetaTagViolation::kind, MetaTagViolation::tag, MetaTagViolation::target)
                    .containsExactly(
                            tuple(Kind.UNKNOWN_ATTRIBUTE, "Owner", MetaTarget.FEATURE),
                            tuple(Kind.DEPRECATED, "Team", MetaTarget.FEATURE),
                            tuple(Kind.NOT_ALLOWED_HERE, "Owner", MetaTarget.SCENARIO),
                            tuple(Kind.INVALID, "Epic", MetaTarget.SCENARIO),
                            tuple(Kind.REPEATED, "Jira", MetaTarget.SCENARIO),
                            tuple(Kind.NOT_ALLOWED_HERE, "Owner", MetaTarget.SCENARIO),
                            tuple(Kind.INVALID, "Owner", MetaTarget.SCENARIO));
        }

        @Test
        void letCodeReadValuesAndQueriesCompareThem() {
            Feature feature = GHERKIN.parse("""
                    # extended: true
                    @Owner(team = "checkout-core", tier = 1)
                    Feature: Checkout
                      Scenario: Pays
                        Given a cart
                    """, null).get(0);
            assertThat(TagBinder.find(ModelQueryTarget.of(feature), Owner.class)).get().extracting(Owner::tier).isEqualTo(1);
            assertThat(GHERKIN.scenarios(List.of(feature), "@Owner(tier <= 2)")).hasSize(1);
            assertThat(GHERKIN.scenarios(List.of(feature), "@Owner(tier > 2)")).isEmpty();
        }

        @Meta
        @Retention(RetentionPolicy.RUNTIME)
        @interface Member {
            enum Access { FULL, LIMITED }

            String name();

            Access access() default Access.LIMITED;
        }

        @Meta
        @Retention(RetentionPolicy.RUNTIME)
        @interface Members {
            Member[] value();
        }

        @Test
        void nestedObjectLiterals() {
            Gherkin withVars = DefaultGherkin.standard();
            Feature parsed = withVars.parse("""
                    # extended: true
                    @Members([
                      { name = 'Roberto da Silva', access = FULL },
                      { name = "${second}", access = "LIMITED" }
                    ])
                    Feature: Access
                      Scenario: Check
                        Given a user
                    """, null).get(0);
            Feature feature = withVars.interpolator().resolve(parsed, context(Map.of("second", "Julia")));
            assertThat(MetaTagValidator.of(List.of(TagTypes.of(Members.class))).validate(feature)).isEmpty();
            Members bound = TagBinder.bind(Members.class, feature.tags().get(0));
            assertThat(bound.value()).hasSize(2);
            assertThat(bound.value()[0].name()).isEqualTo("Roberto da Silva");
            assertThat(bound.value()[0].access()).isEqualTo(Member.Access.FULL);
            assertThat(bound.value()[1].name()).isEqualTo("Julia");
            assertThat(bound.value()[1].access()).isEqualTo(Member.Access.LIMITED);
        }

        @Test
        void attributeAliases() {
            Retry shortForm = TagBinder.bind(Retry.class, tag("@Retry(3)"));
            Retry longForm = TagBinder.bind(Retry.class, tag("@Retry(maxAttempts = 3)"));
            assertThat(shortForm.maxAttempts()).isEqualTo(3).isEqualTo(longForm.maxAttempts());
            assertThat(shortForm.value()).isEqualTo(longForm.value());
        }

        @Test
        void strictTags() {
            Feature feature = GHERKIN.parse("# extended: true\n@Epic(\"Payments\") @smoke\nFeature: x\n", null).get(0);
            assertThat(MetaTagValidator.of(SCHEMAS.stream().map(TagTypes::of).toList()).validate(feature)).isEmpty();
            assertThat(MetaTagValidator.of(SCHEMAS.stream().map(TagTypes::of).toList()).strict().validate(feature))
                    .extracting(MetaTagViolation::kind, MetaTagViolation::tag).containsExactly(tuple(Kind.UNKNOWN, "smoke"));
        }
    }

    @Test
    @DisplayName("Tag inheritance")
    void tagInheritance() {
        Feature feature = GHERKIN.expand(GHERKIN.parse("""
                # extended: true
                @Domain("Billing")
                Feature: Pricing

                  @RuleTag("Discounts")
                  Rule: Discounts stack

                    @Smoke @Issue("1") @Issue("2")
                    Scenario Outline: Discount for <kind>
                      Then the total is <total>

                      @FromExamples
                      Examples:
                        | kind   | total |
                        | member | 90    |
                """, null).get(0));
        Scenario scenario = feature.rules().get(0).scenarios().get(0);

        assertThat(scenario.name()).isEqualTo("Discount for member");
        assertThat(EffectiveTags.of(feature, scenario)).extracting(Tag::nameWithoutPrefix)
                .containsExactly("Domain", "RuleTag", "Smoke", "Issue", "Issue", "FromExamples");
        assertThat(GHERKIN.scenarios(List.of(feature), "@Domain AND @RuleTag AND @FromExamples AND @Issue(\"2\")"))
                .hasSize(1);
    }

    @Test
    @DisplayName("Multiple features per file")
    void multipleFeaturesPerFile() {
        List<Feature> features = GHERKIN.parse("""
                # extended: true
                Feature: Account Registration
                  Scenario: Successful registration
                    Given a new visitor
                    When they register with a valid email
                    Then the account is created

                Feature: Password Recovery
                  Scenario: Reset via verified email
                    Given a registered user
                    When they request a password reset
                    Then a reset link is emailed
                """, null);
        assertThat(features).extracting(Feature::name).containsExactly("Account Registration", "Password Recovery");
        assertThat(features).allSatisfy(feature -> {
            assertThat(feature.extended()).isTrue();
            assertThat(feature.scenarios()).singleElement()
                    .extracting(Scenario::steps, InstanceOfAssertFactories.LIST).hasSize(3);
        });

        List<Feature> switched = DefaultGherkin.builder().dialects(GherkinDialects.builtIn()).build().parse("""
                # extended: true
                Feature: Account Registration
                  Background:
                    Given a new visitor
                  Scenario: Successful registration
                    Then the account is created

                # language: pt
                @Dono(time = "contas")
                Funcionalidade: Recuperação de senha
                  Cenário: Pelo email
                    Então um link é enviado
                """, null);
        assertThat(switched).extracting(Feature::language).containsExactly("en", "pt");
        assertThat(switched).extracting(Feature::extended).containsExactly(true, true);
        assertThat(switched.get(1).tags()).containsExactly(Tag.of("Dono", Map.of("time", "contas")));
        assertThat(switched.get(1).background()).isNull();
    }

    /** A stand-in for a DocString language extension, reading the content types the doc lists for it. */
    record TestLanguage(String name, Set<String> contentTypes, List<String> validated) implements DocStringLanguage {

        @Override
        public List<DocStringProblem> validate(String content) {
            validated.add(name);
            return content.contains("oops") ? List.of(new DocStringProblem(1, name + " syntax error")) : List.of();
        }

        @Override
        public Optional<String> format(String content, int indent) {
            return Optional.of(" ".repeat(indent) + "<" + name + ">" + content.strip());
        }

        @Override
        public int priority() {
            return 0;
        }
    }

    @Test
    @DisplayName("DocString languages")
    void docStringLanguages() {
        List<String> validated = new ArrayList<>();
        Gherkin gherkin = DefaultGherkin.builder()
                .docStringLanguage(new TestLanguage("JSON", Set.of("json", "application/json"), validated))
                .docStringLanguage(new TestLanguage("XML", Set.of("xml", "html", "application/xml", "text/xml"), validated))
                .docStringLanguage(new TestLanguage("SQL", Set.of("sql", "application/sql", "text/sql"), validated))
                .expressions(ExtendedGherkinDocTest::testEngine)
                .build();
        Feature feature = gherkin.parse("""
                Feature: Api
                  Scenario: Posts
                    When the customer submits payment with payload:
                      \"\"\"Application/JSON
                      {"currency": "${currency}", "id": "#{#scenario.name}"}
                      \"\"\"
                    And the page is:
                      \"\"\" HTML
                      oops
                      \"\"\"
                    And the query is:
                      \"\"\"text/sql
                      SELECT '#{#scenario.name}'
                      \"\"\"
                    And the notes are:
                      \"\"\"yaml
                      oops: plain text
                      \"\"\"
                    And the letter is:
                      \"\"\"
                      oops, plain text too
                      \"\"\"
                """, null).get(0);

        assertThat(gherkin.docStringLanguages().find("JSON")).get().extracting(DocStringLanguage::contentTypes)
                .asInstanceOf(InstanceOfAssertFactories.COLLECTION).contains("json");
        assertThat(gherkin.validateDocStrings(List.of(feature)))
                .extracting(violation -> violation.line() + " " + violation.contentType() + ": " + violation.message())
                .containsExactly("9 HTML: XML syntax error");
        assertThat(validated).containsExactly("JSON", "XML", "SQL");
        assertThat(gherkin.write(List.of(feature)))
                .contains("      <JSON>{\"currency\"").contains("      <XML>oops").contains("      <SQL>SELECT")
                .contains("      oops: plain text").doesNotContain("<YAML>");
        List<StepNode> resolved = gherkin.interpolator().resolve(feature, context(Map.of("currency", "EUR")))
                .scenarios().get(0).steps();
        assertThat(resolved.get(0).docString().content()).isEqualTo("{\"currency\": \"EUR\", \"id\": \"Posts\"}");
        assertThat(resolved.get(2).docString().content()).isEqualTo("SELECT 'Posts'");
    }

    @Nested
    @DisplayName("Placeholders and expressions")
    class Values {

        private final ExpressionContext valuesContext = context(Map.of(
                "status", "PASSED", "cartTotal", 149.99, "staging.url", "https://staging", "isCI", true));
        private final Gherkin gherkin = DefaultGherkin.builder().expressions(ExtendedGherkinDocTest::testEngine).build();

        @Test
        void placeholders() {
            Feature parsed = gherkin.parse("""
                    Feature: Checkout
                      Rule: Payments
                        Scenario: Pays
                          Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
                          And the unknown "${unknown.key}"
                          And the names "${scenario.name}", "${feature.name}", "${rule.name}"
                          And the table:
                            | url            |
                            | ${staging.url} |
                    """, null).get(0);
            Feature feature = gherkin.interpolator().resolve(parsed, valuesContext);
            List<StepNode> steps = feature.rules().get(0).scenarios().get(0).steps();

            assertThat(steps.get(0).text()).isEqualTo("the payment gateway endpoint is \"https://sandbox.payments.internal\"");
            assertThat(steps.get(1).text()).isEqualTo("the unknown \"${unknown.key}\"");
            assertThat(steps.get(2).text()).isEqualTo("the names \"Pays\", \"Checkout\", \"Payments\"");
            assertThat(steps.get(3).dataTable().rows().get(1)).containsExactly("https://staging");
        }

        @Test
        void fromTheProjectsConfiguration() {
            Map<String, Object> entries = Map.of(
                    "gateway.url", "https://configured",
                    "checkout.currency", "EUR");
            ExpressionContext configContext = new ExpressionContext() {
                @Override
                public Optional<Object> variable(String name) {
                    return Optional.ofNullable(entries.get(name));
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
            Feature feature = gherkin.interpolator().resolve(gherkin.parse("""
                    Feature: Checkout
                      Scenario: Pays
                        Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
                        And the currency "${checkout.currency:USD}"
                    """, null).get(0), configContext);
            assertThat(feature.scenarios().get(0).steps()).extracting(StepNode::text).containsExactly(
                    "the payment gateway endpoint is \"https://configured\"", "the currency \"EUR\"");
        }

        @Test
        void nestedPlaceholdersAndQuotesHidingDelimiters() {
            ExpressionContext vars = context(Map.of("env", "staging", "service.staging.endpoint", "https://staging"));
            assertThat(gherkin.interpolator().resolve("${service.${env}.endpoint}", vars)).isEqualTo("https://staging");
            assertThat(gherkin.interpolator().resolve("#{'}'}", vars)).isEqualTo("}");

            Gherkin mustache = DefaultGherkin.builder()
                    .expressions(ExtendedGherkinDocTest::testEngine)
                    .valueSyntax(ValueSyntax.builder().placeholder("{{", "}}").placeholderDefault("|")
                            .expression("<%=", "%>").build())
                    .build();
            assertThat(mustache.interpolator().resolve("{{service.{{env}}.endpoint}}", vars)).isEqualTo("https://staging");
            assertThat(mustache.interpolator().resolve("<%= '%>' %>", vars)).isEqualTo("%>");
        }

        @Test
        void resolutionOrder() {
            Feature feature = gherkin.interpolator().resolve(gherkin.expand(gherkin.parse("""
                    Feature: Checkout
                      Scenario Outline: In <env>
                        Given the url "${<env>.url}" is #{'${<env>.url}' == 'https://staging'}

                        Examples:
                          | env     |
                          | staging |
                    """, null).get(0)), valuesContext);
            assertThat(feature.scenarios().get(0).steps().get(0).text())
                    .isEqualTo("the url \"https://staging\" is true");
        }

        @Test
        void expressionsAndTheirVariables() {
            Feature feature = gherkin.interpolator().resolve(gherkin.parse("""
                    Feature: Checkout
                      Rule: Payments
                        Scenario: Pays
                          Given a cart for customer "#{#scenario.name}" with total #{#cartTotal}
                          And "#{#feature.name}", "#{#rule.name}", "#{#status}", #{#isCI && #status == 'PASSED'}
                    """, null).get(0), valuesContext);
            List<StepNode> steps = feature.rules().get(0).scenarios().get(0).steps();

            assertThat(steps.get(0).text()).isEqualTo("a cart for customer \"Pays\" with total 149.99");
            assertThat(steps.get(1).text()).isEqualTo("\"Checkout\", \"Payments\", \"PASSED\", true");
        }

        @Test
        void inScenarioNames() {
            Feature feature = gherkin.interpolator().resolve(gherkin.expand(gherkin.parse("""
                    Feature: Checkout
                      Rule: Payments
                        Scenario: Pays on ${staging.url} in #{#feature.name}/#{#rule.name}
                          Given the name "#{#scenario.name}"
                        Scenario Outline: Pays in <env> with ${missing:defaults} #{#status}
                          Given the name "${scenario.name}"

                          Examples: In #{#status}
                            | env     |
                            | staging |
                    """, null).get(0)), valuesContext);
            Rule rule = feature.rules().get(0);
            Scenario plain = rule.scenarios().get(0);
            Scenario fromOutline = rule.scenarios().get(1);

            assertThat(plain.name()).isEqualTo("Pays on https://staging in Checkout/Payments");
            assertThat(plain.steps().get(0).text()).isEqualTo("the name \"Pays on https://staging in Checkout/Payments\"");
            assertThat(fromOutline.name()).isEqualTo("Pays in staging with defaults PASSED");
            assertThat(fromOutline.steps().get(0).text()).isEqualTo("the name \"Pays in staging with defaults PASSED\"");
        }

        @Test
        void inEveryNameWithTheElementsAroundIt() {
            Feature feature = gherkin.interpolator().resolve(gherkin.parse("""
                    Feature: Checkout #{#status} [#{#feature.name}]
                      Background: Cart for #{#feature.name}
                        Given a cart
                      Rule: Payments in #{#feature.name} [#{#rule.name}]
                        Scenario Outline: Pays in #{#rule.name}
                          Given <env>

                          Examples: In #{#scenario.name}
                            | env     |
                            | staging |
                    """, null).get(0), valuesContext);
            Rule rule = feature.rules().get(0);
            Scenario outline = rule.scenarios().get(0);

            assertThat(feature.name()).isEqualTo("Checkout PASSED []");
            assertThat(feature.background().name()).isEqualTo("Cart for Checkout PASSED []");
            assertThat(rule.name()).isEqualTo("Payments in Checkout PASSED [] []");
            assertThat(outline.name()).isEqualTo("Pays in Payments in Checkout PASSED [] []");
            assertThat(outline.examples().get(0).name()).isEqualTo("In Pays in Payments in Checkout PASSED [] []");
        }

        @Test
        void inBackgroundsForTheScenarioRunningThem() {
            Feature feature = gherkin.expand(gherkin.parse("""
                    Feature: Checkout
                      Background:
                        Given a cart named "#{#scenario.name}" for ${scenario.name}
                      Scenario: Refunds
                        Then nothing
                      Rule: Payments
                        Background:
                          Given the rule #{#rule.name} for #{#scenario.name}
                        Scenario Outline: Pays in <env>
                          Then the cart "Pays in <env>" is paid

                          Examples:
                            | env     |
                            | staging |
                    """, null).get(0));

            assertThat(gherkin.interpolator().steps(feature, feature.rules().get(0).scenarios().get(0), valuesContext))
                    .extracting(StepNode::text)
                    .containsExactly("a cart named \"Pays in staging\" for Pays in staging",
                            "the rule Payments for Pays in staging", "the cart \"Pays in staging\" is paid");
            assertThat(gherkin.interpolator().steps(feature, feature.scenarios().get(0), valuesContext))
                    .extracting(StepNode::text)
                    .containsExactly("a cart named \"Refunds\" for Refunds", "nothing");
            Assertions.assertThatIllegalArgumentException()
                    .isThrownBy(() -> gherkin.interpolator().steps(
                            feature, Scenario.builder().name("Other").build(), valuesContext));
        }

        @Test
        void inTagAttributes() {
            ExpressionContext ctx = context(Map.of("timeoutMs", 30000, "env", Map.of("target", "prod")));
            Feature feature = gherkin.interpolator().resolve(gherkin.parse("""
                    # extended: true
                    Feature: Checkout
                      @Environment("${env.target:staging}") @Region("${region:eu}") @Timeout("#{#timeoutMs}")
                      @Note("waits #{#timeoutMs} ms") @Owner(team = "#{#feature.name}")
                      Scenario: Pays by card
                        Given a cart
                    """, null).get(0), ctx);

            assertThat(feature.scenarios().get(0).tags()).containsExactly(Tag.of("Environment", "prod"),
                    Tag.of("Region", "eu"), Tag.of("Timeout", 30000), Tag.of("Note", "waits 30000 ms"),
                    Tag.of("Owner", Map.of("team", "Checkout")));
        }

        @Test
        void otherDelimiters() {
            Gherkin mustache = DefaultGherkin.builder()
                    .expressions(ExtendedGherkinDocTest::testEngine)
                    .valueSyntax(ValueSyntax.builder().placeholder("{{", "}}").placeholderDefault("|")
                            .expression("<%=", "%>").build())
                    .build();
            Feature feature = mustache.interpolator().resolve(mustache.parse("""
                    Feature: Checkout
                      Scenario: Pays
                        Given the payment gateway endpoint is "{{gateway.url|https://sandbox.payments.internal}}"
                        And a cart for customer "<%= #scenario.name %>"
                        And "${kept}" and "#{'kept'}"
                    """, null).get(0), valuesContext);
            List<StepNode> steps = feature.scenarios().get(0).steps();

            assertThat(steps).extracting(StepNode::text).containsExactly(
                    "the payment gateway endpoint is \"https://sandbox.payments.internal\"",
                    "a cart for customer \"Pays\"",
                    "\"${kept}\" and \"#{'kept'}\"");
            Gherkin placeholdersOnly = DefaultGherkin.builder()
                    .valueSyntax(ValueSyntax.builder().noExpressions().build()).build();
            assertThat(placeholdersOnly.interpolator().resolve("${missing:x} #{1}", valuesContext)).isEqualTo("x #{1}");
        }

        @Test
        void richerExpressionLanguages() {
            ExpressionEngine richer = new ExpressionEngine() {
                @Override
                public <T> Optional<T> evaluate(String expression, ExpressionContext ctx, Class<T> clazz) {
                    if (expression.startsWith("#isCI ?")) {
                        Object value = Boolean.TRUE.equals(ctx.variable("isCI").orElse(null)) ? 60 : 15;
                        return Optional.of(clazz.cast(value));
                    }
                    return testEngine(expression, ctx, clazz);
                }
            };
            Gherkin withRicher = DefaultGherkin.builder().expressions(richer).build();
            ExpressionContext ci = context(Map.of("isCI", true));

            assertThat(withRicher.interpolator().value("#{#isCI ? 60 : 15}", ci)).isEqualTo(60);
            assertThat(withRicher.interpolator().resolve(
                    withRicher.parse("# extended: true\n@Timeout(\"#{#isCI ? 60 : 15}\")\nFeature: x\n", null).get(0),
                    ci).tags()).containsExactly(Tag.of("Timeout", 60));
        }
    }

    @Test
    @DisplayName("Localized dialects")
    void localizedDialects() {
        Gherkin localized = DefaultGherkin.builder().dialects(GherkinDialects.builtIn()).build();
        Feature feature = localized.parse("""
                # extended: true
                # language: pt
                @TentarNovamente(3)
                Funcionalidade: Pagamento com cartão
                  Cenário: Pagamento aprovado
                    Dado um carrinho com total 149,99
                """, null).get(0);

        assertThat(feature.language()).isEqualTo("pt");
        assertThat(feature.scenarios().get(0).steps().get(0).keyword()).isEqualTo(StepKeyword.GIVEN);
        assertThat(TagBinder.find(ModelQueryTarget.of(feature), Retry.class)).get().extracting(Retry::maxAttempts).isEqualTo(3);
        assertThat(MetaTagValidator.of(SCHEMAS.stream().map(TagTypes::of).toList()).strict(true).validate(feature)).isEmpty();

        Feature spanish = localized.parse("""
                # extended: true
                # language: es
                @Reintentar(2)
                Característica: Pago
                  Escenario: Aprobado
                    Dado un carrito
                    Entonces se paga
                """, null).get(0);
        assertThat(spanish.language()).isEqualTo("es");
        assertThat(spanish.scenarios().get(0).steps()).extracting(StepNode::keyword)
                .containsExactly(StepKeyword.GIVEN, StepKeyword.THEN);
        assertThat(TagBinder.find(ModelQueryTarget.of(spanish), Retry.class)).get().extracting(Retry::maxAttempts).isEqualTo(2);
    }

    @Test
    @DisplayName("Querying specifications")
    void queryingSpecifications() {
        List<Feature> features = GHERKIN.parse("""
                # extended: true
                @Owner(team = "checkout-core", tier = 2)
                Feature: Checkout
                  @Smoke @Retry(maxAttempts = 3, reason = "network flake")
                  @Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = LIMITED }])
                  @Audit(by = { id = U100, role = 'admin' })
                  @Issues([{ "101" }, { "102" }])
                  Scenario: Pays by card
                    Given a card

                  @smoke @wip @Retry(critical = true)
                  Scenario Outline: Pays by <method>
                    Given a <method>
                    Examples:
                      | method |
                      | voucher |
                """.stripTrailing() + "\n", null).stream()
                .map(feature -> feature.toBuilder().sourceUri(URI.create("file:/repo/billing/checkout.feature")).build())
                .toList();

        assertThat(names(features, "@Smoke AND @Retry(maxAttempts >= 2 OR critical = true) AND NOT @wip"))
                .containsExactly("Pays by card");
        assertThat(names(features, "@Retry(maxAttempts >= 4 OR critical = true)"))
                .containsExactly("Pays by <method>");
        assertThat(names(features, "@smoke feature:Checkout file:**/billing/** and not is:outline"))
                .containsExactly("Pays by card");
        assertThat(names(features, "@Owner(team = \"checkout-core\", tier <= 2) OR @Retry(reason ~= \"^net\")"))
                .containsExactly("Pays by card", "Pays by <method>");
        assertThat(names(features, "@Audit(by.role = admin) AND @Audit(by = { id = U100, role = admin })"))
                .containsExactly("Pays by card");
        assertThat(names(features, "@Owners({ name = Julia AND (access = FULL OR access = LIMITED) }) AND @Issues({ \"101\" })"))
                .containsExactly("Pays by card");
        assertThat(names(features, "@Owners({ name = Julia AND access = FULL })")).isEmpty();
        assertThat(names(features, "@Owners({ NOT access = FULL })")).containsExactly("Pays by card");
        assertThat(names(features, "NOT @Owners({ access = FULL })")).containsExactly("Pays by <method>");
        assertThat(names(features, "@Owners(NOT { access = FULL })")).isEmpty();
        assertThat(names(features, "is:outline")).containsExactly("Pays by <method>");
        assertThat(names(features, "scenario:\"Pays by *\" && !step:\"a card\"")).containsExactly("Pays by <method>");
        assertThat(names(features, "rule:* || (card)")).containsExactly("Pays by card");
        assertThat(names(features, "\"Pays by card\"")).containsExactly("Pays by card");
    }

    private static List<String> names(List<Feature> features, String query) {
        return GHERKIN.scenarios(features, query).stream().map(Scenario::name).toList();
    }

    @Test
    @DisplayName("Complete example")
    void completeExample() {
        AtomicReference<String> keyFor = new AtomicReference<>();
        ExpressionEngine withBeans = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext ctx, Class<T> clazz) {
                if (expression.startsWith("@idGenerator.nextKey(")) {
                    String scenarioName = ctx.variable("scenario").map(s -> ((Scenario) s).name()).orElseThrow();
                    keyFor.set(scenarioName);
                    return Optional.of(clazz.cast(ctx.bean("idGenerator").orElse("key-1")));
                }
                return testEngine(expression, ctx, clazz);
            }
        };
        Gherkin gherkin = DefaultGherkin.builder().expressions(withBeans).build();
        Feature feature = gherkin.parse(COMPLETE_EXAMPLE, null).get(0);

        assertThat(feature.description()).startsWith("As a shopper");
        assertThat(MetaTagValidator.of(SCHEMAS.stream().map(TagTypes::of).toList()).strict(true).validate(feature)).isEmpty();

        Feature resolved = gherkin.interpolator().resolve(gherkin.expand(feature), context(Map.of()));
        assertThat(resolved.background().steps().get(0).text())
                .isEqualTo("the payment gateway endpoint is \"https://sandbox.payments.internal\"");
        Scenario scenario = resolved.scenarios().get(0);
        assertThat(scenario.steps().get(0).text())
                .isEqualTo("a cart for customer \"Recover from a single gateway timeout\" with total 149.99");
        assertThat(scenario.steps().get(2).docString().content())
                .contains("\"currency\": \"USD\"").contains("\"idempotencyKey\": \"key-1\"");
        assertThat(keyFor.get()).isEqualTo("Recover from a single gateway timeout");
        assertThat(TagBinder.find(ModelQueryTarget.of(resolved, scenario), Issues.class)).get()
                .extracting(issues -> issues.value().length).isEqualTo(2);
        assertThat(gherkin.parse(gherkin.write(List.of(feature)), null).get(0).scenarios().get(0).tags())
                .isEqualTo(feature.scenarios().get(0).tags());
    }

    private static final String COMPLETE_EXAMPLE = """
            # extended: true
            # language: en
            @Epic("Payments")
            @Owner(
              team = "checkout-core",
              slack = "#payments-alerts",
              tier = 1
            )
            Feature: Resilient Card Checkout
              As a shopper
              I want card payments to recover from transient gateway timeouts
              So that my order completes reliably

              Background:
                Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
                And the gateway health check is active

              @Smoke
              @Jira("PAY-402")
              @Issues([{ "101" }, { "102" }])
              @Retry(maxAttempts = 3, delayMs = 250)
              @Timeout(30000)
              @Environments(["staging", "prod"])
              Scenario: Recover from a single gateway timeout
                Given a cart for customer "#{#scenario.name}" with total 149.99
                And the following payment items:
                  | sku       | quantity | unitPrice |
                  | SUB-PRO-1 | 1        | 149.99    |
                When the customer submits payment with payload:
                  \"\"\"json
                  {
                    "currency": "${checkout.currency:USD}",
                    "amount": 149.99,
                    "idempotencyKey": "#{@idGenerator.nextKey(#scenario.name)}"
                  }
                  \"\"\"
                Then the payment status should be "AUTHORIZED"
                And the audit log should record attempt count 2
            """;
}
