package io.github.pickleflow.it.conformance;

import io.github.pickleflow.conformance.Conformance;
import io.github.pickleflow.conformance.ConformanceCase;
import io.github.pickleflow.conformance.ExpectedDiagnostic;
import io.github.pickleflow.conformance.Validation;
import io.github.pickleflow.gherkin.model.step.FeatureDirectories;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The JVM's Gherkin, {@code pickleflow-gherkin-syntax}, finding what each validation case of the kit expects. */
class ValidationConformanceTest {

    @TestFactory
    Stream<DynamicTest> everyValidationCaseFindsWhatItExpects() {
        List<?> names = (List<?>) Objects.requireNonNull(CaseFiles.json(Conformance.INDEX));
        return names.stream()
                .map(name -> ConformanceCase.read((String) name, CaseFiles.json(Conformance.CASES + name + "/case.json")))
                .filter(conformanceCase -> conformanceCase.validation() != null)
                .map(conformanceCase -> DynamicTest.dynamicTest(conformanceCase.name() + ": "
                        + conformanceCase.description(), () -> check(conformanceCase)));
    }

    private static void check(ConformanceCase conformanceCase) {
        Validation validation = Objects.requireNonNull(conformanceCase.validation());
        String folder = Conformance.CASES + conformanceCase.name() + "/";
        Vocabularies.Reading vocabulary = Vocabularies.read(CaseFiles.json(folder + validation.vocabulary()));
        assertThat(vocabulary.problems())
                .as("the vocabulary's problems")
                .map(problem -> new Validation.VocabularyProblem(problem.code().name(), problem.path()))
                .containsExactlyInAnyOrderElementsOf(validation.vocabularyProblems());
        List<ExpectedDiagnostic> found = new ArrayList<>();
        for (String feature : conformanceCase.features()) {
            // The case's folder is the features root: a file is read with what applies to its directory, and a text
            // with no file with the vocabulary as a whole, which the builder reads as for a file whose place is unknown
            GherkinLanguage.Builder builder = GherkinLanguage.builder().vocabulary(validation.noFile()
                    ? vocabulary.vocabulary()
                    : vocabulary.vocabulary().forFeature(FeatureDirectories.directoryOf(feature)));
            Validation.StrictTags strict = validation.strictTags();
            if (strict != null) {
                builder.strictTags(strict.allowFlags(), Diagnostic.Severity.valueOf(strict.severity()));
            }
            GherkinLanguage language = builder.build();
            SyntaxTree tree = language.parse(CaseFiles.text(folder + feature));
            for (Diagnostic diagnostic : language.diagnostics(tree)) {
                found.add(observed(feature, diagnostic, tree));
            }
        }
        assertThat(Conformance.diagnosticDifferences(validation.diagnostics(), found))
                .as("the host found %s", found)
                .isEmpty();
    }

    private static ExpectedDiagnostic observed(String feature, Diagnostic diagnostic, SyntaxTree tree) {
        Map<String, Object> arguments = new LinkedHashMap<>(diagnostic.arguments());
        arguments.putAll(diagnostic.lists());
        return new ExpectedDiagnostic(feature, "gherkin/" + diagnostic.problem().name(), diagnostic.severity().name(),
                tree.line(diagnostic.offset()), tree.column(diagnostic.offset()), arguments);
    }
}
