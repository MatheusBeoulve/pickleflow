package io.github.pickleflow.gherkin.interchange;

import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gherkin's diagnostics in the interchange shape every tool reads, whatever language the glue is in: codes owned by
 * {@value #OWNER}, with their arguments, regions and related places. The step definitions a diagnostic names (its
 * {@code definitions} list) are related places too, where the vocabulary says they are declared.
 */
public final class InterchangeDiagnostics {

    /** The owner of the codes of Gherkin's diagnostics, as in {@code gherkin/STEP_AMBIGUOUS}. */
    public static final String OWNER = "gherkin";

    private InterchangeDiagnostics() {}

    /**
     * @return the catalog of the codes {@value #OWNER} owns: every {@link Problem}, with its summary and arguments
     */
    public static CodeCatalog catalog() {
        List<CodeCatalog.Code> codes = new ArrayList<>();
        for (Problem problem : Problem.values()) {
            codes.add(new CodeCatalog.Code(problem.name(), severity(problem.severity()), problem.summary(),
                    problem.related(), problem.arguments().stream()
                    .map(argument -> new CodeCatalog.Argument(argument.name(), argument.list(), argument.description()))
                    .toList()));
        }
        return new CodeCatalog(OWNER, codes);
    }

    /**
     * @param diagnostic a diagnostic of {@code tree}
     * @param tree       the parsed text
     * @param uri        the text, as {@link #uri(String)} gives it, or {@code null} for a text given inline
     * @param vocabulary the vocabulary it was found with, saying where its step definitions are declared
     * @return it in the interchange shape
     */
    public static DiagnosticReport.Diagnostic of(Diagnostic diagnostic, SyntaxTree tree, @Nullable String uri,
                                                 GherkinVocabulary vocabulary) {
        List<DiagnosticReport.Related> related = new ArrayList<>();
        for (Diagnostic.Range range : diagnostic.related()) {
            related.add(new DiagnosticReport.Related(
                    new DiagnosticReport.Location(uri, region(tree, range.offset(), range.end())), ""));
        }
        Map<String, StepType> steps = new HashMap<>();
        vocabulary.stepTypes().forEach(step -> steps.put(step.id(), step));
        for (String id : diagnostic.list("definitions")) {
            StepType step = steps.get(id);
            SourceLocation source = step == null ? null : step.source();
            if (step != null && source != null) {
                related.add(new DiagnosticReport.Related(location(source), "step definition " + id
                        + (step.where().isEmpty() ? "" : ", narrowed by " + step.where())));
            }
        }
        return new DiagnosticReport.Diagnostic(OWNER + "/" + diagnostic.problem().name(),
                severity(diagnostic.severity()), diagnostic.message(),
                new DiagnosticReport.Location(uri, region(tree, diagnostic.offset(), diagnostic.end())),
                diagnostic.arguments(), related, diagnostic.lists());
    }

    /** Where a definition is declared, as a place: a position when its line is known, else its whole source. */
    private static DiagnosticReport.Location location(SourceLocation source) {
        int line = source.at().line();
        int column = Math.max(1, source.at().column());
        return new DiagnosticReport.Location(source.uri(),
                line > 0 ? new DiagnosticReport.Region(line, column, line, column) : null);
    }

    /**
     * @param relativePath a relative path, with {@code /} between its names
     * @return it as a relative URI reference, its reserved characters (such as spaces) escaped
     */
    public static String uri(String relativePath) {
        try {
            return new URI(null, null, relativePath, null).toASCIIString();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("not a path: " + relativePath, e);
        }
    }

    private static DiagnosticReport.Region region(SyntaxTree tree, int offset, int end) {
        return new DiagnosticReport.Region(tree.line(offset), tree.column(offset), tree.line(end), tree.column(end));
    }

    private static DiagnosticReport.Severity severity(Diagnostic.Severity severity) {
        return switch (severity) {
            case ERROR -> DiagnosticReport.Severity.ERROR;
            case WARNING -> DiagnosticReport.Severity.WARNING;
        };
    }
}
