package io.github.pickleflow.compat.cucumber.glue;

import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.DialectConfigurer;
import io.github.pickleflow.glue.model.api.DialectContext;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code cucumber-spring} {@link GlueDialect}: the one class carrying {@code @CucumberContextConfiguration}, with
 * its Spring test annotations, configures every scenario, as Cucumber's Spring backend configures each. It binds
 * {@code SpringTestConfigurer} of {@code pickleflow-starter-spring-boot-test} to that class, which then runs each
 * scenario as a Spring test in the context the class describes, glue made as Spring beans. It is in use where
 * {@code cucumber-spring} is on the class path; the step definitions, hooks and converters themselves are the
 * {@link CucumberGlueDialect Cucumber dialect}'s.
 *
 * @since 0.1.0
 */
public final class CucumberSpringGlueDialect implements GlueDialect {

    private static final String OWNER = "cucumber-spring";
    private static final String CONFIGURER_MISSING = "CONFIGURER_MISSING";
    private static final String CONTEXT_CONFIGURATION_AMBIGUOUS = "CONTEXT_CONFIGURATION_AMBIGUOUS";
    private static final CodeCatalog CODES = new CodeCatalog(OWNER, List.of(
            new CodeCatalog.Code(CONFIGURER_MISSING, DiagnosticReport.Severity.ERROR,
                    "A @CucumberContextConfiguration class where pickleflow-starter-spring-boot-test, which runs it, "
                            + "is not on the class path", "", List.of()),
            new CodeCatalog.Code(CONTEXT_CONFIGURATION_AMBIGUOUS, DiagnosticReport.Severity.ERROR,
                    "One of several classes carrying @CucumberContextConfiguration, where one configures the run",
                    "", List.of(new CodeCatalog.Argument("classes", true, "the classes carrying it")))));

    private static final String CONTEXT_CONFIGURATION = "io.cucumber.spring.CucumberContextConfiguration";
    /** The configurer it binds, of {@code pickleflow-starter-spring-boot-test}. */
    static final String CONFIGURER = "io.github.pickleflow.starter.springboot.test.SpringTestConfigurer";

    /** Creates the dialect, for {@link java.util.ServiceLoader}. */
    public CucumberSpringGlueDialect() {}

    @Override
    public String id() {
        return OWNER;
    }

    @Override
    public String marker() {
        return CONTEXT_CONFIGURATION;
    }

    @Override
    public Set<String> annotations() {
        return Set.of(CONTEXT_CONFIGURATION);
    }

    @Override
    public CodeCatalog problemCodes() {
        return CODES;
    }

    @Override
    public <C, M, A> boolean declaresGlue(DialectContext<C, M, A> context, C owner) {
        return configures(context.backend(), owner);
    }

    @Override
    public <C, M, A> Contribution read(DialectContext<C, M, A> context, C owner, M method) {
        return Contribution.EMPTY;
    }

    @Override
    public <C, M, A> List<DialectConfigurer> configurers(DialectContext<C, M, A> context, C owner) {
        GlueBackend<C, M, A> backend = context.backend();
        if (!configures(backend, owner)) {
            return List.of();
        }
        List<String> configuring = new ArrayList<>();
        for (C type : backend.classes(Set.of(CONTEXT_CONFIGURATION))) {
            if (configures(backend, type)) {
                configuring.add(backend.binaryName(type));
            }
        }
        if (configuring.size() > 1) {
            List<String> sorted = configuring.stream().sorted().toList();
            context.report(owner, null, CONTEXT_CONFIGURATION_AMBIGUOUS, backend.simpleName(owner)
                    + " is one of " + sorted.size() + " classes carrying @CucumberContextConfiguration, where one "
                    + "configures the run: " + String.join(", ", sorted), Map.of(), Map.of("classes", sorted));
            return List.of();
        }
        if (backend.resolve(CONFIGURER) == null) {
            context.report(owner, null, CONFIGURER_MISSING, backend.simpleName(owner) + " carries "
                    + "@CucumberContextConfiguration, which pickleflow-starter-spring-boot-test runs: add it to the "
                    + "test class path", Map.of(), Map.of());
            return List.of();
        }
        return List.of(new DialectConfigurer(CONFIGURER, 0));
    }

    @Override
    public <C, M, A> boolean isTransposed(DialectContext<C, M, A> context, M method, int parameter) {
        return false;
    }

    @Override
    public @Nullable TypeAdapter dataTableAdapter(JvmType parameterType) {
        return null;
    }

    @Override
    public @Nullable TypeAdapter docStringAdapter(JvmType parameterType) {
        return null;
    }

    private static <C, M, A> boolean configures(GlueBackend<C, M, A> backend, C type) {
        return backend.directAnnotation(type, CONTEXT_CONFIGURATION) != null;
    }
}
