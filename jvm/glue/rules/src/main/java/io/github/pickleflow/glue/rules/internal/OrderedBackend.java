package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A backend whose annotations come in one order whatever the host: by annotation name, those of one name as the host
 * gives them. Hosts differ (a class file's index sorts them, a source model keeps them as written), and what the
 * rules make of them, such as the order of a step's {@code where} conditions or of a method's step ids, must not.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method or constructor
 * @param <A> what stands for an annotation as written on an element
 */
final class OrderedBackend<C, M, A> implements GlueBackend<C, M, A> {

    private final GlueBackend<C, M, A> host;
    private final Comparator<A> byName;

    OrderedBackend(GlueBackend<C, M, A> host) {
        this.host = host;
        this.byName = Comparator.comparing(host::annotationName);
    }

    private List<A> ordered(List<A> annotations) {
        if (annotations.size() < 2) {
            return annotations;
        }
        List<A> sorted = new ArrayList<>(annotations);
        sorted.sort(byName);
        return List.copyOf(sorted);
    }

    @Override
    public List<C> classes(Set<String> roots) {
        return host.classes(roots);
    }

    @Override
    public Origin origin(C type) {
        return host.origin(type);
    }

    @Override
    public @Nullable String buildModule(C type) {
        return host.buildModule(type);
    }

    @Override
    public ClassKind kind(C type) {
        return host.kind(type);
    }

    @Override
    public Set<JvmModifier> classModifiers(C type) {
        return host.classModifiers(type);
    }

    @Override
    public @Nullable C enclosingClass(C type) {
        return host.enclosingClass(type);
    }

    @Override
    public String packageName(C type) {
        return host.packageName(type);
    }

    @Override
    public List<A> packageAnnotations(C type) {
        return ordered(host.packageAnnotations(type));
    }

    @Override
    public List<String> supertypes(C type) {
        return host.supertypes(type);
    }

    @Override
    public @Nullable C resolve(String binaryName) {
        return host.resolve(binaryName);
    }

    @Override
    public List<M> methods(C type) {
        return host.methods(type);
    }

    @Override
    public List<M> constructors(C type) {
        return host.constructors(type);
    }

    @Override
    public List<String> recordComponents(C type) {
        return host.recordComponents(type);
    }

    @Override
    public @Nullable TagType tagType(C type) {
        return host.tagType(type);
    }

    @Override
    public String name(M method) {
        return host.name(method);
    }

    @Override
    public Set<JvmModifier> methodModifiers(M method) {
        return host.methodModifiers(method);
    }

    @Override
    public List<JvmType> parameterTypes(M method) {
        return host.parameterTypes(method);
    }

    @Override
    public JvmType returnType(M method) {
        return host.returnType(method);
    }

    @Override
    public @Nullable String parameterName(M method, int index) {
        return host.parameterName(method, index);
    }

    @Override
    public List<A> annotations(M method) {
        return ordered(host.annotations(method));
    }

    @Override
    public List<A> parameterAnnotations(M method, int index) {
        return ordered(host.parameterAnnotations(method, index));
    }

    @Override
    public List<A> fieldAnnotations(C type) {
        return ordered(host.fieldAnnotations(type));
    }

    @Override
    public Map<String, Object> explicitValues(A usage) {
        return host.explicitValues(usage);
    }

    @Override
    public @Nullable A nested(Object value) {
        return host.nested(value);
    }

    @Override
    public String binaryName(C type) {
        return host.binaryName(type);
    }

    @Override
    public String simpleName(C type) {
        return host.simpleName(type);
    }

    @Override
    public List<A> directAnnotations(C type) {
        return ordered(host.directAnnotations(type));
    }

    @Override
    public @Nullable A directAnnotation(C type, String fqn) {
        return host.directAnnotation(type, fqn);
    }

    @Override
    public String annotationName(A usage) {
        return host.annotationName(usage);
    }

    @Override
    public @Nullable C annotationType(A usage) {
        return host.annotationType(usage);
    }

    @Override
    public Map<String, Object> annotationValues(A usage) {
        return host.annotationValues(usage);
    }

    @Override
    public List<AnnotationModel.Member> attributes(C type) {
        return host.attributes(type);
    }

    @Override
    public @Nullable Object plainValue(@Nullable Object rawValue) {
        return host.plainValue(rawValue);
    }

    @Override
    public List<A> repeatedAnnotations(A usage) {
        return host.repeatedAnnotations(usage);
    }
}
