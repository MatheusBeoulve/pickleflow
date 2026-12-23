package io.github.pickleflow.glue.rules;

import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.Visibility;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * What glue reaches, by its {@link Reach}: the features it applies to, and the glue it serves or clashes with.
 *
 * @since 0.1.0
 */
public final class Reaches {

    private Reaches() {}

    /**
     * The reach of what a class declares: the visibility its closest {@code @Glue} gives it, its own or an enclosing
     * class's, else its package's, else {@link Visibility#PROJECT}.
     *
     * @param backend what the class is read with
     * @param owner   a class declaring glue
     * @param <C>     what stands for a class
     * @param <A>     what stands for an annotation
     * @return its reach
     */
    public static <C, A> Reach of(GlueBackend<C, ?, A> backend, C owner) {
        Object visibility = null;
        for (C current = owner; current != null && visibility == null; current = backend.enclosingClass(current)) {
            A glue = backend.directAnnotation(current, GlueReader.GLUE);
            if (glue != null) {
                visibility = backend.annotationValues(glue).get("visibility");
            }
        }
        if (visibility == null) {
            for (A annotation : backend.packageAnnotations(owner)) {
                if (backend.annotationName(annotation).equals(GlueReader.GLUE)) {
                    visibility = backend.annotationValues(annotation).get("visibility");
                }
            }
        }
        Visibility read = Visibility.PROJECT;
        for (Visibility candidate : Visibility.values()) {
            if (candidate.name().equals(visibility)) {
                read = candidate;
            }
        }
        return new Reach(read, backend.packageName(owner), backend.buildModule(owner));
    }

    /**
     * @param reach          a piece of glue's reach
     * @param module         the build module a feature is in, as the host names modules
     * @param featurePackage the feature's package, as its directory maps to one
     * @return whether the glue applies to that feature, its {@link Visibility#LIBRARY library} or
     *         {@link Visibility#PROJECT project} reach aside, which the host decides by where it reads glue from
     */
    public static boolean reaches(Reach reach, @Nullable String module, String featurePackage) {
        return reach.visibility() != Visibility.PACKAGE
                || (reach.packageName().equals(featurePackage) && Objects.equals(reach.module(), module));
    }

    /**
     * @param reach a piece of glue's reach
     * @param other another's
     * @return whether some feature both reach, so two converters of one thing clash
     */
    public static boolean overlaps(Reach reach, Reach other) {
        return reach.visibility() != Visibility.PACKAGE || other.visibility() != Visibility.PACKAGE
                || samePackage(reach, other);
    }

    /**
     * @param reach  a converter's reach
     * @param target a step's
     * @return whether the converter reaches every feature the step does, so it serves the step
     */
    public static boolean covers(Reach reach, Reach target) {
        return reach.visibility() != Visibility.PACKAGE
                || (target.visibility() == Visibility.PACKAGE && samePackage(reach, target));
    }

    /**
     * @param reach a piece of glue's reach
     * @return the only package whose features it applies to, or {@code null} when it is not limited to one
     */
    public static @Nullable String featurePackage(Reach reach) {
        return reach.visibility() == Visibility.PACKAGE ? reach.packageName() : null;
    }

    /**
     * @param reach a piece of glue's reach
     * @return it for a person, as in {@code PACKAGE glue in package shop}
     */
    public static String describe(Reach reach) {
        return reach.visibility() + " glue in "
                + (reach.packageName().isEmpty() ? "the default package" : "package " + reach.packageName());
    }

    private static boolean samePackage(Reach reach, Reach other) {
        return reach.packageName().equals(other.packageName()) && Objects.equals(reach.module(), other.module());
    }
}
