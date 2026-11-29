package io.pickleflow.processor;

import io.pickleflow.gherkin.api.tag.contract.TagTypeReaderContract;
import io.pickleflow.gherkin.model.tag.TagType;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.File;
import java.lang.annotation.Annotation;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** The compile-time reader returns the same tag types as the reflection and class file readers. */
class TagTypeElementsTest extends TagTypeReaderContract {

    @Override
    protected TagType read(Class<? extends Annotation> type) {
        Reading reading = new Reading(type.getCanonicalName());
        JavaCompiler compiler = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "JDK compiler unavailable");
        JavaFileObject source = new SimpleJavaFileObject(URI.create("string:///Probe.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return "class Probe {}";
            }
        };
        JavaCompiler.CompilationTask task = compiler.getTask(null, null, null,
                List.of("-proc:only", "-classpath", classpath()), null, List.of(source));
        task.setProcessors(List.of(reading));
        if (!task.call() || reading.result == null) {
            throw new IllegalStateException("could not read " + type.getName());
        }
        return reading.result;
    }

    private static String classpath() {
        List<String> entries = new ArrayList<>();
        for (String property : List.of("java.class.path", "jdk.module.path")) {
            String value = System.getProperty(property);
            if (value != null && !value.isBlank()) {
                entries.add(value);
            }
        }
        return String.join(File.pathSeparator, entries);
    }

    @SupportedAnnotationTypes("*")
    private static final class Reading extends AbstractProcessor {

        private final String typeName;
        private TagType result;

        Reading(String typeName) {
            this.typeName = typeName;
        }

        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
            if (result == null) {
                TypeElement type = Objects.requireNonNull(processingEnv.getElementUtils().getTypeElement(typeName),
                        typeName);
                result = new TagTypeElements(processingEnv.getElementUtils()).read(type);
            }
            return false;
        }
    }
}
