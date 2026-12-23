package io.github.pickleflow.gherkin.docstring;

import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.docstring.DocStringProblem;
import io.github.pickleflow.gherkin.model.docstring.DocStringViolation;
import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepNode;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Validates the DocStrings of features with the {@link DocStringLanguage}s that read their content types.
 *
 * @since 0.1.0
 */
public final class DocStrings {

    private DocStrings() {}

    /**
     * Checks every DocString of the features, in backgrounds, scenarios and rules, with the language reading its
     * content type; a DocString no language reads is plain text and never wrong. A problem on line {@code n} of the
     * content is reported on the {@code n}-th line after the opening delimiter, which follows its step.
     *
     * @param features  features to check
     * @param languages the languages DocStrings may be written in
     * @return the violations, in document order
     */
    public static List<DocStringViolation> validate(Collection<Feature> features, DocStringLanguages languages) {
        Objects.requireNonNull(languages, "languages");
        List<DocStringViolation> violations = new ArrayList<>();
        for (Feature feature : features) {
            URI source = feature.sourceUri();
            background(feature.background(), source, languages, violations);
            for (Scenario scenario : feature.scenarios()) {
                steps(scenario.steps(), scenario.sourceUri() != null ? scenario.sourceUri() : source, languages, violations);
            }
            for (Rule rule : feature.rules()) {
                background(rule.background(), source, languages, violations);
                for (Scenario scenario : rule.scenarios()) {
                    steps(scenario.steps(), scenario.sourceUri() != null ? scenario.sourceUri() : source, languages,
                            violations);
                }
            }
        }
        return violations;
    }

    private static void background(@Nullable Background background, @Nullable URI source, DocStringLanguages languages,
                                   List<DocStringViolation> violations) {
        if (background != null) {
            steps(background.steps(), source, languages, violations);
        }
    }

    private static void steps(List<StepNode> steps, @Nullable URI source, DocStringLanguages languages,
                              List<DocStringViolation> violations) {
        for (StepNode step : steps) {
            DocString docString = step.docString();
            if (docString == null) {
                continue;
            }
            String contentType = docString.contentType();
            String type = contentType == null ? "" : contentType.strip();
            Optional<DocStringLanguage> language = languages.find(type);
            if (language.isEmpty()) {
                continue;
            }
            int opening = docString.line() > 0 ? docString.line() : step.line() + 1;
            for (DocStringProblem problem : language.get().validate(docString.content())) {
                int line = problem.line() > 0 ? opening + problem.line() : opening;
                violations.add(new DocStringViolation(source, line, type, problem.message()));
            }
        }
    }
}
