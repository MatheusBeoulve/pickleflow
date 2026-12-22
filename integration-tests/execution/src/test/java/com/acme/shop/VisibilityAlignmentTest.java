package com.acme.shop;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The processor's half of the {@code @Glue} visibility contract in {@code fixtures/visibility/expectations.txt}; the
 * IntelliJ plugins' half reads the same file in {@code VisibilityAlignmentIntegrationTest}.
 */
class VisibilityAlignmentTest {

    private static final String ROOT = "fixtures/visibility/";

    /** {@code [ERROR|WARNING: ][PickleFlow: ]<path>:<line>:<column>: <message> [<CODE>]}. */
    private static final Pattern FEATURE_PROBLEM = Pattern.compile(
            "^(?:(?:ERROR|WARNING|MANDATORY_WARNING): )?(?:PickleFlow: )?(.+\\.feature):(\\d+):\\d+: "
                    + ".*\\[(?:[a-z0-9.-]+/)?([A-Z0-9_]+)]\\s*$");

    @TempDir
    Path tempRoot;

    @Test
    void processorAgreesWithTheSharedVisibilityExpectations() throws Exception {
        Path fixtures = fixturesRoot();
        List<Expectation> expectations = Expectation.read(fixtures.resolve("expectations.txt"));

        SharedFixturesAlignmentTest.CompilationResult lib = compile(fixtures, "lib", List.of());
        Assertions.assertThat(lib.succeeded()).as("lib: %s", lib.allMessages()).isTrue();
        SharedFixturesAlignmentTest.CompilationResult app = compile(fixtures, "app", List.of(lib.classesDir()));
        SharedFixturesAlignmentTest.CompilationResult broken = compile(fixtures, "broken", List.of());
        Map<String, SharedFixturesAlignmentTest.CompilationResult> compiled = Map.of("lib", lib, "app", app,
                "broken", broken);
        Map<String, Diagnostics> diagnostics = Map.of("lib", Diagnostics.of(lib), "app", Diagnostics.of(app),
                "broken", Diagnostics.of(broken));

        for (String compilation : List.of("lib", "app", "broken")) {
            Set<String> expectedErrorFiles = new TreeSet<>();
            for (Expectation expectation : expectations) {
                if (expectation.compilation().equals(compilation) && expectation.line() < 0) {
                    expectedErrorFiles.add(expectation.path());
                }
            }
            Assertions.assertThat(diagnostics.get(compilation).glueErrorFiles())
                    .as("files the processor reports glue errors on in %s: %s", compilation,
                            compiled.get(compilation).allMessages())
                    .containsExactlyInAnyOrderElementsOf(expectedErrorFiles);
            Assertions.assertThat(compiled.get(compilation).succeeded())
                    .as("%s compiles: %s", compilation, compiled.get(compilation).allMessages())
                    .isEqualTo(expectedErrorFiles.isEmpty());
        }

        for (Expectation expectation : expectations) {
            if (expectation.line() < 0 || !compiled.get(expectation.compilation()).succeeded()) {
                // the processor checks no feature of a compilation whose glue does not compile
                continue;
            }
            List<String> codes = diagnostics.get(expectation.compilation()).codesAt(expectation.path(),
                    expectation.line());
            switch (expectation.outcome()) {
                case "OK", "CONTENT_TYPE_OUT_OF_REACH" -> Assertions.assertThat(codes).as("%s", expectation).isEmpty();
                case "OUT_OF_REACH" -> Assertions.assertThat(codes).as("%s", expectation)
                        .containsExactly("STEP_UNIMPLEMENTED");
                default -> Assertions.fail("A compiling compilation cannot expect " + expectation);
            }
        }
    }

    private SharedFixturesAlignmentTest.CompilationResult compile(Path fixtures, String compilation,
                                                               List<Path> classpath) throws IOException {
        Path base = fixtures.resolve(compilation);
        return SharedFixturesAlignmentTest.compileFixtures(tempRoot.resolve(compilation), "visibility-" + compilation,
                files(base.resolve("java"), ".java"), files(base.resolve("features"), ".feature"), classpath);
    }

    /** The files under {@code dir} ending in {@code suffix}, by their path relative to it. */
    private static Map<String, String> files(Path dir, String suffix) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) {
            return files;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
                if (file.toString().endsWith(suffix)) {
                    files.put(relative(dir, file), Files.readString(file, StandardCharsets.UTF_8));
                }
            }
        }
        return files;
    }

    private static String relative(Path dir, Path file) {
        List<String> parts = new ArrayList<>();
        for (Path part : dir.relativize(file)) {
            parts.add(part.toString());
        }
        return String.join("/", parts);
    }

    /** The fixtures' directory, from the fixtures' jar or classes directory. */
    private static Path fixturesRoot() throws IOException, URISyntaxException {
        URL url = VisibilityAlignmentTest.class.getClassLoader().getResource(ROOT + "expectations.txt");
        Assertions.assertThat(url).as("fixtures/visibility on the class path").isNotNull();
        URI uri = url.toURI();
        if ("jar".equals(uri.getScheme())) {
            FileSystem jar;
            try {
                jar = FileSystems.newFileSystem(uri, Map.of());
            } catch (java.nio.file.FileSystemAlreadyExistsException e) {
                jar = FileSystems.getFileSystem(uri);
            }
            return jar.getPath("/" + ROOT);
        }
        return Path.of(uri).getParent();
    }

    /** One line of {@code expectations.txt}: {@code line} is -1 for a glue file. */
    record Expectation(String compilation, String path, int line, String outcome) {

        static List<Expectation> read(Path file) throws IOException {
            List<Expectation> expectations = new ArrayList<>();
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String text = raw.strip();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                String[] parts = text.split("\\s+");
                Assertions.assertThat(parts).as("expectation '%s'", text).hasSize(3);
                int colon = parts[1].lastIndexOf(':');
                boolean feature = parts[1].contains(".feature:");
                expectations.add(feature
                        ? new Expectation(parts[0], parts[1].substring(0, colon),
                        Integer.parseInt(parts[1].substring(colon + 1)), parts[2])
                        : new Expectation(parts[0], parts[1], -1, parts[2]));
            }
            return expectations;
        }

        @Override
        public String toString() {
            return compilation + " " + path + (line >= 0 ? ":" + line : "") + " " + outcome;
        }
    }

    /** What the processor reported for a compilation, read back from its messages. */
    private record Diagnostics(Map<String, List<String>> featureCodes, Set<String> glueErrorFiles) {

        static Diagnostics of(SharedFixturesAlignmentTest.CompilationResult result) {
            Map<String, List<String>> featureCodes = new LinkedHashMap<>();
            Set<String> glueErrorFiles = new TreeSet<>();
            for (String message : result.allMessages()) {
                Matcher matcher = FEATURE_PROBLEM.matcher(message);
                if (matcher.find()) {
                    String path = matcher.group(1).replace('\\', '/');
                    featureCodes.computeIfAbsent(path + ":" + matcher.group(2), key -> new ArrayList<>())
                            .add(matcher.group(3));
                }
            }
            for (SharedFixturesAlignmentTest.SourceError error : result.sourceErrors()) {
                glueErrorFiles.add(error.relativePath());
            }
            return new Diagnostics(featureCodes, glueErrorFiles);
        }

        List<String> codesAt(String path, int line) {
            List<String> codes = new ArrayList<>();
            featureCodes.forEach((key, value) -> {
                if (key.equals(path + ":" + line) || key.endsWith("/" + path + ":" + line)) {
                    codes.addAll(value);
                }
            });
            return codes;
        }
    }
}
