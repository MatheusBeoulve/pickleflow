package io.pickleflow.processor;

import io.pickleflow.gherkin.model.SourceLocation;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.interchange.bindings.Bindings;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.runtime.binding.FeaturePaths;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The compilation's bindings in the interchange format: its arounds, observers, tag policies, configurers, locks and
 * pools, each with the query and tag it applies to and where it is declared, for tools that know no Java.
 */
final class BindingsWriter {

    private final Function<Element, @Nullable SourceLocation> sources;
    private final Map<String, List<String>> directoriesByPackage;
    private final Set<String> ids = new HashSet<>();
    private final List<Bindings.Binding> bindings = new ArrayList<>();

    private BindingsWriter(Function<Element, @Nullable SourceLocation> sources, List<String> featurePaths) {
        this.sources = sources;
        Map<String, Set<String>> directories = new TreeMap<>();
        for (String path : featurePaths) {
            String normalized = path.replace('\\', '/');
            int slash = normalized.lastIndexOf('/');
            directories.computeIfAbsent(FeaturePaths.packageOf(normalized), key -> new TreeSet<>())
                    .add(slash < 0 ? "" : normalized.substring(0, slash));
        }
        Map<String, List<String>> lists = new TreeMap<>();
        directories.forEach((pkg, names) -> lists.put(pkg, List.copyOf(names)));
        this.directoriesByPackage = lists;
    }

    /**
     * @param glue        the compilation's glue
     * @param tags        its tags, with their policies, configurers, locks and pools
     * @param fingerprint  the fingerprint of the vocabulary written with them
     * @param featurePaths the compilation's feature files, relative to the class path, which give the directories
     *                     package glue applies to
     * @param sources      where an element is declared, relative to the document
     * @return the bindings
     */
    static Bindings of(GlueReader.Glue glue, List<SpecificationWriter.Tag> tags, String fingerprint,
                       List<String> featurePaths, Function<Element, @Nullable SourceLocation> sources) {
        BindingsWriter writer = new BindingsWriter(sources, featurePaths);
        for (GlueReader.GlueAround around : glue.arounds()) {
            writer.add(Bindings.Binding.of(Bindings.Kind.AROUND, writer.id(symbol(around.owner(), around.method())))
                    .withScope(around.scope(), around.phase().name().toLowerCase(Locale.ROOT))
                    .withWhere(where(around.filter())).withOrder(around.order())
                    .withFeatureDirectories(writer.directories(around.reach())), around.method());
        }
        for (GlueReader.GlueObserver observer : glue.observers()) {
            writer.add(Bindings.Binding.of(Bindings.Kind.OBSERVER,
                            writer.id(symbol(observer.owner(), observer.method())))
                    .withObserves(simpleName(observer.event())).withOrder(observer.order())
                    .withFeatureDirectories(writer.directories(observer.reach())), observer.method());
        }
        for (SpecificationWriter.Tag tag : tags) {
            String name = tag.type().name();
            GlueReader.Policy policy = tag.policy();
            if (policy != null) {
                writer.add(Bindings.Binding.of(Bindings.Kind.POLICY,
                                writer.id(name + ":" + policy.middleware().getQualifiedName()))
                        .withTag(name).withWhere(where(policy.filter())).withOrder(policy.order()),
                        policy.middleware());
            }
            for (GlueReader.Configurer configurer : tag.configurers()) {
                writer.configurer(configurer, name);
            }
            var resource = tag.resource();
            if (resource != null) {
                writer.add(Bindings.Binding.of(Bindings.Kind.LOCK, writer.id(name + ":lock"))
                        .withTag(name)
                        .withResource(resource.name(), resource.access().name().toLowerCase(Locale.ROOT), 0)
                        .withAccessAttribute(resource.accessAttribute()),
                        tag.annotation());
            }
            var pool = tag.pool();
            if (pool != null) {
                writer.add(Bindings.Binding.of(Bindings.Kind.POOL, writer.id(name + ":pool"))
                        .withTag(name).withResource(pool.name(), "", pool.size()), tag.annotation());
            }
        }
        for (GlueReader.Configurer configurer : glue.configurers()) {
            writer.configurer(configurer, "");
        }
        return new Bindings("pickleflow-processor", fingerprint, writer.bindings);
    }

    private void configurer(GlueReader.Configurer configurer, String tag) {
        String implementation = configurer.implementation().getQualifiedName().toString();
        add(Bindings.Binding.of(Bindings.Kind.CONFIGURER, id(tag.isEmpty() ? implementation : tag + ":"
                        + implementation))
                .withTag(tag).withWhere(where(configurer.filter())).withOrder(configurer.order()),
                configurer.implementation());
    }

    private void add(Bindings.Binding binding, Element declared) {
        SourceLocation source = sources.apply(declared);
        bindings.add(source == null ? binding : binding.withSource(new Bindings.Source(source.uri(),
                source.at().line(), source.at().column(), source.symbol())));
    }

    /** {@code base}, or it with a number when taken, as overloads share a name. */
    private String id(String base) {
        String id = base;
        for (int i = 2; !ids.add(id); i++) {
            id = base + "#" + i;
        }
        return id;
    }

    private static String symbol(TypeElement owner, Element method) {
        return owner.getQualifiedName() + "#" + method.getSimpleName();
    }

    /** A filter as the PickleFlow query it stands for: its queries and tags, all of them. */
    static String where(GlueFilter filter) {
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

    /**
     * The directories, relative to the class path, of the features a package's glue reaches, as their paths give
     * their package; empty for glue reaching every feature. Package glue no feature file is in reaches the directory
     * its package names, where none is yet.
     */
    private List<String> directories(GlueReader.Reach reach) {
        if (!reach.visibility().equals("PACKAGE")) {
            return List.of();
        }
        return directoriesByPackage.getOrDefault(reach.packageName(),
                List.of(reach.packageName().replace('.', '/')));
    }

    private static String simpleName(TypeMirror type) {
        return type instanceof DeclaredType declared ? declared.asElement().getSimpleName().toString()
                : type.toString();
    }
}
