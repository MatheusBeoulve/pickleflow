package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Policy;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.github.pickleflow.glue.rules.internal.AnnotationValues.text;
import static io.github.pickleflow.glue.rules.internal.AnnotationValues.unresolved;
import static io.github.pickleflow.glue.rules.GlueReader.GROUP;
import static io.github.pickleflow.glue.rules.GlueReader.MIDDLEWARE;
import static io.github.pickleflow.glue.rules.GlueReader.POLICY_BY;
import static io.github.pickleflow.glue.rules.GlueReader.SHARED_RESOURCE;

/**
 * Reads the {@code @Meta} tags and what they do to a run: the policy {@code @PolicyBy} wraps their scenarios in, the
 * configurers {@code @ConfiguredBy} gives them, the resource {@code @SharedResource} locks and the pool
 * {@code @Group} runs them in.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class TagReader<C, M, A> {

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final WhereFilters<C, M, A> filters;
    private final ConfigurerReader<C, M, A> configurers;
    private final GlueBackend<C, M, A> backend;

    public TagReader(Reading<C, M, A> reading, GlueMembers<C, M, A> members, WhereFilters<C, M, A> filters,
              ConfigurerReader<C, M, A> configurers) {
        this.reading = reading;
        this.members = members;
        this.filters = filters;
        this.configurers = configurers;
        this.backend = reading.backend();
    }

    /** The tags {@code glueTypes} declare; one whose behavior cannot be read is left out. */
    public List<TagDeclaration<C>> read(List<C> glueTypes) {
        List<TagDeclaration<C>> tags = new ArrayList<>();
        for (C type : glueTypes) {
            TagType tagType = reading.tagType(type);
            if (tagType == null) {
                continue;
            }
            A policyBy = backend.directAnnotation(type, POLICY_BY);
            List<A> configuredBy = configurers.configuredByAnnotations(backend.directAnnotations(type));
            WhereFilters.Filter filter = policyBy != null || !configuredBy.isEmpty() ? filters.tagFilter(type) : null;
            boolean filterRead = filter == null || !filter.failed();
            GlueFilter tagFilter = filter != null ? filter.data() : GlueFilter.NONE;
            Policy<C> policy = policyBy != null && filterRead ? policy(type, policyBy, tagFilter) : null;
            List<Configurer<C>> tagConfigurers = filterRead
                    ? configurers.configurers(type, null, type, null, configuredBy, tagFilter) : List.of();
            A shared = backend.directAnnotation(type, SHARED_RESOURCE);
            A group = backend.directAnnotation(type, GROUP);
            if ((shared != null && unresolved(backend.annotationValues(shared)))
                    || (group != null && unresolved(backend.annotationValues(group)))) {
                continue;
            }
            TagDefinition.Resource resource = shared == null ? null : resource(shared);
            TagDefinition.Pool pool;
            try {
                pool = group == null ? null : pool(type, group);
            } catch (IllegalArgumentException e) {
                if (backend.origin(type) == GlueBackend.Origin.LOCAL) {
                    reading.report(JvmProblem.TAG_POOL_INVALID, type, null, String.valueOf(e.getMessage()));
                }
                continue;
            }
            if ((policyBy == null || policy != null) && (configuredBy.isEmpty() || !tagConfigurers.isEmpty())) {
                tags.add(new TagDeclaration<C>(tagType, type, resource, pool, policy, tagConfigurers));
            }
        }
        return tags;
    }

    private @Nullable Policy<C> policy(C tag, A policyBy, GlueFilter filter) {
        Map<String, Object> values = backend.annotationValues(policyBy);
        if (unresolved(values)) {
            return null;
        }
        if (!(values.get("value") instanceof JvmType middlewareType) || middlewareType.kind() != JvmType.Kind.CLASS) {
            reading.report(JvmProblem.POLICY_BY_CLASS_MISSING, tag, null, "@PolicyBy names no class");
            return null;
        }
        C middleware = backend.resolve(middlewareType.name());
        boolean valid = middleware != null && members.instantiableFromAnywhere(middleware)
                && members.isAssignableTo(middlewareType.name(), MIDDLEWARE)
                && members.hasPublicConstructor(middleware, backend.binaryName(tag));
        if (!valid) {
            reading.report(JvmProblem.POLICY_BY_CLASS_INVALID, tag, null,
                    "@PolicyBy(" + JvmTypes.simple(middlewareType) + ".class) needs a public, concrete Middleware "
                    + "class with a public constructor taking a @" + backend.simpleName(tag));
            return null;
        }
        int order = values.get("order") instanceof Integer value ? value : 0;
        return new Policy<>(Objects.requireNonNull(middleware), order, filter);
    }

    private TagDefinition.Resource resource(A shared) {
        Map<String, Object> values = backend.annotationValues(shared);
        String name = text(values.get("value"));
        String access = text(values.get("access"));
        String attribute = text(values.get("accessAttribute"));
        return new TagDefinition.Resource(name,
                access.isEmpty() ? Lock.Access.WRITE : Lock.Access.valueOf(access), attribute);
    }

    /**
     * @throws IllegalArgumentException if the group is a pool of no permits
     */
    private TagDefinition.@Nullable Pool pool(C tag, A group) {
        Map<String, Object> values = backend.annotationValues(group);
        String name = text(values.get("value"));
        return switch (text(values.get("strategy"))) {
            case "PARALLEL" -> null;
            case "POOL" -> {
                int size = values.get("concurrency") instanceof Integer concurrency ? concurrency : 0;
                if (size < 1) {
                    throw new IllegalArgumentException("@" + backend.simpleName(tag) + " is a pool of " + size
                            + " permits; @Group(strategy = POOL) needs a positive concurrency");
                }
                yield new TagDefinition.Pool(name, size);
            }
            default -> new TagDefinition.Pool(name, 1);
        };
    }
}
