package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.compat.cucumber.glue.CucumberGlueDialect;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.rules.GlueReader;
import io.github.pickleflow.glue.tck.GlueCase;
import io.github.pickleflow.glue.tck.GlueContract;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.Indexer;
import org.jboss.jandex.MethodInfo;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The indexer meets the glue contract: it reads each case's compiled glue, Java, Kotlin and Groovy alike, as every
 * other host reads its sources.
 */
class JandexGlueContractTest {

    private static final String PROJECT = "glue-contract";

    @TestFactory
    Stream<DynamicTest> readsEachCaseAsTheContractExpects() {
        List<Path> classDirectories = new ArrayList<>();
        Pattern.compile(Pattern.quote(File.pathSeparator))
                .splitAsStream(System.getProperty("pickleflow.glue.tck.classes", ""))
                .filter(path -> !path.isBlank())
                .forEach(path -> classDirectories.add(Path.of(path)));
        assertThat(classDirectories).as("the compiled contract cases").isNotEmpty();
        return GlueContract.cases().stream().map(glueCase -> DynamicTest.dynamicTest(glueCase.name(),
                () -> assertThat(read(glueCase, classDirectories)).isEmpty()));
    }

    /** Reads the case's classes, and only them, as the indexer reads a build module's. */
    private static List<String> read(GlueCase glueCase, List<Path> classDirectories) throws IOException {
        Indexer indexer = new Indexer();
        for (Path directory : classDirectories) {
            Path packageDirectory = directory.resolve(glueCase.packagePath());
            if (!Files.isDirectory(packageDirectory)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(packageDirectory)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                    try (InputStream in = Files.newInputStream(file)) {
                        indexer.index(in);
                    }
                }
            }
        }
        Index index = indexer.complete();
        assertThat(index.getKnownClasses()).as("the classes of %s", glueCase.name()).isNotEmpty();
        Set<DotName> local = new HashSet<>();
        for (ClassInfo info : index.getKnownClasses()) {
            local.add(info.name());
        }
        // what the case's classes use, the libraries, comes from the class path, as the indexer's lookup finds it
        JandexAnnotationModel.ClassBytesLookup lookup =
                JandexGlueContractTest.class.getClassLoader()::getResourceAsStream;
        JandexGlueBackend backend = new JandexGlueBackend(index, new JandexAnnotationModel(index, lookup), local,
                Map.of(), PROJECT);
        Glue<ClassInfo, MethodInfo> glue = new GlueReader<ClassInfo, MethodInfo, AnnotationInstance>(backend,
                List.of(new CucumberGlueDialect())).read();
        return GlueContract.verify(glueCase, glue, backend);
    }
}
