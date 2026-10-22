package io.pickleflow.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.JavaFile;
import io.pickleflow.processor.ProcessorModel.MetaTagDecl;
import io.pickleflow.processor.api.GlueProvider;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Generated;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.Writer;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Compile-time annotation processor validating Extended Gherkin glue/expressions and generating thin zero-reflection
 * per-class {@link GlueProvider} and {@code @Meta} {@link io.pickleflow.processor.api.TagConverter} implementations
 * via Palantir JavaPoet.
 */
@SupportedAnnotationTypes("*")
@SupportedOptions(PickleFlowProcessor.OPT_SUPPRESS_GENERATED_TIMESTAMP)
public final class PickleFlowProcessor extends AbstractProcessor {

    static final String OPT_SUPPRESS_GENERATED_TIMESTAMP = "pickleflow.suppressGeneratedTimestamp";

    private @Nullable ModelExtractor extractor;
    private final Set<String> writtenConverters = new HashSet<>();
    private final Set<String> writtenGlues = new LinkedHashSet<>();
    private boolean serviceWritten;

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.extractor = new ModelExtractor(
                processingEnv.getElementUtils(),
                processingEnv.getTypeUtils(),
                processingEnv.getMessager());
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        ModelExtractor model = Objects.requireNonNull(this.extractor, "extractor not initialized");
        if (roundEnv.processingOver()) {
            if (!serviceWritten && !writtenGlues.isEmpty() && !roundEnv.errorRaised() && !model.hasErrors()) {
                serviceWritten = true;
                writeServiceFile(GlueProvider.class.getName(), List.copyOf(writtenGlues));
            }
            return false;
        }
        if (roundEnv.errorRaised() || roundEnv.getRootElements().isEmpty()) {
            return false;
        }

        model.extractRound(roundEnv);
        if (!model.hasDeclarations()) {
            return false;
        }

        model.resolvePendingSteps();
        if (model.hasErrors()) {
            return false;
        }

        boolean emitGenerated = processingEnv.getElementUtils().getTypeElement(Generated.class.getName()) != null;
        boolean suppressTimestamp = Boolean.parseBoolean(
                processingEnv.getOptions().getOrDefault(OPT_SUPPRESS_GENERATED_TIMESTAMP, "false"));
        @Nullable String generatedDate = suppressTimestamp
                ? null
                : DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(ChronoUnit.SECONDS));

        for (MetaTagDecl meta : model.metaTags().values()) {
            String converterQName = meta.converterClass().canonicalName();
            if (meta.fromCurrentCompilation() && writtenConverters.add(converterQName)) {
                model.recordGeneratedType(converterQName);
                writeJavaFile(TagConverterGenerator.generate(
                        meta,
                        model.metaTags(),
                        generatedAnnotation(emitGenerated, generatedDate, meta.qualifiedName())));
            }
        }

        if (model.hasGlueDeclarations()) {
            List<GlueGenerator.GeneratedGlue> generatedGlues =
                    GlueGenerator.generateAll(model, emitGenerated, generatedDate);
            for (GlueGenerator.GeneratedGlue glue : generatedGlues) {
                if (writtenGlues.add(glue.qualifiedName())) {
                    model.recordGeneratedType(glue.qualifiedName());
                    writeJavaFile(glue.javaFile());
                }
            }
        }

        return false;
    }

    static @Nullable AnnotationSpec generatedAnnotation(
            boolean enabled,
            @Nullable String isoDate,
            String sourceCanonicalName) {
        if (!enabled) {
            return null;
        }
        AnnotationSpec.Builder builder = AnnotationSpec.builder(Generated.class)
                .addMember("value", "$S", PickleFlowProcessor.class.getName());
        if (isoDate != null) {
            builder.addMember("date", "$S", isoDate);
        }
        builder.addMember("comments", "$S", "Generated from " + sourceCanonicalName);
        return builder.build();
    }

    private void writeJavaFile(JavaFile javaFile) {
        try {
            javaFile.writeTo(processingEnv.getFiler());
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    "Failed to write generated source " + javaFile.typeSpec().name() + ": " + e.getMessage());
        }
    }

    private void writeServiceFile(String serviceInterface, List<String> implementations) {
        try {
            FileObject resource = processingEnv.getFiler().createResource(
                    StandardLocation.CLASS_OUTPUT,
                    "",
                    "META-INF/services/" + serviceInterface);
            try (Writer out = resource.openWriter()) {
                for (String impl : implementations) {
                    out.write(impl);
                    out.write('\n');
                }
            }
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    "Failed to write META-INF/services/" + serviceInterface + ": " + e.getMessage());
        }
    }
}
