package io.github.pickleflow.intellij.java;

import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.util.PsiTreeUtil;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the Java editor's own features (navigation, inspections) read of configurers in Java PSI: the classes
 * {@code @ConfiguredBy} names, written directly, repeated, or through an annotation carrying it. What configures a
 * feature's nodes is the shared glue rules' reading ({@link PsiModuleGlue}).
 */
final class JavaPsiConfigurerReader {

    /** {@code io.github.pickleflow.glue.annotation.api.ConfiguredBy}, named as the plugin does not depend on its module. */
    static final String CONFIGURED_BY = "io.github.pickleflow.glue.annotation.api.ConfiguredBy";
    private static final String CONFIGURED_BY_LIST = CONFIGURED_BY + ".List";
    /** {@code io.github.pickleflow.platform.api.Configurer}, named as the plugin does not depend on its module. */
    private static final String CONFIGURER = "io.github.pickleflow.platform.api.Configurer";

    private JavaPsiConfigurerReader() {}

    /**
     * @param psiClass a class
     * @return whether it is a concrete {@code Configurer}, which a {@code @ConfiguredBy} may name
     */
    static boolean isConfigurer(PsiClass psiClass) {
        return !psiClass.isInterface() && !psiClass.hasModifierProperty(PsiModifier.ABSTRACT)
                && InheritanceUtil.isInheritor(psiClass, CONFIGURER);
    }

    /**
     * @param configurer a class
     * @param scope      where to look for bindings
     * @return whether a {@code @ConfiguredBy} of {@code scope} names it, directly or repeated
     */
    static boolean isBound(PsiClass configurer, GlobalSearchScope scope) {
        return !ReferencesSearch.search(configurer, scope).forEach(reference -> {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(reference.getElement(), PsiAnnotation.class);
            // stops at the first binding
            return annotation == null || !CONFIGURED_BY.equals(annotation.getQualifiedName());
        });
    }

    /**
     * @param tagType a {@code @Meta} tag type
     * @return the classes its {@code @ConfiguredBy} bindings name, as bound, whether or not a run could make them
     */
    static List<PsiClass> configurerClasses(PsiClass tagType) {
        List<PsiClass> classes = new ArrayList<>();
        for (PsiAnnotation binding : bindings(tagType)) {
            PsiClass implementation = implementation(binding);
            if (implementation != null) {
                classes.add(implementation);
            }
        }
        return classes;
    }

    /**
     * The {@code @ConfiguredBy} bindings on {@code element}, written directly, repeated, or through an annotation
     * carrying them; an annotation that is a tag is not followed.
     */
    static List<PsiAnnotation> bindings(PsiModifierListOwner element) {
        List<PsiAnnotation> bindings = new ArrayList<>();
        collect(element, bindings, new HashSet<>());
        return bindings;
    }

    private static void collect(PsiModifierListOwner element, List<PsiAnnotation> bindings, Set<String> seen) {
        for (PsiAnnotation annotation : element.getAnnotations()) {
            String name = annotation.getQualifiedName();
            if (name == null || name.startsWith("java.lang.annotation.")) {
                continue;
            }
            if (name.equals(CONFIGURED_BY)) {
                bindings.add(annotation);
            } else if (name.equals(CONFIGURED_BY_LIST)) {
                bindings.addAll(UastAnnotationReader.repeatedAnnotations(annotation,
                        JavaPsiFacade.getInstance(element.getProject()).getConstantEvaluationHelper()));
            } else if (seen.add(name)) {
                PsiClass composed = annotation.resolveAnnotationType();
                if (composed != null && !JavaGlueDeclarations.isMetaAnnotation(composed)) {
                    collect(composed, bindings, seen);
                }
            }
        }
    }

    /** @return the class {@code binding} names, or {@code null} */
    private static @Nullable PsiClass implementation(PsiAnnotation binding) {
        return UastAnnotationReader.classLiteral(binding, "value");
    }

}
