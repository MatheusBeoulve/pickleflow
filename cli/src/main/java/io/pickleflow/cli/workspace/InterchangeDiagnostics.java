package io.pickleflow.cli.workspace;

import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;

/**
 * Gherkin's diagnostics in the interchange shape every tool reads, whatever language the glue is in: codes owned by
 * {@value #OWNER}, with their arguments, regions and related places.
 */
public final class InterchangeDiagnostics {

    /** The owner of the codes of Gherkin's diagnostics, as in {@code gherkin/STEP_AMBIGUOUS}. */
    public static final String OWNER = "gherkin";

    private InterchangeDiagnostics() {}

    /**
     * @param diagnostic a diagnostic of {@code tree}
     * @param tree       the parsed text
     * @param uri        the text, as {@link #uri(String)} gives it, or {@code null} for a text given inline
     * @return it in the interchange shape
     */
    public static DiagnosticReport.Diagnostic of(Diagnostic diagnostic, SyntaxTree tree, @Nullable String uri) {
        List<DiagnosticReport.Related> related = diagnostic.related().stream()
                .map(range -> new DiagnosticReport.Related(
                        new DiagnosticReport.Location(uri, region(tree, range.offset(), range.end())), ""))
                .toList();
        return new DiagnosticReport.Diagnostic(OWNER + "/" + diagnostic.problem().name(),
                severity(diagnostic.severity()), diagnostic.message(),
                new DiagnosticReport.Location(uri, region(tree, diagnostic.offset(), diagnostic.end())),
                diagnostic.arguments(), related);
    }

    /**
     * @param relativePath a workspace-relative path, with {@code /} between its names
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
