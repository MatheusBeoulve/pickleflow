package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiNameIdentifierOwner;
import org.jetbrains.uast.UAnonymousClass;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UDeclaration;
import org.jetbrains.uast.UElement;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;
import org.jetbrains.uast.UastFacade;
import org.jetbrains.uast.UastUtils;
import org.jspecify.annotations.Nullable;

/**
 * The methods and classes of JVM sources (Java, Kotlin, Groovy, read through UAST) that glue may be, as the glue rules
 * read them: their Java view ({@link UMethod#getJavaPsi()}, {@link UClass#getJavaPsi()}), found from the element a
 * person sees, the declaration itself or its name.
 */
final class UastGlueDeclarations {

    private UastGlueDeclarations() {}

    /** @return whether {@code file} is of a language UAST reads */
    static boolean readable(PsiFile file) {
        return UastFacade.INSTANCE.findPlugin(file) != null;
    }

    /**
     * @param element an element of the sources
     * @return the Java view of the method or named class {@code element} is the declaration of; {@code null} when it is
     *         no such declaration
     */
    static @Nullable PsiElement declaredBy(PsiElement element) {
        if (!(element instanceof PsiNameIdentifierOwner)) {
            return null; // what no method or class is, read without converting it
        }
        UMethod method = UastContextKt.toUElement(element, UMethod.class);
        if (method != null) {
            return element.equals(method.getSourcePsi()) ? method.getJavaPsi() : null;
        }
        UClass type = UastContextKt.toUElement(element, UClass.class);
        return type != null && !(type instanceof UAnonymousClass) && element.equals(type.getSourcePsi())
                ? type.getJavaPsi() : null;
    }

    /**
     * @param identifier a leaf of the sources
     * @return the Java view of the method or named class {@code identifier} is the name of; {@code null} when it names
     *         no such declaration
     */
    static @Nullable PsiElement namedBy(PsiElement identifier) {
        if (identifier.getFirstChild() != null) {
            return null; // a name is a leaf
        }
        UElement parent = UastUtils.getUParentForIdentifier(identifier);
        if (!(parent instanceof UMethod || (parent instanceof UClass && !(parent instanceof UAnonymousClass)))
                || !identifier.equals(GlueProblems.nameOf((UDeclaration) parent))) {
            return null;
        }
        return parent instanceof UMethod method ? method.getJavaPsi() : ((UClass) parent).getJavaPsi();
    }
}
