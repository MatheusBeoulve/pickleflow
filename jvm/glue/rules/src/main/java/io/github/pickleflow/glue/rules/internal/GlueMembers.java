package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.rules.JvmTypes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The JVM shape glue must have: which methods of a class may be glue, whether they can be called and classes made,
 * what a type is assignable to, and the name of the bridge method calling each binding.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class GlueMembers<C, M, A> {

    private final Reading<C, M, A> reading;
    private final GlueBackend<C, M, A> backend;
    private final Map<String, Map<String, List<String>>> sortedSignaturesByType = new HashMap<>();
    private final Map<M, Integer> bindings = new HashMap<>();

    public GlueMembers(Reading<C, M, A> reading) {
        this.reading = reading;
        this.backend = reading.backend();
    }

    /** Whether a glue method can be called, reporting why it cannot; {@code what} names its kind. */
    boolean callable(C owner, M method, String what) {
        if (backend.methodModifiers(method).contains(JvmModifier.PRIVATE)) {
            reading.report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                    "a " + what + " method cannot be private");
            return false;
        }
        for (C current = owner; current != null; current = backend.enclosingClass(current)) {
            if (backend.classModifiers(current).contains(JvmModifier.PRIVATE)) {
                reading.report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                        "its class " + backend.simpleName(current) + " cannot be private");
                return false;
            }
        }
        if (!isStatic(method)) {
            Set<JvmModifier> modifiers = backend.classModifiers(owner);
            ClassKind kind = backend.kind(owner);
            boolean inner = backend.enclosingClass(owner) != null && !modifiers.contains(JvmModifier.STATIC);
            if (kind == ClassKind.INTERFACE || kind == ClassKind.ANNOTATION
                    || modifiers.contains(JvmModifier.ABSTRACT) || inner) {
                reading.report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                        "an instance " + what + " method must be in a concrete top-level or static nested class");
                return false;
            }
        }
        return true;
    }

    /** Whether a class is concrete and public, and so is every class enclosing it, each nested one static. */
    boolean instantiableFromAnywhere(C type) {
        ClassKind kind = backend.kind(type);
        boolean reachable = kind != ClassKind.INTERFACE && kind != ClassKind.ANNOTATION
                && !backend.classModifiers(type).contains(JvmModifier.ABSTRACT);
        for (C current = type; current != null; current = backend.enclosingClass(current)) {
            Set<JvmModifier> modifiers = backend.classModifiers(current);
            reachable &= modifiers.contains(JvmModifier.PUBLIC)
                    && (backend.enclosingClass(current) == null || modifiers.contains(JvmModifier.STATIC));
        }
        return reachable;
    }

    /** Whether a class has a public constructor taking one {@code parameterType}, by binary name. */
    boolean hasPublicConstructor(C owner, String parameterType) {
        for (M constructor : backend.constructors(owner)) {
            List<JvmType> params = backend.parameterTypes(constructor);
            if (backend.methodModifiers(constructor).contains(JvmModifier.PUBLIC) && params.size() == 1
                    && params.get(0).kind() == JvmType.Kind.CLASS && params.get(0).name().equals(parameterType)) {
                return true;
            }
        }
        return false;
    }

    boolean hasPublicNoArgConstructor(C owner) {
        for (M constructor : backend.constructors(owner)) {
            if (backend.methodModifiers(constructor).contains(JvmModifier.PUBLIC)
                    && backend.parameterTypes(constructor).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Whether the class {@code sub} names is, extends or implements the one {@code target} names. */
    boolean isAssignableTo(String sub, String target) {
        return isAssignableTo(sub, target, new HashSet<>());
    }

    private boolean isAssignableTo(String sub, String target, Set<String> seen) {
        if (sub.equals(target) || target.equals("java.lang.Object")) {
            return true;
        }
        if (!seen.add(sub)) {
            return false;
        }
        C info = backend.resolve(sub);
        if (info == null) {
            return false;
        }
        for (String supertype : backend.supertypes(info)) {
            if (isAssignableTo(supertype, target, seen)) {
                return true;
            }
        }
        return false;
    }

    /** The methods of a class that may be glue: those written in it, but for the twins of static glue. */
    List<M> declaredMethods(C type) {
        List<M> methods = new ArrayList<>(writtenMethods(type));
        methods.removeIf(method -> hasStaticTwin(type, method));
        return methods;
    }

    /**
     * Whether an instance method of a nested class stands in for a static method of its enclosing class with the
     * same name and parameters, as a Kotlin companion object's {@code @JvmStatic} function does: the static method,
     * which carries its annotations too, is the glue.
     */
    private boolean hasStaticTwin(C type, M method) {
        C enclosing = backend.enclosingClass(type);
        if (enclosing == null || isStatic(method)) {
            return false;
        }
        String name = backend.name(method);
        String signature = signature(method);
        for (M candidate : writtenMethods(enclosing)) {
            if (isStatic(candidate) && backend.name(candidate).equals(name) && signature(candidate).equals(signature)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The methods written in a class, without constructors and the methods compilers generate (synthetic, bridge and
     * Kotlin {@code $default} methods), by name and erased parameter types.
     */
    private List<M> writtenMethods(C type) {
        List<M> methods = new ArrayList<>();
        for (M method : backend.methods(type)) {
            Set<JvmModifier> modifiers = backend.methodModifiers(method);
            String name = backend.name(method);
            if (name.startsWith("<")
                    || modifiers.contains(JvmModifier.SYNTHETIC) || modifiers.contains(JvmModifier.BRIDGE)
                    || name.endsWith("$default")) {
                continue;
            }
            methods.add(method);
        }
        methods.sort(Comparator.comparing(backend::name).thenComparing(this::signature));
        return methods;
    }

    /**
     * The name of the bridge method calling the next binding of {@code method}: its name, the rank of its signature
     * among the methods of the name, and how many bindings of it came before.
     */
    String bridgeName(C owner, M method) {
        String name = backend.name(method);
        Map<String, List<String>> byName = sortedSignaturesByType.computeIfAbsent(backend.binaryName(owner),
                ignored -> sortedSignatures(owner));
        List<String> signatures = byName.getOrDefault(name, List.of());
        int rank = signatures.indexOf(signature(method));
        int binding = bindings.merge(method, 1, Integer::sum) - 1;
        return name + "_" + Math.max(0, rank) + "_" + binding;
    }

    private Map<String, List<String>> sortedSignatures(C owner) {
        Map<String, List<String>> byName = new HashMap<>();
        for (M candidate : writtenMethods(owner)) {
            byName.computeIfAbsent(backend.name(candidate), k -> new ArrayList<>()).add(signature(candidate));
        }
        byName.values().forEach(list -> list.sort(Comparator.naturalOrder()));
        return byName;
    }

    private String signature(M method) {
        List<String> params = new ArrayList<>();
        for (JvmType param : backend.parameterTypes(method)) {
            params.add(JvmTypes.erased(param));
        }
        return String.join(",", params);
    }

    /** A glue method as problems name it: {@code Owner.method}. */
    String describe(C owner, M method) {
        return backend.simpleName(owner) + "." + backend.name(method);
    }

    boolean isStatic(M method) {
        return backend.methodModifiers(method).contains(JvmModifier.STATIC);
    }

    /** A parameter's name, else {@code arg} and its index. */
    String parameterName(M method, int index) {
        String name = backend.parameterName(method, index);
        return name != null && !name.isEmpty() ? name : "arg" + index;
    }

    /** The annotation of a method named {@code name}, written on it, or {@code null}. */
    @Nullable A annotation(M method, String name) {
        for (A annotation : backend.annotations(method)) {
            if (backend.annotationName(annotation).equals(name)) {
                return annotation;
            }
        }
        return null;
    }

    boolean hasParameterAnnotation(M method, int index, String name) {
        for (A annotation : backend.parameterAnnotations(method, index)) {
            if (backend.annotationName(annotation).equals(name)) {
                return true;
            }
        }
        return false;
    }
}
