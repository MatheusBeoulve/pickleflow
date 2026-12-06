package io.pickleflow.gherkin.syntax;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.jvm.TagBinder;
import io.pickleflow.gherkin.jvm.TagTypes;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.Word;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.syntax.tag.TagNodes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Checks, section by section and with its own examples, that the syntax module gives editors and language servers
 * what {@code docs/extended-gherkin.md} describes, from text alone and with no feature model: the model's side is
 * {@code ExtendedGherkinDocTest} in {@code pickleflow-gherkin}.
 */
@DisplayName("docs/extended-gherkin.md, as editors read it")
class ExtendedGherkinSyntaxDocTest {

    // ------------------------------------------------------------------------------------------------
    // Schemas the examples use
    // ------------------------------------------------------------------------------------------------

    @Meta(description = "The business epic a feature belongs to")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Epic {
        String value();
    }

    @Meta(description = "The team owning a feature", targets = MetaTarget.FEATURE)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Owner {
        String team();

        String slack() default "";

        int tier() default 3;
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO}, aliases = {"TentarNovamente", "Reintentar"})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Retry {
        @AliasFor(attribute = "maxAttempts")
        int value() default 3;

        @AliasFor(attribute = "value")
        int maxAttempts() default 3;

        long delayMs() default 0L;

        String reason() default "";
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Timeout {
        long value() default 10000L;
    }

    @Meta(repeatable = true)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Issue {
        String value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Issues {
        Issue[] value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Environments {
        String[] value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Jira {
        String value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface User {
        String id();

        String role();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Audit {
        User by();
    }

    @Meta(repeatable = true)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface ResourceLock {
        enum Mode { READ, WRITE }

        String value();

        Mode mode() default Mode.WRITE;
    }

    @Meta(deprecatedReason = "use @Owner")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Team {
        String value();
    }

    private static final List<Class<? extends Annotation>> SCHEMAS = List.of(Epic.class, Owner.class, Retry.class,
            Timeout.class, Issue.class, Issues.class, Environments.class, Jira.class, User.class, Audit.class, Team.class,
            ResourceLock.class);

    /** A stand-in for a DocString language extension, reading the content types the doc lists for it. */
    record TestLanguage(String name, Set<String> contentTypes) implements DocStringLanguage {
        @Override
        public List<DocStringProblem> validate(String content) {
            return content.contains("oops") ? List.of(new DocStringProblem(1, name + " syntax error")) : List.of();
        }

        @Override
        public Optional<String> format(String content, int indent) {
            return Optional.empty();
        }

        @Override
        public int priority() {
            return 0;
        }
    }

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder()
            .dialects(GherkinDialects.builtIn())
            .tagTypes(SCHEMAS.stream().map(TagTypes::of).toList()).docStringLanguages(DocStringLanguages.of(
                    new TestLanguage("JSON", Set.of("json", "application/json")),
                    new TestLanguage("XML", Set.of("xml", "html", "application/xml", "text/xml")),
                    new TestLanguage("SQL", Set.of("sql", "application/sql", "text/sql"))))
            .build();

    private static SyntaxTree parse(String text) {
        SyntaxTree tree = LANGUAGE.parse(text);
        assertThat(tree.errors()).as("syntax problems of\n%s", text).isEmpty();
        return tree;
    }

    private static SyntaxNode feature(SyntaxTree tree) {
        return tree.root().nodes(NodeKind.FEATURE).get(0);
    }

    /** The tags of an element node, as the model reads them. */
    private static List<Tag> tags(SyntaxTree tree, SyntaxNode element) {
        List<Tag> tags = new ArrayList<>();
        element.nodes(NodeKind.TAGS)
                .forEach(block -> block.nodes(NodeKind.TAG).forEach(tag -> tags.add(TagNodes.tag(tree, tag))));
        return tags;
    }

    private static Tag tag(String text) {
        SyntaxTree tree = parse("# extended: true\n" + text + "\nFeature: x\n");
        return tags(tree, feature(tree)).get(0);
    }

    private static List<String> marked(String text, List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(d -> d.problem() + " " + text.substring(d.offset(), d.end())).toList();
    }

    // ------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("File header")
    void fileHeader() {
        SyntaxTree tree = parse("# extended: true\n# language: en\nFeature: Checkout\n");
        assertThat(tree.extended(feature(tree))).isTrue();
        assertThat(tree.dialect(feature(tree))).isEqualTo(GherkinDialect.ENGLISH);
        assertThat(tree.root().tokens()).filteredOn(token -> token.kind() == TokenKind.DIRECTIVE).hasSize(2);
        SyntaxTree plain = parse("Feature: Checkout\n");
        assertThat(plain.extended(feature(plain))).isFalse();

        SyntaxTree late = parse("Feature: Checkout\n  # extended: true\n  @Retry(3)\n  Scenario: Pays\n    Given a cart\n");
        assertThat(late.extended(feature(late))).isFalse();
        SyntaxNode scenario = feature(late).nodes(NodeKind.SCENARIO).get(0);
        assertThat(tags(late, scenario)).extracting(Tag::name).containsExactly("@Retry(3)");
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
            assertThat(tag("@Retry(reason = \"flaky \\\"external\\\" service\")").attribute("reason"))
                    .contains("flaky \"external\" service");
            assertThat(tag("@ResourceLock(value = \"payments-db\", mode = READ)").attributes())
                    .containsEntry("mode", new Word("READ"));
            assertThat(tag("@Flags(on = true, ratio = 1.5)").attributes())
                    .containsEntry("on", true).containsEntry("ratio", new BigDecimal("1.5"));
            assertThat(LANGUAGE.parse("# extended: true\n@Audit(by = null)\nFeature: x\n").errors())
                    .extracting(Diagnostic::problem).containsExactly(Problem.NULL_VALUE);
            assertThat(LANGUAGE.parse("# extended: true\n@Issues({ \"1\", \"2\" })\nFeature: x\n").errors())
                    .extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);
            assertThat(LANGUAGE.parse("# extended: true\n@Audit(by = @User(id = \"U100\"))\nFeature: x\n").errors())
                    .extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);
            assertThat(LANGUAGE.parse("# extended: true\n@Owners([@Person(name = \"A\")])\nFeature: x\n").errors())
                    .extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);
        }

        @Test
        void structuredForEditors() {
            SyntaxTree tree = parse("# extended: true\n@Audit(by = { id = \"U100\" }, tags = [READ, 2])\nFeature: x\n");
            SyntaxNode audit = feature(tree).node(NodeKind.TAGS).node(NodeKind.TAG);
            List<SyntaxNode> attributes = audit.node(NodeKind.ARGUMENTS).nodes(NodeKind.ATTRIBUTE);
            assertThat(attributes).extracting(attribute -> attribute.token(TokenKind.WORD).text()).containsExactly("by", "tags");
            assertThat(attributes.get(0).node(NodeKind.OBJECT).node(NodeKind.ATTRIBUTE).token(TokenKind.WORD).text())
                    .isEqualTo("id");
            assertThat(attributes.get(1).node(NodeKind.LIST).tokens()).extracting(SyntaxToken::kind)
                    .contains(TokenKind.WORD, TokenKind.NUMBER);
        }

        @Test
        void onEveryKindOfElement() {
            SyntaxTree tree = parse("""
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
                    """);
            SyntaxNode rule = feature(tree).node(NodeKind.RULE);
            SyntaxNode outline = rule.node(NodeKind.SCENARIO);
            assertThat(tags(tree, feature(tree))).containsExactly(Tag.of("F", 1));
            assertThat(tags(tree, rule)).containsExactly(Tag.of("R", 1));
            assertThat(tags(tree, outline)).containsExactly(Tag.of("S", 1));
            assertThat(tags(tree, outline.node(NodeKind.EXAMPLES))).containsExactly(Tag.of("E", 1));
        }

        @Test
        void multilineTags() {
            String text = """
                    # extended: true
                    @Owner(
                      team = "checkout-core",
                      slack = "#payments-alerts",
                      tier = 1
                    )
                    Feature: Resilient Card Checkout
                    """;
            SyntaxTree tree = parse(text);
            SyntaxNode owner = feature(tree).node(NodeKind.TAGS).node(NodeKind.TAG);
            assertThat(tree.line(owner.offset())).isEqualTo(2);
            assertThat(tree.line(owner.end())).isEqualTo(6);
            assertThat(tags(tree, feature(tree))).containsExactly(
                    Tag.of("Owner", Map.of("team", "checkout-core", "slack", "#payments-alerts", "tier", 1)));
        }
    }

    @Nested
    @DisplayName("Tag schemas")
    class TagSchemas {

        @Test
        void shownWhileWriting() {
            TagType owner = LANGUAGE.tagType("@owner").orElseThrow();
            assertThat(owner).isEqualTo(TagTypes.of(Owner.class));
            assertThat(owner.description()).isEqualTo("The team owning a feature");
            assertThat(owner.targets()).containsExactly(MetaTarget.FEATURE);
            assertThat(owner.attributes())
                    .extracting(TagAttribute::name, attribute -> attribute.type().written(), TagAttribute::required,
                            TagAttribute::defaultValue)
                    .containsExactlyInAnyOrder(tuple("team", "String", true, null), tuple("slack", "String", false, ""),
                            tuple("tier", "int", false, 3));
            assertThat(LANGUAGE.tagType("Reintentar")).contains(TagTypes.of(Retry.class));
            assertThat(LANGUAGE.tagType("smoke")).isEmpty();
        }

        @Test
        void reportedWhileWriting() {
            String text = """
                    # extended: true
                    @Owner(team = "core", colour = "red") @Team("core")
                    Feature: Checkout
                      @Owner(team = "core") @Epic @Issue("1") @Issue("2") @Jira("A") @Jira("B")
                      Scenario: Pays
                        Given a cart
                      @Timeout(value = "soon")
                      Scenario: Refunds
                        Given a payment
                          | broken
                    """;
            SyntaxTree tree = LANGUAGE.parse(text);
            assertThat(marked(text, LANGUAGE.diagnostics(tree))).containsExactly(
                    "META_TAG_UNKNOWN_ATTRIBUTE @Owner(team = \"core\", colour = \"red\")",
                    "META_TAG_DEPRECATED @Team(\"core\")",
                    "META_TAG_NOT_ALLOWED_HERE @Owner(team = \"core\")",
                    "META_TAG_ATTRIBUTE_MISSING @Epic",
                    "META_TAG_REPEATED @Jira(\"B\")",
                    "META_TAG_ATTRIBUTE_INVALID \"soon\"",
                    "ROW_NOT_CLOSED | broken");
            Diagnostic unknown = LANGUAGE.diagnostics(tree).get(0);
            assertThat(unknown.arguments()).containsEntry("tag", "Owner").containsEntry("attribute", "colour");
            Diagnostic wrongType = LANGUAGE.diagnostics(tree).get(5);
            assertThat(wrongType.arguments()).containsEntry("attribute", "value").containsEntry("expected", "long")
                    .containsEntry("found", "soon");
            assertThat(wrongType.message()).isEqualTo("Attribute 'value' of @Timeout must be long: 'soon' is not a number");
        }

        @Test
        void attributeAliases() {
            String text = "# extended: true\n@Retry(3)\nFeature: a\n\n@Retry(maxAttempts = 3)\nFeature: b\n";
            SyntaxTree tree = parse(text);
            assertThat(LANGUAGE.diagnostics(tree)).isEmpty();
            List<Retry> retries = tree.root().nodes(NodeKind.FEATURE).stream()
                    .map(feature -> TagBinder.bind(Retry.class, tags(tree, feature).get(0))).toList();
            assertThat(retries).extracting(Retry::maxAttempts).containsExactly(3, 3);

            String conflicting = "# extended: true\n@Retry(value = 2, maxAttempts = 5)\nFeature: conflict\n";
            assertThat(LANGUAGE.diagnostics(parse(conflicting)))
                    .extracting(Diagnostic::problem)
                    .containsExactly(Problem.META_TAG_INVALID);
        }

        @Test
        void runtimeExpressionsInTypedTagAttributesDeferValidation() {
            String text = """
                    # extended: true
                    @Timeout("#{#timeoutMs}")
                    Feature: Dynamic timeout
                      @Retry(maxAttempts = "${retry.max:3}")
                      Scenario: Dynamic retry
                        Given a cart
                    """;
            assertThat(LANGUAGE.diagnostics(parse(text))).isEmpty();
        }

        @Meta
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Person {
            enum Access { FULL, LIMITED }

            String name();

            Access access() default Access.LIMITED;
        }

        @Meta
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Owners {
            Person[] value();
        }

        @Test
        void nestedObjectLiterals() {
            GherkinLanguage ownersLanguage = GherkinLanguage.builder()
                    .tagTypes(List.of(TagTypes.of(Owners.class)))
                    .strictTags(true)
                    .build();
            String ok = """
                    # extended: true
                    @Owners([
                      { name = 'Roberto da Silva', access = FULL },
                      { name = Julia, access = "LIMITED" }
                    ])
                    Feature: Access
                    """;
            SyntaxTree tree = ownersLanguage.parse(ok);
            assertThat(ownersLanguage.diagnostics(tree)).isEmpty();

            String bad = """
                    # extended: true
                    @Owners([{ name = Julia, access = INVALID }])
                    Feature: Access
                    """;
            assertThat(ownersLanguage.diagnostics(ownersLanguage.parse(bad)))
                    .extracting(Diagnostic::problem)
                    .containsExactly(Problem.META_TAG_ATTRIBUTE_INVALID);
        }

        @Test
        void strictTags() {
            String text = "# extended: true\n@Epic(value = \"Payments\", extra = 1) @smoke @Unknown(1)\nFeature: x\n";
            assertThat(LANGUAGE.diagnostics(parse(text))).extracting(Diagnostic::problem)
                    .containsExactly(Problem.META_TAG_UNKNOWN_ATTRIBUTE);
            GherkinLanguage strictError = LANGUAGE.toBuilder().strictTags(false).build();
            assertThat(strictError.diagnostics(strictError.parse(text)))
                    .extracting(Diagnostic::problem, Diagnostic::severity)
                    .containsExactly(
                            tuple(Problem.META_TAG_UNKNOWN_ATTRIBUTE, Diagnostic.Severity.ERROR),
                            tuple(Problem.META_TAG_UNKNOWN, Diagnostic.Severity.ERROR),
                            tuple(Problem.META_TAG_UNKNOWN, Diagnostic.Severity.ERROR));
            GherkinLanguage strictWarning = LANGUAGE.toBuilder().strictTags(false, Diagnostic.Severity.WARNING).build();
            assertThat(strictWarning.diagnostics(strictWarning.parse(text)))
                    .extracting(Diagnostic::problem, Diagnostic::severity)
                    .containsExactly(
                            tuple(Problem.META_TAG_UNKNOWN_ATTRIBUTE, Diagnostic.Severity.WARNING),
                            tuple(Problem.META_TAG_UNKNOWN, Diagnostic.Severity.WARNING),
                            tuple(Problem.META_TAG_UNKNOWN, Diagnostic.Severity.WARNING));
            GherkinLanguage flagsAllowed = LANGUAGE.toBuilder().strictTags(true, Diagnostic.Severity.WARNING).build();
            assertThat(flagsAllowed.diagnostics(flagsAllowed.parse(text)))
                    .extracting(Diagnostic::problem, Diagnostic::severity)
                    .containsExactly(
                            tuple(Problem.META_TAG_UNKNOWN_ATTRIBUTE, Diagnostic.Severity.WARNING),
                            tuple(Problem.META_TAG_UNKNOWN, Diagnostic.Severity.WARNING));
        }
    }

    @Test
    @DisplayName("Tag inheritance")
    void tagInheritance() {
        SyntaxTree tree = parse("""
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
                """);
        int smoke = tree.text().indexOf("@Smoke");
        assertThat(tree.nodesAt(smoke)).extracting(SyntaxNode::kind).containsExactly(NodeKind.FILE, NodeKind.FEATURE,
                NodeKind.RULE, NodeKind.SCENARIO, NodeKind.TAGS, NodeKind.TAG);
        List<String> enclosing = new ArrayList<>();
        for (SyntaxNode node : tree.nodesAt(tree.text().indexOf("member"))) {
            tags(tree, node).forEach(tag -> enclosing.add(tag.nameWithoutPrefix()));
        }
        assertThat(enclosing).containsExactly("Domain", "RuleTag", "Smoke", "Issue", "Issue", "FromExamples");
        assertThat(LANGUAGE.diagnostics(tree)).isEmpty();
    }

    @Test
    @DisplayName("Multiple features per file")
    void multipleFeaturesPerFile() {
        SyntaxTree tree = parse("""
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
                """);
        List<SyntaxNode> features = tree.root().nodes(NodeKind.FEATURE);
        assertThat(features).extracting(feature -> feature.token(TokenKind.NAME).text())
                .containsExactly("Account Registration", "Recuperação de senha");
        assertThat(features).extracting(tree::dialect).containsExactly(GherkinDialect.ENGLISH, GherkinDialect.PORTUGUESE);
        assertThat(features).extracting(tree::extended).containsExactly(true, true);
        assertThat(features.get(0).node(NodeKind.BACKGROUND)).isNotNull();
        assertThat(features.get(1).node(NodeKind.BACKGROUND)).isNull();
        assertThat(tags(tree, features.get(1))).containsExactly(Tag.of("Dono", Map.of("time", "contas")));
    }

    @Test
    @DisplayName("DocString languages")
    void docStringLanguages() {
        String text = """
                Feature: Api
                  Scenario: Posts
                    When the customer submits payment with payload:
                      \"\"\"Application/JSON
                      {"currency": "${currency}"}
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
                """;
        SyntaxTree tree = parse(text);
        List<DocStringInjection> injections = LANGUAGE.docStrings(tree);
        assertThat(injections).extracting(DocStringInjection::contentType)
                .containsExactly("Application/JSON", "HTML", "text/sql", "yaml", null);
        assertThat(injections).extracting(i -> i.language() instanceof TestLanguage language ? language.name() : null)
                .containsExactly("JSON", "XML", "SQL", null, null);
        DocStringInjection json = injections.get(0);
        assertThat(json.content()).isEqualTo("{\"currency\": \"${currency}\"}");
        assertThat(text.substring(json.ranges().get(0).offset(), json.ranges().get(0).end())).isEqualTo(json.content());

        assertThat(marked(text, LANGUAGE.diagnostics(tree))).containsExactly("DOCSTRING_INVALID oops");
        assertThat(LANGUAGE.diagnostics(tree).get(0).arguments())
                .containsEntry("contentType", "HTML").containsEntry("reason", "XML syntax error");
        assertThat(LANGUAGE.values(tree)).extracting(span -> text.substring(span.start(), span.end()))
                .containsExactly("${currency}", "#{#scenario.name}");
    }

    @Nested
    @DisplayName("Placeholders and expressions")
    class Values {

        private List<String> values(GherkinLanguage language, String text) {
            return language.values(language.parse(text)).stream()
                    .map(span -> span.kind() + " " + text.substring(span.start(), span.end())).toList();
        }

        @Test
        void placeholdersInNamesStepsCellsDocStringsAndTagAttributes() {
            String text = """
                    # extended: true
                    @Environment("${env.target:staging}")
                    Feature: Pays on ${env.target:staging}
                      Scenario: In ${region}
                        Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
                        And the table:
                          | url            |
                          | ${staging.url} |
                        And the body:
                          \"\"\"
                          ${service.${env}.endpoint}
                          \"\"\"
                    """;
            assertThat(values(LANGUAGE, text)).containsExactly("PLACEHOLDER ${env.target:staging}",
                    "PLACEHOLDER ${env.target:staging}", "PLACEHOLDER ${region}",
                    "PLACEHOLDER ${gateway.url:https://sandbox.payments.internal}", "PLACEHOLDER ${staging.url}",
                    "PLACEHOLDER ${service.${env}.endpoint}");
            ValueSpan gateway = LANGUAGE.values(LANGUAGE.parse(text)).get(3);
            assertThat(gateway.key(LANGUAGE.valueSyntax())).isEqualTo("gateway.url");
        }

        @Test
        void resolutionOrderStartsWithOutlineParameters() {
            String text = """
                    Feature: Checkout
                      Scenario Outline: In <env>
                        Given the url "${<env>.url}" is #{'${<env>.url}' == 'https://staging'}

                        Examples:
                          | env     |
                          | staging |
                    """;
            SyntaxTree tree = parse(text);
            assertThat(LANGUAGE.parameters(tree)).extracting(OutlineParameter::name).containsOnly("env").hasSize(3);
            assertThat(values(LANGUAGE, text)).containsExactly("PLACEHOLDER ${<env>.url}",
                    "EXPRESSION #{'${<env>.url}' == 'https://staging'}");
            assertThat(LANGUAGE.diagnostics(tree)).isEmpty();
        }

        @Test
        void expressionsInEveryPlaceAndQuotesHideDelimiters() {
            String text = """
                    # extended: true
                    @Timeout("#{#timeoutMs}")
                    Feature: Checkout
                      Scenario: Pays by card in #{#feature.name}
                        Given a cart for customer "#{#scenario.name}" and #{'}'}
                    """;
            assertThat(values(LANGUAGE, text)).containsExactly("EXPRESSION #{#timeoutMs}",
                    "EXPRESSION #{#feature.name}", "EXPRESSION #{#scenario.name}", "EXPRESSION #{'}'}");
        }

        @Test
        void otherDelimitersAndTurningAKindOff() {
            GherkinLanguage mustache = LANGUAGE.toBuilder().valueSyntax(ValueSyntax.builder().placeholder("{{", "}}")
                    .placeholderDefault("|").expression("<%=", "%>").build()).build();
            String text = """
                    Feature: Checkout
                      Scenario: Pays
                        Given the payment gateway endpoint is "{{gateway.url|https://sandbox.payments.internal}}"
                        And a cart for customer "<%= #scenario.name %>"
                        And "${kept}" and "#{'kept'}" and {{a.{{b}}.c}}
                    """;
            assertThat(values(mustache, text)).containsExactly(
                    "PLACEHOLDER {{gateway.url|https://sandbox.payments.internal}}",
                    "EXPRESSION <%= #scenario.name %>", "PLACEHOLDER {{a.{{b}}.c}}");
            GherkinLanguage placeholdersOnly = LANGUAGE.toBuilder()
                    .valueSyntax(ValueSyntax.builder().noExpressions().build()).build();
            assertThat(values(placeholdersOnly, "Feature: F\n  Scenario: S\n    Given ${missing:x} #{1}\n"))
                    .containsExactly("PLACEHOLDER ${missing:x}");
        }
    }

    @Test
    @DisplayName("Localized dialects")
    void localizedDialects() {
        String portuguese = """
                # extended: true
                # language: pt
                @TentarNovamente(3)
                Funcionalidade: Pagamento com cartão
                  Cenário: Pagamento aprovado
                    Dado um carrinho com total 149,99
                """;
        SyntaxTree tree = parse(portuguese);
        SyntaxNode step = feature(tree).node(NodeKind.SCENARIO).node(NodeKind.STEP);
        assertThat(tree.dialect(feature(tree))).isEqualTo(GherkinDialect.PORTUGUESE);
        assertThat(step.tokens().get(0).kind().stepKeyword()).isEqualTo(StepKeyword.GIVEN);
        GherkinLanguage strict = LANGUAGE.toBuilder().strictTags(true).build();
        assertThat(strict.diagnostics(strict.parse(portuguese))).isEmpty();
        assertThat(LANGUAGE.tagType("TentarNovamente")).contains(TagTypes.of(Retry.class));

        SyntaxTree spanish = parse("""
                # extended: true
                # language: es
                @Reintentar(2)
                Característica: Pago
                  Escenario: Aprobado
                    Dado un carrito
                    Entonces se paga
                """);
        assertThat(spanish.dialect(feature(spanish))).isEqualTo(GherkinDialect.SPANISH);
        assertThat(strict.diagnostics(spanish)).isEmpty();
    }

    @Test
    @DisplayName("Complete example")
    void completeExample() {
        SyntaxTree tree = parse(COMPLETE_EXAMPLE);
        GherkinLanguage strict = LANGUAGE.toBuilder().strictTags(true).build();
        assertThat(strict.diagnostics(tree)).isEmpty();
        assertThat(tree.root().text()).isEqualTo(COMPLETE_EXAMPLE);
        SyntaxNode feature = feature(tree);
        assertThat(feature.node(NodeKind.DESCRIPTION).text()).startsWith("As a shopper");
        assertThat(tags(tree, feature.node(NodeKind.SCENARIO))).extracting(Tag::nameWithoutPrefix)
                .containsExactly("Smoke", "Jira", "Issues", "Retry", "Timeout", "Environments");
        assertThat(LANGUAGE.docStrings(tree)).singleElement().extracting(DocStringInjection::contentType).isEqualTo("json");
        assertThat(LANGUAGE.values(tree)).extracting(span -> COMPLETE_EXAMPLE.substring(span.start(), span.end()))
                .containsExactly("${gateway.url:https://sandbox.payments.internal}", "#{#scenario.name}",
                        "${checkout.currency:USD}", "#{@idGenerator.nextKey(#scenario.name)}");
    }

    @Nested
    @DisplayName("Step patterns and parameter types")
    class StepPatterns {

        private static final String ADD = "I add 3 items named \"Lamp \\\"XL\\\"\"";

        private static List<String> values(GherkinLanguage language, String stepText) {
            List<StepMatcher.Match> matches = language.stepMatcher().match(StepKeyword.GIVEN, stepText, 0);
            assertThat(matches).as("matches '%s'", stepText).hasSize(1);
            return matches.get(0).arguments().stream().map(arg -> arg.valueIn(stepText)).toList();
        }

        private static GherkinLanguage steps(String... patterns) {
            List<StepType> types = new ArrayList<>();
            for (String pattern : patterns) {
                types.add(StepType.of(pattern, StepType.Kind.ANY, pattern));
            }
            return GherkinLanguage.builder().stepTypes(types).build();
        }

        @Test
        void theDefaultsWritePlaceholdersAsCucumberExpressionsDo() {
            GherkinLanguage language = steps("I add {int} items named {string}");

            assertThat(values(language, ADD)).containsExactly("3", "Lamp \"XL\"");
            assertThat(language.diagnostics(language.parse("Feature: F\n  Scenario: S\n    Given " + ADD + "\n")))
                    .isEmpty();
        }

        @Test
        void placeholdersAreExplicitAndNothingElseIsSpecial() {
            GherkinLanguage language = steps("I pay {itn}", "I have cucumber(s)");

            assertThat(language.invalidSteps()).extracting(StepMatcher.InvalidStep::reason)
                    .containsExactly("Unknown parameter type '{itn}' in step expression 'I pay {itn}'");
            assertThat(language.stepMatcher().match(null, "I pay {itn}", 0)).isEmpty();
            assertThat(language.stepMatcher().match(null, "I have cucumbers", 0)).isEmpty();
            assertThat(language.stepMatcher().match(null, "I have cucumber(s)", 0)).hasSize(1);
        }

        @Test
        void aVocabularyMayDeclareItsOwnNotation() {
            Map<String, Object> json = Map.of("format", 1,
                    "parameterTypes", List.of(
                            Map.of("placeholder", "$int", "regexps", List.of("-?\\d+"), "type", "int"),
                            Map.of("placeholder", "$quoted",
                                    "regexps", List.of("\"((?:[^\"\\\\]|\\\\.)*)\""), "valueGroup", 1, "escape", "\\",
                                    "type", "any")),
                    "stepTypes", List.of(Map.of("id", "Cart#add", "kind", "GIVEN",
                            "pattern", "I add $int items named $quoted")));

            Vocabularies.Reading reading = Vocabularies.read(json);
            assertThat(reading.problems()).isEmpty();
            GherkinVocabulary vocabulary = reading.vocabulary();
            assertThat(vocabulary.parameterTypes()).extracting(ParameterTypeSchema::placeholder)
                    .containsExactly("$int", "$quoted");
            assertThat(vocabulary.parameterType("{string}")).as("the whole set: no defaults").isEmpty();
            assertThat(values(GherkinLanguage.builder().vocabulary(vocabulary).build(), ADD))
                    .containsExactly("3", "Lamp \"XL\"");
            assertThatThrownBy(() -> StepMatcher.captures(StepType.of("x", StepType.Kind.ANY, "I add $intx"),
                    vocabulary.parameterTypes())).hasMessageStartingWith("Unknown parameter type '$intx'");
        }

        @Test
        void aRegularExpressionPassesEachOutermostGroupMatchedOrNot() {
            GherkinLanguage language = GherkinLanguage.builder()
                    .stepTypes(List.of(StepType.regex("coins", StepType.Kind.ANY, "^I have (\\d+) coin(s)?$"))).build();

            assertThat(language.stepMatcher().match(null, "I have 1 coin", 0).get(0).arguments())
                    .extracting(StepMatcher.Argument::matched).containsExactly(true, false);
        }

        @Test
        void outlineParametersMatchOnlyInOutlines() {
            GherkinLanguage language = steps("I add {int} items named {string}");
            String outline = """
                    Feature: F
                      Scenario Outline: O
                        Given I add <n> items named <name>
                        Examples:
                          | n | name |
                          | 3 | "x"  |
                    """;
            String plain = "Feature: F\n  Scenario: S\n    Given I add <n> items named <name>\n";

            assertThat(language.diagnostics(language.parse(outline))).isEmpty();
            assertThat(language.diagnostics(language.parse(plain))).extracting(Diagnostic::problem)
                    .containsExactly(Problem.STEP_UNIMPLEMENTED);
        }

        @Test
        void problemsAreReportedAtTheirEntryWhenAVocabularyIsRead() {
            Vocabularies.Reading reading = Vocabularies.read(Map.of("format", 1,
                    "parameterTypes", List.of(Map.of("placeholder", "{bad}", "regexps", List.of("[oops")),
                            Map.of("placeholder", "{code}", "regexps", List.of("\\w+"), "valueGroup", 1),
                            Map.of("placeholder", "{amount}", "regexps", List.of("\\d+"))),
                    "stepTypes", List.of(Map.of("id", "s", "pattern", "I pay {int}"))));

            assertThat(reading.problems()).extracting(VocabularyProblem::path)
                    .containsExactly("parameterTypes[0]", "parameterTypes[1]", "stepTypes[0].pattern");
            assertThat(reading.vocabulary().stepTypes()).isEmpty();
        }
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
