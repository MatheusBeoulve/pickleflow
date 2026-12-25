package io.github.pickleflow.compat.cucumber.glue;

import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.DialectConfigurer;
import io.github.pickleflow.glue.model.api.DialectContext;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * cucumber-guice's configuration, read as PickleFlow glue: the class implementing {@code io.cucumber.guice.InjectorSource}
 * gives the injector every scenario's glue comes from, as under cucumber-guice. It binds the configurer of
 * {@code pickleflow-compat-cucumber-guice} that runs that injector; one class may implement it in a run.
 */
public final class CucumberGuiceGlueDialect implements GlueDialect {

    private static final String OWNER = "cucumber-guice";
    private static final String CONFIGURER_MISSING = "CONFIGURER_MISSING";
    private static final String INJECTOR_SOURCE_AMBIGUOUS = "INJECTOR_SOURCE_AMBIGUOUS";
    private static final CodeCatalog CODES = new CodeCatalog(OWNER, List.of(
            new CodeCatalog.Code(CONFIGURER_MISSING, DiagnosticReport.Severity.ERROR,
                    "A class implementing InjectorSource where pickleflow-compat-cucumber-guice, which runs it, is not "
                            + "on the class path", "", List.of()),
            new CodeCatalog.Code(INJECTOR_SOURCE_AMBIGUOUS, DiagnosticReport.Severity.ERROR,
                    "One of several classes implementing InjectorSource, where one gives the run its injector",
                    "", List.of(new CodeCatalog.Argument("classes", true, "the classes implementing it")))));

    private static final String INJECTOR_SOURCE = "io.cucumber.guice.InjectorSource";
    /** The configurer it binds, of {@code pickleflow-compat-cucumber-guice}. */
    static final String CONFIGURER = "io.github.pickleflow.compat.cucumber.guice.CucumberGuiceConfigurer";

    /** Creates the dialect, for {@link java.util.ServiceLoader}. */
    public CucumberGuiceGlueDialect() {}

    @Override
    public String id() {
        return OWNER;
    }

    @Override
    public String marker() {
        return INJECTOR_SOURCE;
    }

    /** None: an injector source is found by the interface it implements, among every class a host gives. */
    @Override
    public Set<String> annotations() {
        return Set.of();
    }

    @Override
    public CodeCatalog problemCodes() {
        return CODES;
    }

    @Override
    public <C, M, A> boolean declaresGlue(DialectContext<C, M, A> context, C owner) {
        return givesInjector(context.backend(), owner);
    }

    @Override
    public <C, M, A> Contribution read(DialectContext<C, M, A> context, C owner, M method) {
        return Contribution.EMPTY;
    }

    @Override
    public <C, M, A> List<DialectConfigurer> configurers(DialectContext<C, M, A> context, C owner) {
        GlueBackend<C, M, A> backend = context.backend();
        if (!givesInjector(backend, owner)) {
            return List.of();
        }
        List<String> giving = new ArrayList<>();
        for (C type : backend.classes(Set.of())) {
            if (givesInjector(backend, type)) {
                giving.add(backend.binaryName(type));
            }
        }
        if (giving.size() > 1) {
            List<String> sorted = giving.stream().sorted().toList();
            context.report(owner, null, INJECTOR_SOURCE_AMBIGUOUS, backend.simpleName(owner)
                    + " is one of " + sorted.size() + " classes implementing InjectorSource, where one gives the run "
                    + "its injector: " + String.join(", ", sorted), Map.of(), Map.of("classes", sorted));
            return List.of();
        }
        if (backend.resolve(CONFIGURER) == null) {
            context.report(owner, null, CONFIGURER_MISSING, backend.simpleName(owner) + " implements "
                    + "InjectorSource, which pickleflow-compat-cucumber-guice runs: add it to the test class path",
                    Map.of(), Map.of());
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

    /** A class cucumber-guice would make its injector source: a concrete class implementing InjectorSource. */
    private static <C, M, A> boolean givesInjector(GlueBackend<C, M, A> backend, C type) {
        return backend.kind(type) == ClassKind.CLASS
                && !backend.classModifiers(type).contains(JvmModifier.ABSTRACT)
                && implementsSource(backend, type, new HashSet<>());
    }

    private static <C, M, A> boolean implementsSource(GlueBackend<C, M, A> backend, C type, Set<String> seen) {
        for (String supertype : backend.supertypes(type)) {
            if (INJECTOR_SOURCE.equals(supertype)) {
                return true;
            }
            C resolved = seen.add(supertype) ? backend.resolve(supertype) : null;
            if (resolved != null && implementsSource(backend, resolved, seen)) {
                return true;
            }
        }
        return false;
    }
}
