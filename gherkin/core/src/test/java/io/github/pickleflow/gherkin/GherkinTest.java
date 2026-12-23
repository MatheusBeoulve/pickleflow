package io.github.pickleflow.gherkin;

import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.tag.TagSyntax;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GherkinTest {

    private static final Gherkin GHERKIN = DefaultGherkin.standard();

    private static final String TEXT = """
            # extended: true
            @Epic("Payments")
            Feature: Checkout

              @smoke @Retry(maxAttempts = 3)
              Scenario: Pays
                Given a cart

              @wip
              Scenario: Refunds
                Given a payment

            Feature: Search

              @smoke
              Scenario: Finds
                Given a catalog
            """;

    @Test
    void readsQueriesAndWritesBack(@TempDir Path directory) throws Exception {
        List<Feature> features = GHERKIN.parse(TEXT, null);
        assertThat(features).extracting(Feature::name).containsExactly("Checkout", "Search");
        assertThat(features.get(0).name()).isEqualTo("Checkout");

        assertThat(GHERKIN.scenarios(features, "@smoke AND NOT @wip")).extracting(Scenario::name)
                .containsExactly("Pays", "Finds");
        assertThat(GHERKIN.query("@Retry(maxAttempts >= 2)")).isNotNull();

        String written = GHERKIN.write(features);
        List<Feature> reread = GHERKIN.parse(written, null);
        assertThat(reread).extracting(Feature::name, Feature::tags)
                .containsExactlyElementsOf(features.stream().map(f -> Tuple.tuple(f.name(), f.tags())).toList());
        assertThat(GHERKIN.write(reread)).isEqualTo(written);

        Path file = Files.writeString(directory.resolve("checkout.feature"), TEXT);
        assertThat(GHERKIN.parse(Files.readString(file), file.toUri())).hasSize(2).allSatisfy(feature ->
                assertThat(feature.sourceUri()).isEqualTo(file.toUri()));
    }

    @Test
    void reportsEveryFailureAsAGherkinException() {
        assertThat(GHERKIN.parse("# nothing", null)).isEmpty();
        assertThatThrownBy(() -> GHERKIN.parse("Feature: x\n  | a |\n  Scenario", null))
                .isInstanceOf(GherkinSyntaxException.class)
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> GHERKIN.query("@smoke AND")).isInstanceOf(QuerySyntaxException.class)
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> TagSyntax.parse("@a @b")).isInstanceOf(TagSyntax.Malformed.class)
                .isInstanceOf(GherkinException.class);
    }

    @Test
    void readsAndPrintsSingleTags() {
        Tag tag = TagSyntax.parse("@Audit(by = { id = \"U100\" }, labels = [\"pci\", \"gdpr\"], tier = 1)");

        assertThat(tag.nameWithoutPrefix()).isEqualTo("Audit");
        assertThat(tag.attribute("by")).contains(Map.of("id", "U100"));
        assertThat(TagSyntax.parse(TagSyntax.print(tag))).isEqualTo(tag);
        assertThat(TagSyntax.print(Tag.of("smoke"))).isEqualTo("@smoke");
    }

    @Test
    void configuresTheStandardWriterAndReaderThroughTheBuilder() {
        String text = """
                Feature: Api
                  Scenario: Posts
                    Given the payload:
                      \"\"\"json
                      {"a":1}
                      \"\"\"
                """;
        Gherkin formatting = DefaultGherkin.builder()
                .docStringLanguage(new DocStringLanguage() {
                    @Override
                    public Set<String> contentTypes() {
                        return Set.of("json");
                    }

                    @Override
                    public List<DocStringProblem> validate(String content) {
                        return List.of();
                    }

                    @Override
                    public Optional<String> format(String content, int indent) {
                        return Optional.of(" ".repeat(indent) + "{ \"a\": 1 }");
                    }

                    @Override
                    public int priority() {
                        return 0;
                    }
                })
                .build();

        assertThat(formatting.write(formatting.parse(text, null))).contains("      { \"a\": 1 }").doesNotContain("{\"a\":1}");
        assertThat(GHERKIN.write(GHERKIN.parse(text, null))).contains("{\"a\":1}");
    }

    @Test
    void readsOtherDialectsGivenToTheBuilder() {
        GherkinDialect esperanto = GherkinDialect.builder("eo", "Esperanto", "Esperanto")
                .featureKeywords("Trajto").scenarioKeywords("Scenaro").givenKeywords("Donitaĵo").build();
        Gherkin gherkin = DefaultGherkin.builder().dialects(GherkinDialects.of(esperanto)).build();

        Feature feature = gherkin.parse("# language: eo\nTrajto: Aĉetoj\n  Scenaro: Pagas\n    Donitaĵo ĉaro\n", null).get(0);
        assertThat(feature.language()).isEqualTo("eo");
        assertThat(gherkin.write(List.of(feature))).contains("Trajto: Aĉetoj");
        assertThatThrownBy(() -> GHERKIN.parse("# language: eo\nTrajto: Aĉetoj\n", null))
                .isInstanceOf(GherkinSyntaxException.class);
    }

    @Test
    void validatesAgainstConfiguredVocabularyTagTypes() {
        TagType owner = new TagType(
                "com.acme.Owner",
                "owner",
                List.of(),
                "",
                List.of(MetaTarget.SCENARIO),
                false,
                "",
                List.of(TagAttribute.of("name", AttributeType.of(AttributeType.Kind.STRING), null)));
        Gherkin gherkin = DefaultGherkin.builder()
                .vocabulary(GherkinVocabulary.builder().tagType(owner).build())
                .build();

        Feature valid = gherkin.parse("""
                # extended: true
                Feature: Tagged
                  @owner(name = "team-a")
                  Scenario: Valid
                    Given a step
                """, null).get(0);
        Feature invalid = gherkin.parse("""
                # extended: true
                Feature: Untagged
                  @owner
                  Scenario: Missing required attribute
                    Given a step
                """, null).get(0);

        assertThat(gherkin.validate(List.of(valid))).isEmpty();
        List<MetaTagViolation> violations = gherkin.validate(List.of(valid, invalid));
        assertThat(violations).hasSize(1);
        assertThat(DefaultGherkin.standard().validate(List.of(valid, invalid)))
                .as("without the tag type, @owner is not validated")
                .isEmpty();
    }

    @Test
    void validateChecksTagAttributeTypesLikeTheEditorDoes() {
        TagType retry = new TagType(
                "com.acme.Retry",
                "retry",
                List.of(),
                "",
                List.of(MetaTarget.SCENARIO),
                false,
                "",
                List.of(TagAttribute.of("max", AttributeType.of(AttributeType.Kind.INT), null)));
        Gherkin gherkin = DefaultGherkin.builder()
                .vocabulary(GherkinVocabulary.builder().tagType(retry).build())
                .build();
        Feature feature = gherkin.parse("""
                # extended: true
                Feature: Typed tag attribute
                  @retry(max = "three")
                  Scenario: Invalid
                    Given a step
                """, null).get(0);

        assertThat(gherkin.validate(List.of(feature))).extracting(MetaTagViolation::kind)
                .containsExactly(MetaTagViolation.Kind.INVALID);
    }
}
