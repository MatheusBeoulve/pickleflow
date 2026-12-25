package io.github.pickleflow.glue.rules;

import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.query.QueryText;
import io.github.pickleflow.gherkin.model.step.FeatureDirectories;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueProblem;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Glue written out in the interchange formats: its vocabulary, its bindings and its problems, the same from every host
 * that reads glue, so tools and contract tests compare what hosts read.
 */
public final class GlueExports {

    private GlueExports() {}

    /**
     * Where a host finds the source of what it read; each answer is {@code null} when it has none.
     *
     * @param <C> what stands for a class
     * @param <M> what stands for a method
     */
    public interface Positions<C, M> {

        /**
         * @param owner a class
         * @return where it is declared
         */
        @Nullable SourceLocation forClass(C owner);

        /**
         * @param owner  a class
         * @param method one of its methods
         * @return where the method is declared
         */
        @Nullable SourceLocation forMethod(C owner, M method);

        /**
         * @param owner  a class
         * @param method one of its methods, or {@code null} for the class itself
         * @return where it is declared, for a binding
         */
        Bindings.@Nullable Source bindingSource(C owner, @Nullable M method);

        /**
         * @param owner  a class
         * @param method one of its methods, or {@code null} for the class itself
         * @return where it is declared, for a diagnostic
         */
        DiagnosticReport.@Nullable Location diagnosticLocation(C owner, @Nullable M method);
    }

    /**
     * @param <C> what stands for a class
     * @param <M> what stands for a method
     * @return positions that know no source
     */
    public static <C, M> Positions<C, M> noPositions() {
        return new Positions<>() {
            @Override
            public @Nullable SourceLocation forClass(C owner) {
                return null;
            }

            @Override
            public @Nullable SourceLocation forMethod(C owner, M method) {
                return null;
            }

            @Override
            public Bindings.@Nullable Source bindingSource(C owner, @Nullable M method) {
                return null;
            }

            @Override
            public DiagnosticReport.@Nullable Location diagnosticLocation(C owner, @Nullable M method) {
                return null;
            }
        };
    }

    /**
     * @param <C>       what stands for a class
     * @param <M>       what stands for a method
     * @param glue      the glue read
     * @param backend   what it was read with
     * @param positions where its sources are
     * @return its problems as diagnostics, each message naming the class and method at fault
     */
    public static <C, M> List<DiagnosticReport.Diagnostic> diagnostics(Glue<C, M> glue, GlueBackend<C, M, ?> backend,
                                                                       Positions<C, M> positions) {
        List<DiagnosticReport.Diagnostic> diagnostics = new ArrayList<>();
        for (GlueProblem<C, M> problem : glue.problems()) {
            C owner = problem.owner();
            M method = problem.method();
            String message = owner == null ? problem.message()
                    : backend.binaryName(owner) + (method == null ? "" : "#" + backend.name(method)) + ": "
                    + problem.message();
            DiagnosticReport.Location location = owner == null ? null : positions.diagnosticLocation(owner, method);
            diagnostics.add(new DiagnosticReport.Diagnostic(problem.code(), problem.problem().severity(), message,
                    location, problem.arguments(), List.of(), problem.lists()));
        }
        return diagnostics;
    }

    /**
     * @param <C>       what stands for a class
     * @param <M>       what stands for a method
     * @param glue      the glue read
     * @param backend   what it was read with
     * @param dialects  the Gherkin dialects features are written in
     * @param origin    who made the vocabulary, or {@code null}
     * @param featurePaths the paths of the project's features, such as {@code features/shop/cart.feature}: the
     *                     directories package glue reaches, as {@link #bindings bindings} name them
     * @param positions where its sources are
     * @return the vocabulary the glue gives features: its tags, steps, parameter types and converters, the steps and
     *         parameter types of package glue limited to the feature directories of its package
     */
    public static <C, M> GherkinVocabulary vocabulary(Glue<C, M> glue, GlueBackend<C, M, ?> backend,
                                                      GherkinDialects dialects,
                                                      GherkinVocabulary.@Nullable Origin origin,
                                                      Collection<String> featurePaths,
                                                      Positions<C, M> positions) {
        Map<String, Set<String>> directories = directoriesByPackage(featurePaths);
        Map<String, TagType> tags = new LinkedHashMap<>();
        for (TagDeclaration<C> tag : glue.tags()) {
            TagType type = tag.type();
            if (type.source() == null) {
                type = type.withSource(positions.forClass(tag.declaration()));
            }
            tags.putIfAbsent(type.id(), type);
        }
        Map<String, StepType> steps = new LinkedHashMap<>();
        for (GlueStep<C, M> step : glue.steps()) {
            StepType type = step.stepType();
            if (type.source() == null) {
                type = type.withSource(positions.forMethod(step.owner(), step.method()));
            }
            steps.putIfAbsent(type.id(), type.withFeatureDirectories(directoriesFor(step.reach(), directories)));
        }
        GherkinVocabulary.Builder builder = GherkinVocabulary.builder()
                .dialects(dialects)
                .tagTypes(tags.values())
                .stepTypes(steps.values());
        Map<Converter<C, M>, Set<String>> served = servedByConverter(glue.steps());
        Set<String> docStringTypes = new LinkedHashSet<>();
        List<GherkinVocabulary.Converter> converters = new ArrayList<>();
        for (Converter<C, M> converter : glue.converters()) {
            ParameterTypeSchema parameterType = converter.parameterType();
            if (converter.kind() == ConverterKind.PARAMETER_TYPE && parameterType != null) {
                if (parameterType.source() == null) {
                    parameterType = parameterType.withSource(positions.forMethod(converter.owner(), converter.method()));
                }
                builder.parameterType(
                        parameterType.withFeatureDirectories(directoriesFor(converter.reach(), directories)));
                continue;
            }
            GherkinVocabulary.Converter.Kind kind = switch (converter.kind()) {
                case DOC_STRING_TYPE -> GherkinVocabulary.Converter.Kind.DOC_STRING;
                case DATA_TABLE_TYPE -> GherkinVocabulary.Converter.Kind.DATA_TABLE;
                case DEFAULT, PARAMETER_TYPE -> GherkinVocabulary.Converter.Kind.DEFAULT;
            };
            if (converter.kind() == ConverterKind.DOC_STRING_TYPE) {
                docStringTypes.addAll(converter.contentTypes());
            }
            converters.add(new GherkinVocabulary.Converter(kind, String.join(",", converter.contentTypes()),
                    JvmTypes.simple(converter.type()), List.copyOf(served.getOrDefault(converter, Set.of())),
                    positions.forMethod(converter.owner(), converter.method())));
        }
        return builder.docStringTypes(docStringTypes).converters(converters).origin(origin).build();
    }

    /** The ids of the steps each converter serves. */
    private static <C, M> Map<Converter<C, M>, Set<String>> servedByConverter(List<GlueStep<C, M>> steps) {
        Map<Converter<C, M>, Set<String>> served = new HashMap<>();
        for (GlueStep<C, M> step : steps) {
            String id = step.stepType().id();
            for (Conversion<C, M> conversion : step.conversions()) {
                Converter<C, M> through = switch (conversion) {
                    case Conversion.Converted<C, M> converted -> converted.converter();
                    case Conversion.Defaulted<C, M> defaulted -> defaulted.converter();
                    case Conversion.Raw<C, M> raw -> null;
                    case Conversion.Parsed<C, M> parsed -> null;
                };
                if (through != null) {
                    served.computeIfAbsent(through, k -> new LinkedHashSet<>()).add(id);
                }
            }
            TableConversion<C, M> table = step.table();
            if (table != null) {
                serve(served, table.converter(), id);
                serve(served, table.defaultConverter(), id);
            }
            DocConversion<C, M> doc = step.docString();
            if (doc != null) {
                for (Converter<C, M> converter : doc.converters()) {
                    serve(served, converter, id);
                }
                serve(served, doc.defaultConverter(), id);
            }
        }
        return served;
    }

    private static <C, M> void serve(Map<Converter<C, M>, Set<String>> served, @Nullable Converter<C, M> converter,
                                     String stepId) {
        if (converter != null) {
            served.computeIfAbsent(converter, k -> new LinkedHashSet<>()).add(stepId);
        }
    }

    /**
     * @param <C>          what stands for a class
     * @param <M>          what stands for a method
     * @param glue         the glue read
     * @param backend      what it was read with
     * @param producer     who writes the bindings
     * @param fingerprint  the fingerprint of the vocabulary they go with
     * @param featurePaths the paths of the features run, such as {@code features/shop/cart.feature}: the
     *                     directories package glue reaches
     * @param positions    where its sources are
     * @return the bindings of the glue: its arounds, observers, policies, configurers, locks and pools
     */
    public static <C, M> Bindings bindings(Glue<C, M> glue, GlueBackend<C, M, ?> backend, String producer,
                                           String fingerprint, Collection<String> featurePaths,
                                           Positions<C, M> positions) {
        Map<String, Set<String>> directories = directoriesByPackage(featurePaths);
        Set<String> ids = new HashSet<>();
        List<Bindings.Binding> list = new ArrayList<>();
        for (Hook<C, M> around : glue.hooks()) {
            list.add(Bindings.Binding.of(Bindings.Kind.AROUND,
                            uniqueId(ids, backend.binaryName(around.owner()) + "#" + backend.name(around.method())))
                    .withScope(around.scope(), around.phase().name().toLowerCase(Locale.ROOT))
                    .withWhere(where(around.filter()))
                    .withOrder(around.order())
                    .withFeatureDirectories(directoriesFor(around.reach(), directories))
                    .withSource(positions.bindingSource(around.owner(), around.method())));
        }
        for (Observer<C, M> observer : glue.observers()) {
            list.add(Bindings.Binding.of(Bindings.Kind.OBSERVER,
                            uniqueId(ids, backend.binaryName(observer.owner()) + "#" + backend.name(observer.method())))
                    .withObserves(JvmTypes.simple(observer.event()))
                    .withOrder(observer.order())
                    .withFeatureDirectories(directoriesFor(observer.reach(), directories))
                    .withSource(positions.bindingSource(observer.owner(), observer.method())));
        }
        for (TagDeclaration<C> tag : glue.tags()) {
            String name = tag.type().name();
            Bindings.Source tagSource = positions.bindingSource(tag.declaration(), null);
            var policy = tag.policy();
            if (policy != null) {
                list.add(Bindings.Binding.of(Bindings.Kind.POLICY,
                                uniqueId(ids, name + ":" + backend.binaryName(policy.middleware())))
                        .withTag(name).withWhere(where(policy.filter())).withOrder(policy.order())
                        .withSource(positions.bindingSource(policy.middleware(), null)));
            }
            for (Configurer<C> configurer : tag.configurers()) {
                list.add(Bindings.Binding.of(Bindings.Kind.CONFIGURER,
                                uniqueId(ids, name + ":" + backend.binaryName(configurer.implementation())))
                        .withTag(name).withWhere(where(configurer.filter())).withOrder(configurer.order())
                        .withSource(positions.bindingSource(configurer.implementation(), null)));
            }
            var resource = tag.resource();
            if (resource != null) {
                list.add(Bindings.Binding.of(Bindings.Kind.LOCK, uniqueId(ids, name + ":lock"))
                        .withTag(name)
                        .withResource(resource.name(), resource.access().name().toLowerCase(Locale.ROOT), 0)
                        .withAccessAttribute(resource.accessAttribute())
                        .withSource(tagSource));
            }
            var pool = tag.pool();
            if (pool != null) {
                list.add(Bindings.Binding.of(Bindings.Kind.POOL, uniqueId(ids, name + ":pool"))
                        .withTag(name).withResource(pool.name(), "", pool.size())
                        .withSource(tagSource));
            }
        }
        for (Configurer<C> configurer : glue.configurers()) {
            C subject = configurer.subject();
            String id = backend.binaryName(configurer.implementation());
            list.add(Bindings.Binding.of(Bindings.Kind.CONFIGURER,
                            uniqueId(ids, subject != null ? backend.binaryName(subject) + ":" + id : id))
                    .withTag("").withWhere(where(configurer.filter())).withOrder(configurer.order())
                    .withSource(positions.bindingSource(subject != null ? subject : configurer.implementation(),
                            null)));
        }
        return new Bindings(producer, fingerprint, list);
    }

    /** The directories of the features, by the package each names. */
    private static Map<String, Set<String>> directoriesByPackage(Collection<String> featurePaths) {
        Map<String, Set<String>> directories = new TreeMap<>();
        for (String path : featurePaths) {
            String normalized = path.replace('\\', '/');
            directories.computeIfAbsent(FeaturePaths.packageOf(normalized), k -> new TreeSet<>())
                    .add(FeatureDirectories.directoryOf(normalized));
        }
        return directories;
    }

    /** The feature directories package glue reaches: those of its package's features, else its package's path. */
    private static List<String> directoriesFor(Reach reach, Map<String, Set<String>> directories) {
        if (reach.visibility() != Visibility.PACKAGE) {
            return List.of();
        }
        Set<String> found = directories.get(reach.packageName());
        return found != null ? List.copyOf(found) : List.of(reach.packageName().replace('.', '/'));
    }

    private static String uniqueId(Set<String> ids, String base) {
        String id = base;
        for (int i = 2; !ids.add(id); i++) {
            id = base + "#" + i;
        }
        return id;
    }

    /**
     * @param filter a {@code @Where} filter
     * @return it as one tag query, empty when it holds nothing
     */
    public static String where(GlueFilter filter) {
        List<String> parts = new ArrayList<>();
        for (String query : filter.queries()) {
            String parenthesized = QueryText.parenthesize(query);
            if (!parenthesized.isEmpty()) {
                parts.add(parenthesized);
            }
        }
        for (GlueFilter.TagCondition condition : filter.conditions()) {
            parts.add(QueryText.tagQuery(condition.type(), condition.attributes()));
        }
        return parts.isEmpty() ? "" : QueryText.andAll(parts);
    }
}
