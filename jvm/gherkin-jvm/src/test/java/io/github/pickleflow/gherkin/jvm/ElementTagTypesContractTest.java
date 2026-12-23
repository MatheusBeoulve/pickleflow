package io.github.pickleflow.gherkin.jvm;

import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.File;
import java.lang.annotation.Annotation;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * {@link ElementTagTypes} against the reader contract: each reference annotation read as an annotation processor sees
 * it, from the class path of a compilation.
 */
@NullMarked
class ElementTagTypesContractTest extends TagTypeReaderContract {

    @Override
    protected TagType read(Class<? extends Annotation> type) {
        Reading reading = new Reading(Objects.requireNonNull(type.getCanonicalName()));
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        JavaFileObject source = new SimpleJavaFileObject(URI.create("string:///Empty.java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return "class Empty {}";
            }
        };
        JavaCompiler.CompilationTask task = javac.getTask(null, null, null,
                List.of("-proc:only", "-classpath", classPath()), null, List.of(source));
        task.setProcessors(List.of(reading));
        if (!task.call()) {
            throw new IllegalStateException("the compilation reading " + type + " failed");
        }
        return Objects.requireNonNull(reading.read, type.getName());
    }

    /** The test's class path and module path, where the reference annotations are. */
    private static String classPath() {
        String classPath = System.getProperty("java.class.path", "");
        String modulePath = System.getProperty("jdk.module.path", "");
        return modulePath.isEmpty() ? classPath : classPath.isEmpty() ? modulePath
                : classPath + File.pathSeparator + modulePath;
    }

    /** Reads one annotation type's tag type in the first round. */
    private static final class Reading extends AbstractProcessor {
        private final String type;
        private @Nullable TagType read;

        Reading(String type) {
            this.type = type;
        }

        @Override
        public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
        }

        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
            if (read == null) {
                TypeElement element = Objects.requireNonNull(processingEnv.getElementUtils().getTypeElement(type),
                        type);
                read = new ElementTagTypes(processingEnv.getElementUtils()).tagType(element).orElseThrow();
            }
            return false;
        }
    }
}
