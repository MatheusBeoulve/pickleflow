package io.github.pickleflow.gherkin.docstring;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.github.pickleflow.gherkin.model.docstring.DocStringViolation;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class DocStringsTest {

    /** Reports each line holding "oops", and content that does not start with '{'. */
    static final class Json implements DocStringLanguage {
        @Override
        public Set<String> contentTypes() {
            return Set.of("json", "application/json");
        }

        @Override
        public List<DocStringProblem> validate(String content) {
            List<DocStringProblem> problems = new ArrayList<>();
            String[] lines = content.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].contains("oops")) {
                    problems.add(new DocStringProblem(i + 1, "oops on line " + (i + 1)));
                }
            }
            if (!content.strip().startsWith("{")) {
                problems.add(new DocStringProblem(0, "not a JSON object"));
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

    /** A language reading {@code json} too, with the given priority. */
    record Other(int priority) implements DocStringLanguage {
        @Override
        public Set<String> contentTypes() {
            return Set.of(" JSON ");
        }

        @Override
        public List<DocStringProblem> validate(String content) {
            return List.of();
        }

        @Override
        public Optional<String> format(String content, int indent) {
            return Optional.empty();
        }
    }

    private static final String TEXT = """
            Feature: Api
              Background:
                Given the payload:
                  \"\"\"JSON
                  [1, 2]
                  \"\"\"

              Scenario: Posts
                When posting:
                  \"\"\"application/json
                  {
                  "oops": 1}
                  \"\"\"
                And sending:
                  \"\"\"xml
                  oops
                  \"\"\"
            """;

    @Test
    void reportsProblemsOfReadContentTypesAtTheirLinesInTheFile() {
        Feature feature = DefaultGherkin.standard().parse(TEXT, null).get(0).toBuilder()
                .sourceUri(URI.create("file:/api.feature")).build();

        List<DocStringViolation> violations = DocStrings.validate(List.of(feature), DocStringLanguages.of(new Json()));

        assertThat(violations).extracting(DocStringViolation::line, DocStringViolation::contentType,
                DocStringViolation::message).containsExactly(
                tuple(4, "JSON", "not a JSON object"),
                tuple(12, "application/json", "oops on line 2"));
        assertThat(violations.get(1)).hasToString("file:/api.feature:12: application/json DocString: oops on line 2");
        assertThat(DocStrings.validate(List.of(feature), DocStringLanguages.none())).isEmpty();
    }

    @Test
    void findsLanguagesIgnoringCaseByPriorityAndThenByTheLastAdded() {
        Json json = new Json();
        Other low = new Other(-1);
        Other tied = new Other(0);
        Other high = new Other(5);

        assertThat(DocStringLanguages.of(json).find("Application/JSON")).containsSame(json);
        assertThat(DocStringLanguages.of(json).find(" json ")).containsSame(json);
        assertThat(DocStringLanguages.of(json).find("xml")).isEmpty();
        assertThat(DocStringLanguages.of(json).find("")).isEmpty();
        assertThat(DocStringLanguages.of(json).find(null)).isEmpty();
        assertThat(DocStringLanguages.of(json, low).find("json")).containsSame(json);
        assertThat(DocStringLanguages.of(json, tied).find("json")).containsSame(tied);
        assertThat(DocStringLanguages.of(tied, json).find("json")).containsSame(json);
        assertThat(DocStringLanguages.of(high, json).find("json")).containsSame(high);
        assertThat(DocStringLanguages.of(json).with(low).languages()).containsExactly(json, low);
        assertThat(DocStringLanguages.none().languages()).isEmpty();
    }

    @Test
    void validatesThroughTheFacadeWithItsLanguages() {
        Gherkin standard = DefaultGherkin.standard();
        List<Feature> features = standard.parse(TEXT, null);
        assertThat(standard.validateDocStrings(features)).isEmpty();
        assertThat(DefaultGherkin.builder().docStringLanguage(new Json()).build().validateDocStrings(features)).hasSize(2);
        assertThat(DefaultGherkin.builder().docStringLanguage(new Json()).docStringLanguages(DocStringLanguages.none())
                .build().validateDocStrings(features)).isEmpty();
        assertThat(DefaultGherkin.builder().docStringLanguages(DocStringLanguages.none()).build().docStringLanguages()
                .languages()).isEmpty();
    }

    @Test
    void checksTheDocStringsOfRulesTheirBackgroundsIncluded() {
        String text = """
                Feature: Api
                  Rule: R
                    Background:
                      Given the payload:
                        \"\"\"json
                        {"oops": 1}
                        \"\"\"

                    Scenario: S
                      When posting:
                        \"\"\"json
                        [1]
                        \"\"\"
                      And nothing more
                """;

        List<DocStringViolation> violations = DocStrings.validate(DefaultGherkin.standard().parse(text, null),
                DocStringLanguages.of(new Json()));

        assertThat(violations).extracting(DocStringViolation::line, DocStringViolation::message).containsExactly(
                tuple(6, "oops on line 1"),
                tuple(11, "not a JSON object"));
    }

    @Test
    void reportsTheActualOpeningFenceLineWhenTriviaSeparatesItFromTheStep() {
        String text = """
                Feature: F
                  Scenario: S
                    Given payload:

                    # comment

                    \"\"\"json
                    {"oops": 1}
                    \"\"\"
                """;
        Feature feature = DefaultGherkin.standard().parse(text, null).get(0);

        List<DocStringViolation> violations = DocStrings.validate(List.of(feature),
                DocStringLanguages.of(new Json()));

        assertThat(violations).extracting(DocStringViolation::line, DocStringViolation::message)
                .containsExactly(tuple(8, "oops on line 1"));
    }
}
