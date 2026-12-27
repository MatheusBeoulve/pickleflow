package io.github.pickleflow.gherkin;

import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation.Kind;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.gherkin.model.testing.TagLookup;
import io.github.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.INT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.LONG;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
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

    // ------------------------------------------------------------------------------------------------
    // Schemas the examples use
    // ------------------------------------------------------------------------------------------------

    private static final TagType RETRY = tagType("Retry")
            .aliases("TentarNovamente", "Reintentar")
            .targets(MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO)
            .attribute("delayMs", AttributeType.of(LONG), 0L)
            .attribute("maxAttempts", AttributeType.of(INT), 3, "value")
            .attribute("reason", AttributeType.of(STRING), "")
            .attribute("value", AttributeType.of(INT), 3, "maxAttempts")
            .build();

    private static final TagType ISSUE = tagType("Issue")
            .repeatable()
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType ISSUES = tagType("Issues")
            .attribute("value", AttributeType.tagOf("Issue", ISSUE).arrayOf())
            .build();

    private static final TagType EPIC = tagType("Epic")
            .description("The business epic a feature belongs to")
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType OWNER = tagType("Owner")
            .description("The team owning a feature")
            .targets(MetaTarget.FEATURE)
            .attribute("slack", AttributeType.of(STRING), "")
            .attribute("team", AttributeType.of(STRING))
            .attribute("tier", AttributeType.of(INT), 3)
            .build();

    private static final TagType TIMEOUT = tagType("Timeout")
            .attribute("value", AttributeType.of(LONG), 10000L)
            .build();

    private static final TagType ENVIRONMENTS = tagType("Environments")
            .attribute("value", AttributeType.of(STRING).arrayOf())
            .build();

    private static final TagType JIRA = tagType("Jira")
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType USER = tagType("User")
            .attribute("id", AttributeType.of(STRING))
            .attribute("role", AttributeType.of(STRING))
            .build();

    private static final TagType AUDIT = tagType("Audit")
            .attribute("by", AttributeType.tagOf("User", USER))
            .build();

    private static final TagType TEAM = tagType("Team")
            .deprecated("use @Owner")
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType RESOURCE_LOCK = tagType("ResourceLock")
            .repeatable()
            .attribute("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")), "WRITE")
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final List<TagType> SCHEMAS = List.of(EPIC, OWNER, RETRY, TIMEOUT, ISSUE, ISSUES, ENVIRONMENTS, JIRA,
            USER, AUDIT, TEAM, RESOURCE_LOCK);

    /** The attempts a {@code @Retry} gives, under either name its attribute has. */
    private static Object attempts(Map<String, Object> retry) {
        return retry.containsKey("maxAttempts") ? retry.get("maxAttempts") : retry.get("value");
    }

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
            assertThat(TagValues.values(RESOURCE_LOCK, lock)).containsEntry("mode", "READ");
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
            assertThat(OWNER.name()).isEqualTo("Owner");
            assertThat(OWNER.description())
                    .isEqualTo("The team owning a feature");

            assertThat(TagValues.values(OWNER, tag("@Owner(team = \"core\")"))).containsExactly(entry("team", "core"));
            assertThat(OWNER.attributes()).extracting(TagAttribute::name, TagAttribute::defaultValue)
                    .contains(tuple("tier", 3), tuple("slack", ""));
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

            assertThat(MetaTagValidator.of(SCHEMAS).validate(feature))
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
            assertThat(TagLookup.nearest(ModelQueryTarget.of(feature), OWNER)).get().extracting(owner -> owner.get("tier"))
                    .isEqualTo(1);
            assertThat(GHERKIN.scenarios(List.of(feature), "@Owner(tier <= 2)")).hasSize(1);
            assertThat(GHERKIN.scenarios(List.of(feature), "@Owner(tier > 2)")).isEmpty();
        }

        private static final TagType MEMBER = tagType("Member")
                .attribute("access", AttributeType.enumOf("Access", List.of("FULL", "LIMITED")), "LIMITED")
                .attribute("name", AttributeType.of(STRING))
                .build();

        private static final TagType MEMBERS = tagType("Members")
                .attribute("value", AttributeType.tagOf("Member", MEMBER).arrayOf())
                .build();

        @Test
        void nestedObjectLiterals() {
            Feature feature = DefaultGherkin.standard().parse("""
                    # extended: true
                    @Members([
                      { name = 'Roberto da Silva', access = FULL },
                      { name = "Julia", access = "LIMITED" }
                    ])
                    Feature: Access
                      Scenario: Check
                        Given a user
                    """, null).get(0);
            assertThat(MetaTagValidator.of(List.of(MEMBERS)).validate(feature)).isEmpty();
            assertThat(TagValues.values(MEMBERS, feature.tags().get(0))).containsExactly(entry("value", List.of(
                    Map.of("name", "Roberto da Silva", "access", "FULL"),
                    Map.of("name", "Julia", "access", "LIMITED"))));
        }

        @Test
        void attributeAliases() {
            assertThat(attempts(TagValues.values(RETRY, tag("@Retry(3)")))).isEqualTo(3)
                    .isEqualTo(attempts(TagValues.values(RETRY, tag("@Retry(maxAttempts = 3)"))));
            assertThat(RETRY.attributes()).extracting(TagAttribute::name, TagAttribute::aliases)
                    .contains(tuple("maxAttempts", List.of("value")), tuple("value", List.of("maxAttempts")));
        }

        @Test
        void strictTags() {
            Feature feature = GHERKIN.parse("# extended: true\n@Epic(\"Payments\") @smoke\nFeature: x\n", null).get(0);
            assertThat(MetaTagValidator.of(SCHEMAS).validate(feature)).isEmpty();
            assertThat(MetaTagValidator.of(SCHEMAS).strict().validate(feature))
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

        List<Feature> switched = DefaultGherkin.builder().dialects(TestDialects.all()).build().parse("""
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
                .build();
        Feature feature = gherkin.parse("""
                Feature: Api
                  Scenario: Posts
                    When the customer submits payment with payload:
                      \"\"\"Application/JSON
                      {"currency": "EUR", "id": "Posts"}
                      \"\"\"
                    And the page is:
                      \"\"\" HTML
                      oops
                      \"\"\"
                    And the query is:
                      \"\"\"text/sql
                      SELECT 'Posts'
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
        List<StepNode> resolved = feature.scenarios().get(0).steps();
        assertThat(resolved.get(0).docString().content()).isEqualTo("{\"currency\": \"EUR\", \"id\": \"Posts\"}");
        assertThat(resolved.get(2).docString().content()).isEqualTo("SELECT 'Posts'");
    }

    @Test
    @DisplayName("Localized dialects")
    void localizedDialects() {
        Gherkin localized = DefaultGherkin.builder().dialects(TestDialects.all()).build();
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
        assertThat(TagLookup.nearest(ModelQueryTarget.of(feature), RETRY)).get().extracting(ExtendedGherkinDocTest::attempts)
                .isEqualTo(3);
        assertThat(MetaTagValidator.of(SCHEMAS).strict(true).validate(feature)).isEmpty();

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
        assertThat(TagLookup.nearest(ModelQueryTarget.of(spanish), RETRY)).get().extracting(ExtendedGherkinDocTest::attempts)
                .isEqualTo(2);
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
        Gherkin gherkin = DefaultGherkin.standard();
        Feature feature = gherkin.parse(COMPLETE_EXAMPLE, null).get(0);

        assertThat(feature.description()).startsWith("  As a shopper");
        assertThat(MetaTagValidator.of(SCHEMAS).strict(true).validate(feature)).isEmpty();

        Feature resolved = gherkin.expand(feature);
        assertThat(resolved.background().steps().get(0).text())
                .isEqualTo("the payment gateway endpoint is \"https://sandbox.payments.internal\"");
        Scenario scenario = resolved.scenarios().get(0);
        assertThat(scenario.steps().get(0).text())
                .isEqualTo("a cart for customer \"Ada Lovelace\" with total 149.99");
        assertThat(scenario.steps().get(2).docString().content())
                .contains("\"currency\": \"USD\"").contains("\"idempotencyKey\": \"PAY-402-1\"");
        assertThat(TagLookup.nearest(ModelQueryTarget.of(resolved, scenario), ISSUES)).get()
                .extracting(issues -> issues.get("value"), InstanceOfAssertFactories.LIST).hasSize(2);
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
                Given the payment gateway endpoint is "https://sandbox.payments.internal"
                And the gateway health check is active

              @Smoke
              @Jira("PAY-402")
              @Issues([{ "101" }, { "102" }])
              @Retry(maxAttempts = 3, delayMs = 250)
              @Timeout(30000)
              @Environments(["staging", "prod"])
              Scenario: Recover from a single gateway timeout
                Given a cart for customer "Ada Lovelace" with total 149.99
                And the following payment items:
                  | sku       | quantity | unitPrice |
                  | SUB-PRO-1 | 1        | 149.99    |
                When the customer submits payment with payload:
                  \"\"\"json
                  {
                    "currency": "USD",
                    "amount": 149.99,
                    "idempotencyKey": "PAY-402-1"
                  }
                  \"\"\"
                Then the payment status should be "AUTHORIZED"
                And the audit log should record attempt count 2
            """;
}
