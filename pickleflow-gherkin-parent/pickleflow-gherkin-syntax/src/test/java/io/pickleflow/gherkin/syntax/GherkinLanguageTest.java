package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.jvm.ClasspathVocabulary;
import io.pickleflow.gherkin.jvm.TagTypes;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class GherkinLanguageTest {

    @Meta(targets = MetaTarget.SCENARIO)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Flaky {
        int retries() default 1;
    }

    @Meta(deprecatedReason = "use @Flaky")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Wobbly {}

    private static final GherkinDialect KLINGON = GherkinDialect.builder("tlh", "Klingon", "tlhIngan")
            .featureKeywords("Qap").scenarioKeywords("lut")
            .givenKeywords("ghu'").whenKeywords("qaSDI'").thenKeywords("vaj").andKeywords("'ej")
            .butKeywords("'ach").build();

    private static final ValueSyntax MUSTACHE = ValueSyntax.builder()
            .placeholder("{{", "}}").placeholderDefault("|").noExpressions().build();

    /** Reads {@code lines} DocStrings, where a line {@code bad} is wrong. */
    static final class Lines implements DocStringLanguage {
        @Override
        public Set<String> contentTypes() {
            return Set.of("lines");
        }

        @Override
        public List<DocStringProblem> validate(String content) {
            List<DocStringProblem> problems = new ArrayList<>();
            String[] lines = content.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].strip().equals("bad")) {
                    problems.add(new DocStringProblem(i + 1, "bad line"));
                }
            }
            return problems;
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

    @Test
    void readsMetaTypesFromClassPathWithExplicitDialectsAndValueSyntax() {
        GherkinLanguage language = GherkinLanguage.builder()
                .vocabulary(ClasspathVocabulary.scan().vocabulary())
                .dialects(GherkinDialects.builtIn().with(KLINGON, "klingon"))
                .valueSyntax(MUSTACHE)
                .build();

        assertThat(language.dialects().find("klingon")).map(GherkinDialect::languageCode).contains("tlh");
        assertThat(language.parse("# language: tlh\nQap: x\n  lut: y\n    ghu' z\n").errors()).isEmpty();
        assertThat(language.tagTypes()).contains(TagTypes.of(Flaky.class), TagTypes.of(Wobbly.class));
        assertThat(language.valueSyntax()).isEqualTo(MUSTACHE);
        String text = "Feature: F\n  Scenario: S\n    Given {{user|admin}} and ${user} and #{1}\n";
        assertThat(language.values(language.parse(text))).extracting(ValueSpan::start)
                .containsExactly(text.indexOf("{{"));
    }

    @Test
    void acceptsOnlyTagsWithASchemaWhenStrict() {
        GherkinLanguage language = GherkinLanguage.builder().tagTypes(List.of(TagTypes.of(Flaky.class))).strictTags(true).build();
        String text = "# extended: true\nFeature: F\n  @Flaky @smoke @Owner(team = \"x\")\n  Scenario: S\n    Given a\n";
        List<Diagnostic> diagnostics = language.diagnostics(language.parse(text));
        assertThat(diagnostics).extracting(Diagnostic::problem).containsExactly(Problem.META_TAG_UNKNOWN);
        assertThat(diagnostics.get(0).arguments()).containsEntry("tag", "Owner");
        assertThat(text.substring(diagnostics.get(0).offset(), diagnostics.get(0).end())).isEqualTo("@Owner(team = \"x\")");
        assertThat(language.toBuilder().build().strictTags()).isTrue();
        assertThat(GherkinLanguage.standard().diagnostics(GherkinLanguage.standard().parse(text))).isEmpty();
    }

    @Test
    void findsOutlineParametersAndWarnsOfUnknownColumns() {
        String text = """
                Feature: F
                  Scenario Outline: Pay <kind>
                    Given a <kind> cart of <nope>
                      | <total> |
                    Then it is paid:
                      \"\"\"
                      <total>
                      \"\"\"

                    Examples:
                      | kind   | total |
                      | member | 90    |

                  Scenario: Plain <kind>
                    Given a <kind> cart
                """;
        GherkinLanguage language = GherkinLanguage.standard();
        SyntaxTree tree = language.parse(text);
        List<OutlineParameter> parameters = language.parameters(tree);
        assertThat(parameters).extracting(OutlineParameter::name).containsExactly("kind", "kind", "nope", "total", "total");
        OutlineParameter docString = parameters.get(4);
        assertThat(text.substring(docString.offset(), docString.end())).isEqualTo("<total>");
        assertThat(language.diagnostics(tree)).singleElement().satisfies(warning -> {
            assertThat(warning.problem()).isEqualTo(Problem.OUTLINE_UNKNOWN_PARAMETER);
            assertThat(warning.arguments()).containsEntry("name", "nope");
            assertThat(warning.severity()).isEqualTo(Diagnostic.Severity.WARNING);
            assertThat(text.substring(warning.offset(), warning.end())).isEqualTo("<nope>");
        });
    }

    @Test
    void checksTheTagsOfABrokenText() {
        GherkinLanguage language = GherkinLanguage.builder()
                .tagTypes(List.of(TagTypes.of(Flaky.class), TagTypes.of(Wobbly.class))).build();
        String text = """
                # extended: true
                Feature: F
                  @Flaky(retries = "many") @Wobbly
                  Scenario: S
                    Given a
                      | broken
                """;
        List<Diagnostic> diagnostics = language.diagnostics(language.parse(text));
        assertThat(diagnostics).extracting(Diagnostic::problem, Diagnostic::severity).containsExactly(
                tuple(Problem.META_TAG_ATTRIBUTE_INVALID, Diagnostic.Severity.ERROR),
                tuple(Problem.META_TAG_DEPRECATED, Diagnostic.Severity.WARNING),
                tuple(Problem.ROW_NOT_CLOSED, Diagnostic.Severity.ERROR));
        assertThat(diagnostics.get(1).arguments()).containsEntry("tag", "Wobbly").containsEntry("reason", "use @Flaky");
        Diagnostic flaky = diagnostics.get(0);
        assertThat(text.substring(flaky.offset(), flaky.end())).isEqualTo("\"many\"");
        assertThat(flaky.arguments()).containsEntry("attribute", "retries").containsEntry("expected", "int");
    }

    @Test
    void injectsDocStringContentAndMapsItBack() {
        GherkinLanguage language = GherkinLanguage.builder().docStringLanguages(DocStringLanguages.of(new Lines())).build();
        String text = """
                Feature: F
                  Scenario: S
                    Given a
                      \"\"\"lines
                      ok
                        bad
                      say \\"\\"\\" here
                      \"\"\"
                """;
        SyntaxTree tree = language.parse(text);
        DocStringInjection injection = language.docStrings(tree).get(0);

        assertThat(injection.contentType()).isEqualTo("lines");
        assertThat(injection.language()).isInstanceOf(Lines.class);
        assertThat(injection.content()).isEqualTo("ok\n  bad\nsay \"\"\" here");
        assertThat(injection.documentOffset(injection.content().indexOf("bad"))).isEqualTo(text.indexOf("bad"));
        assertThat(injection.ranges().get(0)).isEqualTo(new DocStringInjection.Range(text.indexOf("ok"),
                text.indexOf("ok") + 2, 0));
        Diagnostic bad = language.diagnostics(tree).get(0);
        assertThat(bad.problem()).isEqualTo(Problem.DOCSTRING_INVALID);
        assertThat(bad.arguments()).containsEntry("contentType", "lines").containsEntry("reason", "bad line");
        assertThat(text.substring(bad.offset(), bad.end())).isEqualTo("  bad");
    }

    @Test
    void findsPlaceholdersAndExpressionsWhereTheyAre() {
        String text = """
                # extended: true
                @Owner("${team}")
                Feature: F ${name}
                  Scenario: S
                    Given a #{1 + 1} and ${user:admin}
                      \"\"\"
                      ${doc}
                      \"\"\"
                    Then | ${cell} |
                """;
        GherkinLanguage language = GherkinLanguage.standard();
        List<ValueSpan> spans = language.values(language.parse(text));
        assertThat(spans).extracting(ValueSpan::start).containsExactly(text.indexOf("${team}"), text.indexOf("${name}"),
                text.indexOf("#{1 + 1}"), text.indexOf("${user"), text.indexOf("${doc}"), text.indexOf("${cell}"));
        ValueSpan user = spans.get(3);
        assertThat(text.substring(user.start(), user.end())).isEqualTo("${user:admin}");
        assertThat(user.kind()).isEqualTo(ValueSpan.Kind.PLACEHOLDER);
        assertThat(spans.get(2).kind()).isEqualTo(ValueSpan.Kind.EXPRESSION);
    }

    @Test
    void findsWhatIsAtAnOffset() {
        String text = "Feature: F\n  Scenario: S\n    Given a step\n";
        SyntaxTree tree = GherkinLanguage.standard().parse(text);
        int step = text.indexOf("a step");
        assertThat(tree.tokenAt(step).kind()).isEqualTo(TokenKind.STEP_TEXT);
        assertThat(tree.nodesAt(step)).extracting(SyntaxNode::kind)
                .containsExactly(NodeKind.FILE, NodeKind.FEATURE, NodeKind.SCENARIO, NodeKind.STEP);
        assertThat(tree.tokenAt(text.length()).kind()).isEqualTo(TokenKind.NEWLINE);
        assertThat(GherkinLanguage.standard().parse("").tokenAt(0)).isNull();
    }

    @Test
    void reportsAmbiguousMetaTagsAsProblemsWithoutThrowing() {
        TagType firstOwner = new TagType("a.Owner", "Owner", List.of(), "", List.of(MetaTarget.values()),
                false, "", List.of());
        TagType secondOwner = new TagType("b.Owner", "Owner", List.of(), "", List.of(MetaTarget.values()),
                false, "", List.of());
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().tagTypes(List.of(firstOwner, secondOwner)).build();
        GherkinLanguage language = GherkinLanguage.builder().vocabulary(vocabulary).build();

        String ambiguousText = """
                # extended: true
                @Owner
                Feature: F
                  Scenario: S
                    Given a step
                """;
        List<Diagnostic> diagnostics = language.diagnostics(language.parse(ambiguousText));
        assertThat(diagnostics).singleElement().satisfies(diag -> {
            assertThat(diag.problem()).isEqualTo(Problem.META_TAG_AMBIGUOUS);
            assertThat(diag.severity()).isEqualTo(Diagnostic.Severity.ERROR);
            assertThat(diag.arguments()).containsEntry("tag", "Owner").containsEntry("types", "a.Owner,b.Owner");
            assertThat(diag.message()).contains("a.Owner, b.Owner");
        });

        String cleanText = "Feature: Clean\n  Scenario: S\n    Given a step\n";
        assertThat(language.diagnostics(language.parse(cleanText))).isEmpty();
    }
}
