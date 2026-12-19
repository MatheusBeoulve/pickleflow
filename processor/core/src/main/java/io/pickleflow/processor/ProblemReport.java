package io.pickleflow.processor;

import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.interchange.InterchangeDiagnostics;
import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.interchange.catalog.CodeCatalogs;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.pickleflow.interchange.diagnostic.DiagnosticReports;
import io.pickleflow.runtime.binding.BuildProblem;
import io.pickleflow.runtime.binding.JvmProblem;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic.Kind;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Everything a compilation finds wrong, told twice from one place: to the compiler, as its messages always were, and
 * in the interchange format to {@value #DIAGNOSTICS}, next to the vocabulary, for tools in any language. Each problem
 * has its code: {@code jvm/...} for the glue and binding, {@code gherkin/...} for what Gherkin defines.
 */
final class ProblemReport {

    /** Where the report is written in the class output. */
    static final String DIAGNOSTICS = "META-INF/pickleflow/diagnostics.json";

    /** Where the catalogs of its codes are written in the class output, one per owner. */
    static final String CATALOGS = "META-INF/pickleflow/catalogs/";

    private static final String PRODUCER = "pickleflow-processor";

    private final Messager messager;
    private final SourcePositions positions;
    private final List<DiagnosticReport.Diagnostic> diagnostics = new ArrayList<>();
    /** The catalogs of the glue sources' own codes, by owner. */
    private final Map<String, CodeCatalog> sourceCatalogs = new TreeMap<>();
    /** The directory of the report, which its relative URIs are relative to; {@code null} when not a directory. */
    private @Nullable Path directory;

    ProblemReport(Messager messager, SourcePositions positions) {
        this.messager = messager;
        this.positions = positions;
    }

    /**
     * @param classOutput the class output directory, or {@code null} when it is none: places are then absolute
     */
    void classOutput(@Nullable Path classOutput) {
        this.directory = classOutput == null ? null : classOutput.resolve(DIAGNOSTICS).getParent();
    }

    /**
     * Tells of a problem of the glue or of PickleFlow, at {@code element} when there is one.
     *
     * @param problem what it is
     * @param element where it is, or {@code null}
     * @param message what is wrong, in English
     */
    void glue(JvmProblem problem, @Nullable Element element, String message) {
        Kind kind = problem.severity() == Diagnostic.Severity.ERROR ? Kind.ERROR : Kind.WARNING;
        if (element == null) {
            messager.printMessage(kind, "PickleFlow: " + message);
        } else {
            messager.printMessage(kind, "PickleFlow: " + message, element);
        }
        diagnostics.add(new DiagnosticReport.Diagnostic(problem.code(), severity(problem.severity()), message,
                element == null ? null : location(element), Map.of(), List.of()));
    }

    /**
     * Takes the catalog of a glue source's own codes, written with the report.
     *
     * @param catalog the catalog
     * @throws IllegalArgumentException if its owner is PickleFlow's, or another source's with other codes
     */
    void register(CodeCatalog catalog) {
        String owner = catalog.owner();
        if (owner.equals(JvmProblem.OWNER) || owner.equals(InterchangeDiagnostics.OWNER)) {
            throw new IllegalArgumentException("a glue source's codes cannot be owned by '" + owner
                    + "', which is PickleFlow's");
        }
        CodeCatalog known = sourceCatalogs.putIfAbsent(owner, catalog);
        if (known != null && !known.equals(catalog)) {
            throw new IllegalArgumentException("two glue sources declare different codes owned by '" + owner + "'");
        }
    }

    /**
     * Tells of a problem a glue source reports under one of its own codes.
     *
     * @param catalog   the source's catalog
     * @param element   where it is
     * @param name      the code's name
     * @param message   what is wrong, in English
     * @param arguments the code's text arguments
     * @param lists     the code's list arguments
     * @return whether it is an error
     * @throws IllegalArgumentException if the catalog has no such code, or the code no such argument
     */
    boolean source(CodeCatalog catalog, Element element, String name, String message, Map<String, String> arguments,
                   Map<String, List<String>> lists) {
        CodeCatalog.Code code = catalog.code(name).orElseThrow(() -> new IllegalArgumentException(
                "the codes of '" + catalog.owner() + "' have no " + name));
        for (String argument : arguments.keySet()) {
            declared(catalog, code, argument, false);
        }
        for (String argument : lists.keySet()) {
            declared(catalog, code, argument, true);
        }
        Kind kind = switch (code.severity()) {
            case ERROR -> Kind.ERROR;
            case WARNING -> Kind.WARNING;
            case INFORMATION -> Kind.NOTE;
        };
        messager.printMessage(kind, "PickleFlow: " + message, element);
        diagnostics.add(new DiagnosticReport.Diagnostic(catalog.owner() + "/" + name, code.severity(), message,
                location(element), arguments, List.of(), lists));
        return code.severity() == DiagnosticReport.Severity.ERROR;
    }

    private static void declared(CodeCatalog catalog, CodeCatalog.Code code, String argument, boolean list) {
        if (code.arguments().stream().noneMatch(declared -> declared.name().equals(argument)
                && declared.list() == list)) {
            throw new IllegalArgumentException(catalog.owner() + "/" + code.name() + " declares no "
                    + (list ? "list " : "text ") + "argument " + argument);
        }
    }

    /**
     * Tells of a problem found in a feature file's text, as editors find it.
     *
     * @param file       the file
     * @param tree       its text, parsed
     * @param diagnostic the problem
     * @param vocabulary what it was checked against, saying where step definitions are declared
     */
    void feature(FeatureFiles.FeatureFile file, SyntaxTree tree, Diagnostic diagnostic, GherkinVocabulary vocabulary) {
        boolean error = diagnostic.severity() == Diagnostic.Severity.ERROR;
        messager.printMessage(error ? Kind.ERROR : Kind.WARNING, "PickleFlow: " + file.path() + ":"
                + tree.line(diagnostic.offset()) + ":" + tree.column(diagnostic.offset()) + ": "
                + diagnostic.message() + " [" + InterchangeDiagnostics.OWNER + "/" + diagnostic.problem() + "]");
        diagnostics.add(InterchangeDiagnostics.of(diagnostic, tree, uri(file), vocabulary));
    }

    /**
     * Tells of a problem found binding a feature file to its glue, or with the tags of features read from a model.
     *
     * @param file    the file
     * @param problem the problem
     */
    void built(FeatureFiles.FeatureFile file, BuildProblem problem) {
        messager.printMessage(problem.severity() == Diagnostic.Severity.ERROR ? Kind.ERROR : Kind.WARNING,
                "PickleFlow: " + problem);
        DiagnosticReport.Region region = problem.line() > 0
                ? new DiagnosticReport.Region(problem.line(), Math.max(1, problem.column()), problem.line(),
                Math.max(1, problem.column()))
                : null;
        DiagnosticReport.Location location = problem.path().isEmpty() ? null
                : new DiagnosticReport.Location(uri(file), region);
        diagnostics.add(new DiagnosticReport.Diagnostic(problem.code(), severity(problem.severity()),
                problem.message(), location, problem.arguments(), List.of(), problem.lists()));
    }

    /**
     * Tells of a tag of features read from a model that does not bind to its {@code @Meta} type.
     *
     * @param file      the file
     * @param violation what is wrong with the tag
     */
    void violation(FeatureFiles.FeatureFile file, MetaTagViolation violation) {
        built(file, BuildProblem.of(violation.kind() == MetaTagViolation.Kind.DEPRECATED ? BuildProblem.Kind.WARNING
                : BuildProblem.Kind.ERROR, file.path(), violation));
    }

    /**
     * Writes the report, replacing the one of the compilation before, so that a tool never reads stale problems as
     * current ones.
     *
     * @param filer       the compilation's filer
     * @param fingerprint the fingerprint of the vocabulary written with it, or {@code null} when none was
     */
    void write(Filer filer, @Nullable String fingerprint) {
        String json = VocabularyJson.write(DiagnosticReports.write(
                new DiagnosticReport(PRODUCER, fingerprint == null ? "" : fingerprint, diagnostics)));
        try {
            FileObject resource = filer.createResource(StandardLocation.CLASS_OUTPUT, "", DIAGNOSTICS);
            try (Writer writer = new OutputStreamWriter(resource.openOutputStream(), StandardCharsets.UTF_8)) {
                writer.write(json);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + DIAGNOSTICS, e);
        }
        // the report explains its codes itself, to tools that know neither owner
        List<CodeCatalog> catalogs = new ArrayList<>(List.of(JvmProblem.catalog(), InterchangeDiagnostics.catalog()));
        catalogs.addAll(sourceCatalogs.values());
        for (CodeCatalog catalog : catalogs) {
            String resource = CATALOGS + catalog.owner() + ".json";
            try {
                FileObject file = filer.createResource(StandardLocation.CLASS_OUTPUT, "", resource);
                try (Writer writer = new OutputStreamWriter(file.openOutputStream(), StandardCharsets.UTF_8)) {
                    writer.write(VocabularyJson.write(CodeCatalogs.write(catalog)));
                }
            } catch (IOException e) {
                throw new UncheckedIOException("cannot write " + resource, e);
            }
        }
    }

    private DiagnosticReport.@Nullable Location location(Element element) {
        SourcePositions.Position position = positions.of(element);
        if (position == null) {
            return null;
        }
        return new DiagnosticReport.Location(uri(position.file().toUri()), new DiagnosticReport.Region(
                position.line(), position.column(), position.line(), position.column()));
    }

    /** A feature file as tools open it: the file read, else the URI a {@code FeatureSource} gave. */
    private String uri(FeatureFiles.FeatureFile file) {
        Path read = file.file();
        return uri(read != null ? read.toUri() : file.uri());
    }

    /** A file's URI relative to the report, or as it is when it is not a file or the report has no directory. */
    private String uri(URI file) {
        if (directory != null && "file".equals(file.getScheme())) {
            String relative = SourcePositions.relativeUri(directory, Path.of(file));
            if (relative != null) {
                return relative;
            }
        }
        return file.toASCIIString();
    }

    private static DiagnosticReport.Severity severity(Diagnostic.Severity severity) {
        return switch (severity) {
            case ERROR -> DiagnosticReport.Severity.ERROR;
            case WARNING -> DiagnosticReport.Severity.WARNING;
        };
    }
}
