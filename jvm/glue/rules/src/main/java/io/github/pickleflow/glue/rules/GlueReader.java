package io.github.pickleflow.glue.rules;

import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.rules.internal.ConfigurerReader;
import io.github.pickleflow.glue.rules.internal.ContextAnnotationRules;
import io.github.pickleflow.glue.rules.internal.ConverterReader;
import io.github.pickleflow.glue.rules.internal.GlueMembers;
import io.github.pickleflow.glue.rules.internal.HookReader;
import io.github.pickleflow.glue.rules.internal.Reading;
import io.github.pickleflow.glue.rules.internal.StepReader;
import io.github.pickleflow.glue.rules.internal.TagReader;
import io.github.pickleflow.glue.rules.internal.WhereFilters;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads PickleFlow glue (steps, converters, hooks, observers, {@code @Meta} tags and their behavior) and the glue of
 * the {@link GlueDialect dialects} in use, over a {@link GlueBackend}: the one implementation of the JVM glue rules,
 * which every host reads glue with.
 *
 * <p>A dialect is in use when its {@linkplain GlueDialect#marker() marker} class resolves through the backend. One
 * reader reads once: make another to read again.</p>
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 * @since 0.1.0
 */
public final class GlueReader<C, M, A> {

    /** {@code @Step}. */
    public static final String STEP = "io.github.pickleflow.glue.annotation.api.Step";
    /** {@code @Around}. */
    public static final String AROUND = "io.github.pickleflow.glue.annotation.api.Around";
    /** {@code @Where}. */
    public static final String WHERE = "io.github.pickleflow.glue.annotation.api.Where";
    /** {@code @Glue}. */
    public static final String GLUE = "io.github.pickleflow.glue.annotation.api.Glue";
    /** The argument of a problem naming the step pattern at fault, as written but stripped. */
    public static final String PATTERN = "pattern";
    /** The argument of a problem naming the method parameter at fault. */
    public static final String PARAMETER = "parameter";
    /** The argument of a problem naming the annotation attribute at fault. */
    public static final String ATTRIBUTE = "attribute";
    /** The argument of a problem naming the {@code @Where} query at fault. */
    public static final String QUERY = "query";
    /** The argument of a problem naming the hook scope at fault, as written but stripped. */
    public static final String SCOPE = "scope";
    /**
     * The argument of a problem naming the annotation at fault, by its binary name, as it is written on the class,
     * field or method: itself, or the composed annotation carrying it.
     */
    public static final String ANNOTATION = "annotation";
    /** {@code @Observer}. */
    public static final String OBSERVER = "io.github.pickleflow.glue.annotation.api.Observer";
    /** {@code @ParameterType}. */
    public static final String PARAMETER_TYPE = "io.github.pickleflow.glue.annotation.api.ParameterType";
    /** {@code @DataTableType}. */
    public static final String DATA_TABLE_TYPE = "io.github.pickleflow.glue.annotation.api.DataTableType";
    /** {@code @DocStringType}. */
    public static final String DOC_STRING_TYPE = "io.github.pickleflow.glue.annotation.api.DocStringType";
    /** {@code @DefaultConverter}. */
    public static final String DEFAULT_CONVERTER = "io.github.pickleflow.glue.annotation.api.DefaultConverter";
    /** {@code @Transpose}. */
    public static final String TRANSPOSE = "io.github.pickleflow.glue.annotation.api.Transpose";
    /** {@code @PolicyBy}. */
    public static final String POLICY_BY = "io.github.pickleflow.platform.api.PolicyBy";
    /** {@code @ConfiguredBy}. */
    public static final String CONFIGURED_BY = "io.github.pickleflow.platform.api.ConfiguredBy";
    /** {@code @SharedResource}. */
    public static final String SHARED_RESOURCE = "io.github.pickleflow.platform.api.SharedResource";
    /** {@code @Group}. */
    public static final String GROUP = "io.github.pickleflow.platform.api.Group";
    /** {@code @Meta}. */
    public static final String META = "io.github.pickleflow.gherkin.annotation.api.Meta";
    /** The run an around wraps. */
    public static final String EXECUTION = "io.github.pickleflow.platform.api.Execution";
    /** What a policy is. */
    public static final String MIDDLEWARE = "io.github.pickleflow.platform.api.Middleware";
    /** What a configurer is. */
    public static final String CONFIGURER = "io.github.pickleflow.platform.api.Configurer";
    /** {@code ContextConfigurer}: a configurer giving a scenario its context, one per scenario. */
    public static final String CONTEXT_CONFIGURER = "io.github.pickleflow.platform.api.ContextConfigurer";
    /** What an observer observes. */
    public static final String EVENT = "io.github.pickleflow.platform.api.Event";
    /** A step's table. */
    public static final String DATA_TABLE = "io.github.pickleflow.gherkin.model.DataTable";
    /** A step's DocString. */
    public static final String DOC_STRING = "io.github.pickleflow.gherkin.model.DocString";

    /** The scopes a hook may wrap. */
    public static final Set<String> SCOPES = Set.of("run", "feature", "rule", "scenario", "step");
    /** The scope of the whole run. */
    public static final String RUN = "run";

    /** The annotations PickleFlow glue and tags are declared with, directly or composed. */
    public static final Set<String> ROOTS = Set.of(STEP, AROUND, WHERE, GLUE, OBSERVER, PARAMETER_TYPE,
            DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT_CONVERTER, POLICY_BY, CONFIGURED_BY, SHARED_RESOURCE, GROUP,
            META);

    private final Reading<C, M, A> reading;
    private final GlueBackend<C, M, A> backend;
    private boolean read;

    /**
     * @param backend  what reads the host's code
     * @param dialects the dialects that may be in use; those whose marker does not resolve are not
     */
    public GlueReader(GlueBackend<C, M, A> backend, List<GlueDialect> dialects) {
        this.reading = new Reading<>(backend, dialects);
        this.backend = reading.backend();
    }

    /**
     * @return the dialects in use
     */
    public List<GlueDialect> dialects() {
        return reading.dialects();
    }

    /**
     * Reads the glue.
     *
     * @return the glue, and what is wrong with it
     * @throws IllegalStateException if this reader read already
     */
    public Glue<C, M> read() {
        if (read) {
            throw new IllegalStateException("a glue reader reads once");
        }
        read = true;
        List<C> glueTypes = glueTypes();
        GlueMembers<C, M, A> members = new GlueMembers<>(reading);
        WhereFilters<C, M, A> filters = new WhereFilters<>(reading);
        ContextAnnotationRules<C, M, A> contextRules = new ContextAnnotationRules<>(reading, members);
        ConfigurerReader<C, M, A> configurerReader = new ConfigurerReader<>(reading, members, filters, contextRules);
        HookReader<C, M, A> hookReader = new HookReader<>(reading, members, filters);

        for (C type : glueTypes) {
            if (backend.origin(type) == GlueBackend.Origin.LOCAL && backend.kind(type) == ClassKind.ANNOTATION) {
                filters.validateWhereAliases(type);
            }
        }

        List<TagDeclaration<C>> tags = new TagReader<>(reading, members, filters, configurerReader).read(glueTypes);
        List<Converter<C, M>> converters = new ConverterReader<>(reading, members).read(glueTypes);
        StepReader<C, M, A> stepReader = new StepReader<>(reading, members, filters, converters);
        List<GlueStep<C, M>> steps = stepReader.read(glueTypes);
        List<Hook<C, M>> hooks = hookReader.readHooks(glueTypes);
        List<Observer<C, M>> observers = hookReader.readObservers(glueTypes);
        List<Configurer<C>> configurers = configurerReader.readConfigured(glueTypes);
        configurerReader.checkContexts(configurers);

        Map<String, C> localGlue = new LinkedHashMap<>();
        steps.forEach(s -> addLocal(localGlue, s.owner()));
        converters.forEach(c -> addLocal(localGlue, c.owner()));
        hooks.forEach(h -> addLocal(localGlue, h.owner()));
        observers.forEach(o -> addLocal(localGlue, o.owner()));
        contextRules.checkExclusive(localGlue.values());
        contextRules.checkUnsupported(localGlue.values());
        List<C> localTags = tags.stream()
                .map(TagDeclaration::declaration)
                .filter(type -> backend.origin(type) == GlueBackend.Origin.LOCAL)
                .toList();
        return new Glue<>(steps, converters, hooks, observers, tags, configurers, List.copyOf(localGlue.values()),
                localTags, reading.problems(), stepReader.brokenSteps());
    }

    /** The classes carrying the annotations glue and tags are declared with, or the dialects', by binary name. */
    private List<C> glueTypes() {
        Set<String> roots = new LinkedHashSet<>(ROOTS);
        for (GlueDialect dialect : reading.dialects()) {
            roots.addAll(dialect.annotations());
        }
        Map<String, C> byName = new HashMap<>();
        for (C type : backend.classes(roots)) {
            byName.putIfAbsent(backend.binaryName(type), type);
        }
        List<C> glueTypes = new ArrayList<>(byName.values());
        glueTypes.sort(Comparator.comparing(backend::binaryName));
        return glueTypes;
    }

    private void addLocal(Map<String, C> localGlue, C owner) {
        if (backend.origin(owner) == GlueBackend.Origin.LOCAL) {
            localGlue.putIfAbsent(backend.binaryName(owner), owner);
        }
    }
}
