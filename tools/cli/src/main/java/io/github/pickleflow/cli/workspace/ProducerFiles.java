package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads what producers write, in the interchange formats: vocabularies, diagnostics reports, bindings and code
 * catalogs; each place they name rebased as the CLI names places, relative to the workspace root.
 */
final class ProducerFiles {

    private ProducerFiles() {}

    /**
     * Reads the vocabulary in {@code file} into {@code loaded}, with the feature roots it applies to; what is wrong
     * with it goes to {@code problems}, and a file that cannot be read is one.
     */
    static void readVocabularyFile(Path file, Path workspaceRoot, List<FeatureLanguages.Placed> loaded,
                                   List<VocabularyProblem> problems) {
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Object plain = JsonCodec.parse(text);
            Vocabularies.Reading reading = Vocabularies.read(plain);
            for (VocabularyProblem problem : reading.problems()) {
                problems.add(new VocabularyProblem(problem.code(), file.getFileName() + ":" + problem.path(),
                        problem.message()));
            }
            GherkinVocabulary.Origin origin = reading.vocabulary().origin();
            List<Path> roots = new ArrayList<>();
            URI base = file.toAbsolutePath().normalize().toUri();
            List<String> written = origin == null ? List.of() : origin.featureRoots();
            for (int i = 0; i < written.size(); i++) {
                Path root = featureRoot(base, written.get(i));
                if (root == null) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID,
                            file.getFileName() + ":origin.featureRoots[" + i + "]",
                            "not a directory of this machine: " + written.get(i)));
                } else {
                    roots.add(root);
                }
            }
            if (!written.isEmpty() && roots.isEmpty()) {
                // none can be told: it applies to no feature file rather than to all
                roots.add(file.toAbsolutePath().normalize());
            }
            loaded.add(new FeatureLanguages.Placed(rebased(reading.vocabulary(), file, workspaceRoot), roots));
        } catch (IOException | RuntimeException e) {
            problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                    "Failed reading vocabulary file: " + e.getMessage()));
        }
    }

    /** A feature root written in the vocabulary at {@code base}, or {@code null} when it names no local directory. */
    private static @Nullable Path featureRoot(URI base, String written) {
        try {
            URI resolved = base.resolve(new URI(written));
            return "file".equals(resolved.getScheme()) ? Path.of(resolved).normalize() : null;
        } catch (URISyntaxException | IllegalArgumentException e) {
            // reported by the caller, as naming no directory
            return null;
        }
    }

    /**
     * Gherkin's catalog, which the CLI knows, then each catalog of {@code files} of another owner; a second catalog of
     * an owner is left out, and one that cannot be read is told of as a vocabulary problem.
     */
    static List<CodeCatalog> catalogs(List<Path> files, List<VocabularyProblem> problems) {
        Map<String, CodeCatalog> byOwner = new LinkedHashMap<>();
        CodeCatalog gherkin = InterchangeDiagnostics.catalog();
        byOwner.put(gherkin.owner(), gherkin);
        for (Path file : files) {
            try {
                CodeCatalog catalog = CodeCatalogs.read(JsonCodec.parse(Files.readString(file, StandardCharsets.UTF_8)));
                byOwner.putIfAbsent(catalog.owner(), catalog);
            } catch (IOException | RuntimeException e) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                        "Failed reading code catalog: " + e.getMessage()));
            }
        }
        return List.copyOf(byOwner.values());
    }

    /**
     * The report read from {@code file}, its places named as the CLI names them; one that cannot be read is told of
     * by its problems, with no diagnostics.
     */
    static ProducerReport readReport(Path file, Path workspaceRoot, Set<String> fingerprints) {
        try {
            DiagnosticReports.Reading reading = DiagnosticReports.read(
                    JsonCodec.parse(Files.readString(file, StandardCharsets.UTF_8)));
            DiagnosticReport report = reading.report();
            URI base = file.toAbsolutePath().normalize().toUri();
            List<DiagnosticReport.Diagnostic> diagnostics = new ArrayList<>();
            for (DiagnosticReport.Diagnostic diagnostic : report.diagnostics()) {
                DiagnosticReport.Location location = diagnostic.location();
                diagnostics.add(new DiagnosticReport.Diagnostic(diagnostic.code(), diagnostic.severity(),
                        diagnostic.message(), location == null ? null : rebased(location, base, workspaceRoot),
                        diagnostic.arguments(), diagnostic.related().stream()
                        .map(related -> new DiagnosticReport.Related(
                                rebased(related.location(), base, workspaceRoot), related.message()))
                        .toList(), diagnostic.lists()));
            }
            ProducerReport.Freshness freshness = report.fingerprint().isEmpty() ? ProducerReport.Freshness.UNKNOWN
                    : fingerprints.contains(report.fingerprint()) ? ProducerReport.Freshness.CURRENT
                    : ProducerReport.Freshness.STALE;
            return new ProducerReport(file, report.producer(), freshness, diagnostics, reading.problems());
        } catch (IOException | RuntimeException e) {
            return new ProducerReport(file, "", ProducerReport.Freshness.UNKNOWN, List.of(),
                    List.of("cannot be read: " + e.getMessage()));
        }
    }

    /**
     * The bindings read from {@code file}, their sources named as the CLI names places; a document that cannot be read
     * is told of by its problems, with no bindings.
     */
    static ProducerBindings readBindings(Path file, Path workspaceRoot, Set<String> fingerprints,
                                         Map<String, List<Path>> featureRoots) {
        try {
            Bindings.Reading reading = Bindings.read(JsonCodec.parse(Files.readString(file, StandardCharsets.UTF_8)));
            Bindings document = reading.bindings();
            URI base = file.toAbsolutePath().normalize().toUri();
            List<Bindings.Binding> bindings = new ArrayList<>();
            for (Bindings.Binding binding : document.bindings()) {
                Bindings.Source source = binding.source();
                bindings.add(source == null ? binding : binding.withSource(new Bindings.Source(
                        rebased(source.uri(), base, workspaceRoot), source.line(), source.column(), source.symbol())));
            }
            ProducerReport.Freshness freshness = document.fingerprint().isEmpty() ? ProducerReport.Freshness.UNKNOWN
                    : fingerprints.contains(document.fingerprint()) ? ProducerReport.Freshness.CURRENT
                    : ProducerReport.Freshness.STALE;
            return new ProducerBindings(file, document.producer(), freshness, bindings, reading.problems(),
                    featureRoots.getOrDefault(document.fingerprint(), List.of()));
        } catch (IOException | RuntimeException e) {
            return new ProducerBindings(file, "", ProducerReport.Freshness.UNKNOWN, List.of(),
                    List.of("cannot be read: " + e.getMessage()), List.of());
        }
    }

    private static DiagnosticReport.Location rebased(DiagnosticReport.Location location, URI base,
                                                     Path workspaceRoot) {
        String uri = location.uri();
        return uri == null ? location
                : new DiagnosticReport.Location(rebased(uri, base, workspaceRoot), location.region());
    }

    /**
     * A URI reference read from the file at {@code base}, relative to the workspace root as the CLI's replies are, or
     * absolute when it is outside the workspace.
     */
    static String rebased(String uri, URI base, Path workspaceRoot) {
        URI resolved = base.resolve(URI.create(uri));
        if ("file".equals(resolved.getScheme())) {
            try {
                Path path = Path.of(resolved).normalize();
                if (path.startsWith(workspaceRoot)) {
                    return InterchangeDiagnostics.uri(workspaceRoot.relativize(path).toString().replace('\\', '/'));
                }
            } catch (IllegalArgumentException e) {
                // a file URI with an authority: kept absolute
            }
        }
        return resolved.toASCIIString();
    }

    /**
     * The vocabulary read from {@code file}, its sources named as the CLI names places: a source relative to the file
     * becomes relative to the workspace root, as the CLI's replies are, or absolute when it is outside the workspace.
     */
    private static GherkinVocabulary rebased(GherkinVocabulary vocabulary, Path file, Path workspaceRoot) {
        URI base = file.toAbsolutePath().normalize().toUri();
        return vocabulary.toBuilder()
                .stepTypes(vocabulary.stepTypes().stream()
                        .map(step -> step.withSource(rebased(step.source(), base, workspaceRoot))).toList())
                .tagTypes(vocabulary.tagTypes().stream()
                        .map(tag -> tag.withSource(rebased(tag.source(), base, workspaceRoot))).toList())
                .replaceParameterTypes(vocabulary.parameterTypes().stream()
                        .map(type -> type.withSource(rebased(type.source(), base, workspaceRoot))).toList())
                .converters(vocabulary.converters().stream()
                        .map(converter -> new GherkinVocabulary.Converter(converter.kind(), converter.contentType(),
                                converter.type(), converter.steps(), rebased(converter.source(), base, workspaceRoot)))
                        .toList())
                .build();
    }

    private static @Nullable SourceLocation rebased(@Nullable SourceLocation source, URI base, Path workspaceRoot) {
        if (source == null) {
            return null;
        }
        return new SourceLocation(rebased(source.uri(), base, workspaceRoot), source.at(), source.symbol());
    }

    /**
     * One vocabulary of {@code sources}: the first of each tag type and step type by id, and each converter and
     * DocString type once; a parameter type for every directory replaced by a later one, one limited to some
     * directories by a later one limited to one of them; the dialects of all, and the first origin.
     */
    static GherkinVocabulary mergeVocabularies(List<GherkinVocabulary> sources) {
        GherkinDialects dialects = GherkinDialects.standard();
        Map<String, TagType> tags = new LinkedHashMap<>();
        Map<String, StepType> steps = new LinkedHashMap<>();
        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            parameterTypes.put(builtIn.placeholder(), builtIn);
        }
        List<ParameterTypeSchema> limitedParameterTypes = new ArrayList<>();
        Set<String> docStringTypes = new LinkedHashSet<>();
        Set<GherkinVocabulary.Converter> converters = new LinkedHashSet<>();
        GherkinVocabulary.Origin origin = null;

        for (GherkinVocabulary vocab : sources) {
            for (GherkinDialect dialect : vocab.dialects().dialects()) {
                if (!dialect.languageCode().equals("en")) {
                    dialects = dialects.with(dialect, vocab.dialects().aliases(dialect).toArray(String[]::new));
                }
            }
            for (TagType tag : vocab.tagTypes()) {
                tags.putIfAbsent(tag.id(), tag);
            }
            for (StepType step : vocab.stepTypes()) {
                steps.putIfAbsent(step.id(), step);
            }
            for (ParameterTypeSchema param : vocab.parameterTypes()) {
                if (param.featureDirectories().isEmpty()) {
                    parameterTypes.put(param.placeholder(), param);
                } else {
                    // a later one limited to one of its directories stands for it there
                    limitedParameterTypes.removeIf(before -> before.placeholder().equals(param.placeholder())
                            && before.featureDirectories().stream().anyMatch(param.featureDirectories()::contains));
                    limitedParameterTypes.add(param);
                }
            }
            docStringTypes.addAll(vocab.docStringTypes());
            converters.addAll(vocab.converters());
            if (origin == null && vocab.origin() != null) {
                origin = vocab.origin();
            }
        }

        if (origin == null) {
            origin = new GherkinVocabulary.Origin("pickleflow-cli", Instant.now().toString(), "");
        }

        return GherkinVocabulary.builder()
                .dialects(dialects)
                .tagTypes(tags.values())
                .stepTypes(steps.values())
                .replaceParameterTypes(Stream.concat(parameterTypes.values().stream(), limitedParameterTypes.stream())
                        .toList())
                .docStringTypes(docStringTypes)
                .converters(converters)
                .origin(origin)
                .build();
    }
}
