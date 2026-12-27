package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How the shared glue rules read code: the facts a host (bytecode, an editor's source model) answers about its
 * classes, methods and annotations, and nothing of what makes them glue. Every host answers the same questions the same
 * way, which the glue contract kit checks.
 *
 * <p>Annotation values ({@link #annotationValues}, {@link #explicitValues}) are plain: a {@link String}, a boxed
 * primitive, an enum constant's name as a {@link String}, a class literal as a {@link JvmType}, a nested annotation as
 * the annotation ({@code A}), an array as a {@link List} of these, or {@link Unresolved#VALUE} for a value the host
 * cannot evaluate. Classes are named by binary names, nested ones with {@code $}.</p>
 *
 * <p>Annotations ({@link #annotations}, {@link #directAnnotations}, {@link #packageAnnotations},
 * {@link #parameterAnnotations}, {@link #fieldAnnotations}) may come in any order: as written, or sorted, as the host
 * keeps them. The rules read them in one order of their own.</p>
 * <p>Two {@code C}s, or two {@code M}s, are {@linkplain Object#equals equal} when they stand for the same class or
 * method, however often the host hands them out.</p>
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method or constructor
 * @param <A> what stands for an annotation as written on an element
 * @since 0.1.0
 */
public interface GlueBackend<C, M, A> extends AnnotationModel<C, A> {

    /**
     * The classes to read glue from: every class declaring, on itself, a method or a method's parameter, an annotation
     * of {@code roots} or one composed with one of them, directly or through others, and every annotation type that is a
     * tag ({@code @Meta}) or composes one of {@code roots}. More is allowed; less is a defect of the host.
     *
     * @param roots binary names of the annotations glue is declared with
     * @return the classes, in any order
     */
    List<C> classes(Set<String> roots);

    /**
     * @param type a class
     * @return where it is declared, relative to what is being read
     */
    Origin origin(C type);

    /**
     * @param type a class
     * @return the build module it is compiled in, as the host names modules; {@code null} for a library's class
     */
    @Nullable String buildModule(C type);

    /**
     * @param type a class
     * @return what it is
     */
    ClassKind kind(C type);

    /**
     * @param type a class
     * @return its modifiers
     */
    Set<JvmModifier> classModifiers(C type);

    /**
     * @param type a class
     * @return the class it is nested in, or {@code null} for a top-level class
     */
    @Nullable C enclosingClass(C type);

    /**
     * @param type a class
     * @return its package, empty for the default package
     */
    String packageName(C type);

    /**
     * @param type a class
     * @return the annotations its package declares (in its {@code package-info}), as {@code type} sees them
     */
    List<A> packageAnnotations(C type);

    /**
     * @param type a class
     * @return the binary names of its direct superclass, if any, and of the interfaces it implements
     */
    List<String> supertypes(C type);

    /**
     * @param binaryName a class's binary name
     * @return the class, or {@code null} when the host cannot find it
     */
    @Nullable C resolve(String binaryName);

    /**
     * @param type a class
     * @return the methods it declares, synthetic and bridge methods among them, without constructors and initializers
     */
    List<M> methods(C type);

    /**
     * @param type a class
     * @return the constructors it declares, an implicit default constructor among them
     */
    List<M> constructors(C type);

    /**
     * @param type a class
     * @return the annotations written on the fields it declares, every field's together
     */
    List<A> fieldAnnotations(C type);

    /**
     * @param type a class
     * @return its record components' names in declaration order; empty when it is no record
     */
    List<String> recordComponents(C type);

    /**
     * @param type a class
     * @return the tag type it declares, when it is a {@code @Meta} annotation type, else {@code null}
     * @throws IllegalArgumentException if it is one whose {@code @Meta} cannot be read
     */
    @Nullable TagType tagType(C type);

    /**
     * @param method a method or constructor
     * @return its name; {@code <init>} for a constructor
     */
    String name(M method);

    /**
     * @param method a method or constructor
     * @return its modifiers
     */
    Set<JvmModifier> methodModifiers(M method);

    /**
     * @param method a method or constructor
     * @return its parameters' types
     */
    List<JvmType> parameterTypes(M method);

    /**
     * @param method a method
     * @return its return type
     */
    JvmType returnType(M method);

    /**
     * @param method a method or constructor
     * @param index  a parameter's index
     * @return the parameter's name, or {@code null} when the host does not know it
     */
    @Nullable String parameterName(M method, int index);

    /**
     * @param method a method
     * @return the annotations written on it
     */
    List<A> annotations(M method);

    /**
     * @param method a method
     * @param index  a parameter's index
     * @return the annotations written on the parameter
     */
    List<A> parameterAnnotations(M method, int index);

    /**
     * @param usage an annotation as written
     * @return the values written in it, without the defaults its type declares, by attribute name
     */
    Map<String, Object> explicitValues(A usage);

    /**
     * @param value an annotation attribute value, as {@link #annotationValues} or {@link #explicitValues} give it
     * @return the annotation it is, when it is a nested annotation, else {@code null}
     */
    @Nullable A nested(Object value);

    /**
     * Where a class is declared, relative to what is being read.
     *
     * @since 0.1.0
     */
    enum Origin {
        /** In what is being read: the classes being indexed, or the sources being edited. */
        LOCAL,
        /** Elsewhere in the same build module, such as the main classes its tests are read with. */
        MODULE,
        /**
         * In another build module or a library: its glue applies only when it is {@link Visibility#LIBRARY library}
         * glue or a {@link GlueDialect dialect}'s.
         */
        EXTERNAL
    }
}
