package io.github.pickleflow.glue.tck;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.rules.GlueExports;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The glue contract: what every host that reads JVM glue (the indexer from class files, an editor from sources) must
 * read of the {@linkplain #cases() cases}, written in the interchange formats. A host reads a case's glue with its
 * own {@link GlueBackend} and the shared rules, then asks {@link #verify} for the differences from what the contract
 * expects; none means it reads glue as every other host does.
 *
 * <p>The expected files are the case's vocabulary (without dialects, which are no glue), bindings and diagnostics,
 * in the interchange formats, and the reach of each piece of glue, the steps refused for their converters' reach
 * among it, which they do not hold; all with no source
 * positions, as hosts locate sources differently. Run a host's contract test with the system property
 * {@value #UPDATE_PROPERTY} set to this module's {@code src/main/resources} directory (for the indexer's, the Gradle
 * property of that name) to write what it reads as the expected files instead, then review the change.</p>
 */
public final class GlueContract {

    /** The system property naming the resource directory to write the expected files to, instead of checking. */
    public static final String UPDATE_PROPERTY = "pickleflow.glue.tck.update";

    /** The files each case expects, in the order they are checked. */
    public static final List<String> FILES =
            List.of("vocabulary.json", "bindings.json", "diagnostics.json", "reach.json");

    private static final String ROOT = "pickleflow/glue-tck/";
    private static final String PRODUCER = "pickleflow-glue-tck";

    private GlueContract() {}

    /**
     * @return the cases, by name
     */
    public static List<GlueCase> cases() {
        Map<String, List<GlueCase.Source>> byCase = new TreeMap<>();
        for (String path : resource(ROOT + "sources.txt").lines().filter(line -> !line.isBlank()).toList()) {
            String[] segments = path.split("/", -1);
            if (segments.length < 3 || !segments[0].equals("tck")) {
                throw new IllegalStateException("a fixture source outside a tck.<case> package: " + path);
            }
            byCase.computeIfAbsent(segments[1], name -> new ArrayList<>())
                    .add(new GlueCase.Source(path, resource(ROOT + "sources/" + path)));
        }
        List<GlueCase> cases = new ArrayList<>();
        byCase.forEach((name, sources) -> cases.add(new GlueCase(name, sources)));
        return List.copyOf(cases);
    }

    /**
     * @param glueCase a case
     * @param file     one of {@link #FILES}
     * @return what the case expects in that file, or {@code null} when it has none yet
     */
    public static @Nullable String expected(GlueCase glueCase, String file) {
        try (InputStream in = GlueContract.class.getClassLoader()
                .getResourceAsStream(ROOT + "expected/" + glueCase.name() + "/" + file)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param <C>     what stands for a class
     * @param <M>     what stands for a method
     * @param glue    the glue a host read
     * @param backend what it read it with
     * @return the glue in each of {@link #FILES}, by file
     */
    public static <C, M> Map<String, String> exports(Glue<C, M> glue, GlueBackend<C, M, ?> backend) {
        GlueExports.Positions<C, M> positions = GlueExports.noPositions();
        Map<String, Object> vocabulary = new LinkedHashMap<>(Vocabularies.write(
                GlueExports.vocabulary(glue, backend, GherkinDialects.standard(), null, List.of(), positions)));
        vocabulary.remove("dialects");
        List<DiagnosticReport.Diagnostic> diagnostics = GlueExports.diagnostics(glue, backend, positions);
        Map<String, String> exports = new LinkedHashMap<>();
        exports.put(FILES.get(0), ContractJson.write(vocabulary));
        exports.put(FILES.get(1), ContractJson.write(
                GlueExports.bindings(glue, backend, PRODUCER, "", List.of(), positions).write()));
        exports.put(FILES.get(2), ContractJson.write(
                DiagnosticReports.write(new DiagnosticReport(PRODUCER, "", diagnostics))));
        exports.put(FILES.get(3), ContractJson.write(reach(glue, backend)));
        return exports;
    }

    /**
     * What each piece of glue reaches, which no interchange format holds: its visibility and package. The build
     * module is left out, as each host names modules its own way.
     */
    private static <C, M> Map<String, Object> reach(Glue<C, M> glue, GlueBackend<C, M, ?> backend) {
        List<Object> reaches = new ArrayList<>();
        for (GlueStep<C, M> step : glue.steps()) {
            reaches.add(reach("step", step.stepType().id(), step.reach()));
        }
        for (GlueStep<C, M> step : glue.brokenSteps()) {
            reaches.add(reach("broken step", step.stepType().id(), step.reach()));
        }
        for (Converter<C, M> converter : glue.converters()) {
            reaches.add(reach("converter", id(backend, converter.owner(), converter.method()), converter.reach()));
        }
        for (Hook<C, M> hook : glue.hooks()) {
            reaches.add(reach("hook", id(backend, hook.owner(), hook.method()), hook.reach()));
        }
        for (Observer<C, M> observer : glue.observers()) {
            reaches.add(reach("observer", id(backend, observer.owner(), observer.method()), observer.reach()));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reaches", reaches);
        return data;
    }

    private static <C, M> String id(GlueBackend<C, M, ?> backend, C owner, M method) {
        return backend.binaryName(owner) + "#" + backend.name(method);
    }

    private static Map<String, Object> reach(String kind, String id, Reach reach) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", kind);
        data.put("id", id);
        data.put("visibility", reach.visibility().name());
        data.put("package", reach.packageName());
        return data;
    }

    /**
     * Checks what a host read of a case against what the case expects; with {@value #UPDATE_PROPERTY} set, writes it
     * as what the case expects instead.
     *
     * @param <C>      what stands for a class
     * @param <M>      what stands for a method
     * @param glueCase the case
     * @param glue     the glue the host read of it
     * @param backend  what it read it with
     * @return the differences, each naming the file and the first line that differs; empty when the host meets the
     *         contract
     */
    public static <C, M> List<String> verify(GlueCase glueCase, Glue<C, M> glue, GlueBackend<C, M, ?> backend) {
        Map<String, String> actual = exports(glue, backend);
        String update = System.getProperty(UPDATE_PROPERTY, "");
        if (!update.isBlank()) {
            write(glueCase, actual, Path.of(update));
            return List.of();
        }
        List<String> differences = new ArrayList<>();
        for (Map.Entry<String, String> export : actual.entrySet()) {
            String file = export.getKey();
            String read = export.getValue();
            String expected = expected(glueCase, file);
            if (expected == null) {
                differences.add(glueCase.name() + "/" + file + " is not written yet; the host read:\n" + read);
            } else if (!expected.equals(read)) {
                differences.add(glueCase.name() + "/" + file + " differs " + firstDifference(expected, read));
            }
        }
        return differences;
    }

    private static void write(GlueCase glueCase, Map<String, String> files, Path resources) {
        Path directory = resources.resolve(ROOT + "expected/" + glueCase.name());
        try {
            Files.createDirectories(directory);
            for (Map.Entry<String, String> file : files.entrySet()) {
                Files.writeString(directory.resolve(file.getKey()), file.getValue(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write the expected files of " + glueCase.name(), e);
        }
    }

    private static String firstDifference(String expected, String actual) {
        List<String> want = expected.lines().toList();
        List<String> got = actual.lines().toList();
        int line = 0;
        while (line < want.size() && line < got.size() && want.get(line).equals(got.get(line))) {
            line++;
        }
        String wanted = line < want.size() ? want.get(line) : "(end of file)";
        String found = line < got.size() ? got.get(line) : "(end of file)";
        return "at line " + (line + 1) + ":\n  expected: " + wanted + "\n  read:     " + found
                + "\nthe host read:\n" + actual;
    }

    private static String resource(String path) {
        try (InputStream in = GlueContract.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("the glue contract has no " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
