package io.pickleflow.processor;

import io.pickleflow.gherkin.model.step.ParameterType;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.SyntaxTree;

import javax.annotation.processing.Messager;
import javax.tools.Diagnostic.Kind;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Checks {@code .feature} files against the glue of this compilation with {@link GherkinLanguage#diagnostics} (the
 * checks editors show: syntax, undefined or ambiguous steps, step arguments, tag schemas, outline parameters) and
 * reports each problem as a compiler warning. Glue from other jars is not visible here, so nothing fails the build.
 */
final class FeatureChecks {

    /** Processor option: feature files or directories to check, separated by the platform path separator. */
    static final String OPTION = "pickleflow.features";

    private FeatureChecks() {}

    static void run(
            String locations,
            List<StepType> stepTypes,
            List<ParameterType> parameterTypes,
            List<TagType> tagTypes,
            Messager messager) {
        GherkinLanguage language = GherkinLanguage.builder()
                .stepTypes(stepTypes)
                .parameterTypes(parameterTypes)
                .tagTypes(tagTypes)
                .build();
        for (String location : locations.split(Pattern.quote(File.pathSeparator), -1)) {
            if (location.isBlank()) {
                continue;
            }
            for (Path feature : features(Path.of(location.strip()), messager)) {
                check(feature, language, messager);
            }
        }
    }

    private static List<Path> features(Path location, Messager messager) {
        if (!Files.exists(location)) {
            messager.printMessage(Kind.WARNING, "PickleFlow: no feature files at " + location.toAbsolutePath());
            return List.of();
        }
        try (Stream<Path> paths = Files.walk(location)) {
            return paths.filter(path -> path.toString().endsWith(".feature")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list feature files at " + location, e);
        }
    }

    private static void check(Path feature, GherkinLanguage language, Messager messager) {
        String text;
        try {
            text = Files.readString(feature, StandardCharsets.UTF_8);
        } catch (IOException e) {
            messager.printMessage(Kind.WARNING, "PickleFlow: cannot read " + feature + ": " + e.getMessage());
            return;
        }
        SyntaxTree tree = language.parse(text);
        for (Diagnostic diagnostic : language.diagnostics(tree)) {
            messager.printMessage(Kind.WARNING, feature + ":" + position(text, diagnostic.offset()) + ": "
                    + diagnostic.message() + " [" + diagnostic.problem() + "]");
        }
    }

    /** {@code line:column}, both 1-based, of {@code offset} in {@code text}. */
    private static String position(String text, int offset) {
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < Math.min(offset, text.length()); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return line + ":" + (offset - lineStart + 1);
    }
}
