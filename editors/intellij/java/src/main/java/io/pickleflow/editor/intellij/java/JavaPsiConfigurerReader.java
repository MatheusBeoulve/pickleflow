package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.editor.intellij.gherkin.api.GherkinConfigurer;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the configurers of Java glue as the processor does: the classes {@code @ConfiguredBy} names, written directly,
 * repeated, or through an annotation carrying it.
 *
 * <ul>
 *   <li>On a {@code @Meta} tag type, a configurer binds to the nodes carrying the tag, narrowed by the type's own
 *       {@code @Where} and tag annotations.</li>
 *   <li>On a glue class or method, it binds by query to the scenarios that class's or method's filters select. A tag
 *       type there is not followed: it binds where it is written, not to the glue it annotates.</li>
 * </ul>
 *
 * <p>A class that is no public, concrete {@code Configurer} a run can make is left out, as the processor rejects
 * it.</p>
 */
final class JavaPsiConfigurerReader {

    /** {@code io.pickleflow.processor.api.ConfiguredBy}, named as the plugin does not depend on its module. */
    static final String CONFIGURED_BY = "io.pickleflow.processor.api.ConfiguredBy";
    private static final String CONFIGURED_BY_LIST = CONFIGURED_BY + ".List";
    /** {@code io.pickleflow.platform.api.Configurer}, named as the plugin does not depend on its module. */
    private static final String CONFIGURER = "io.pickleflow.platform.api.Configurer";

    /**
     * A configurer of a search scope, with the class it makes.
     *
     * @param configurer     what the feature's analysis reads
     * @param implementation the configurer class
     */
    record ModuleConfigurer(@NotNull GherkinConfigurer configurer, @NotNull PsiClass implementation) {}

    private JavaPsiConfigurerReader() {}

    /**
     * Reads the configurers {@code scope} holds, as a run lists them: those bound by a tag, by their tag type's
     * qualified name, then each as bound; then those bound by a query, by their glue class's qualified name, the
     * class's own first, then its methods' as declared.
     *
     * @param tagTypes   the tag types of the scope
     * @param tagClasses the {@code @Meta} type of each, by {@link TagType#id()}
     */
    static @NotNull List<ModuleConfigurer> readModule(@NotNull Project project,
                                                      @NotNull GlobalSearchScope scope,
                                                      @NotNull List<TagType> tagTypes,
                                                      @NotNull Map<String, PsiClass> tagClasses) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiClass configuredBy = facade.findClass(CONFIGURED_BY, scope);
        if (configuredBy == null) {
            return List.of();
        }
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(eval);
        Map<String, TagType> tagTypesById = new HashMap<>(tagTypes.size());
        for (TagType tagType : tagTypes) {
            tagTypesById.put(tagType.id(), tagType);
        }
        List<ModuleConfigurer> read = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        List<Map.Entry<String, PsiClass>> tags = new ArrayList<>(tagClasses.entrySet());
        tags.sort(Comparator.comparing(entry -> JavaGlueMethods.qualifiedName(entry.getValue())));
        for (Map.Entry<String, PsiClass> tag : tags) {
            List<PsiAnnotation> bindings = bindings(tag.getValue());
            if (bindings.isEmpty()) {
                continue;
            }
            String where = JavaGlueMethods.whereOfTagType(tag.getValue(), model, eval, tagTypesById);
            add(read, seenIds, tag.getKey(), JavaPsiAnnotationModel.classId(tag.getValue()), tag.getValue(),
                    bindings, where, eval);
        }

        for (PsiClass owner : queryHolders(facade, scope, configuredBy)) {
            String ownerId = JavaPsiAnnotationModel.classId(owner);
            List<PsiAnnotation> own = bindings(owner);
            if (!own.isEmpty()) {
                add(read, seenIds, null, ownerId, null, own,
                        JavaGlueMethods.whereOf(null, owner, facade, model, eval, tagTypesById), eval);
            }
            for (PsiMethod method : owner.getMethods()) {
                List<PsiAnnotation> bindings = bindings(method);
                if (!bindings.isEmpty()) {
                    add(read, seenIds, null, ownerId + "#" + method.getName(), null, bindings,
                            JavaGlueMethods.whereOf(method, owner, facade, model, eval, tagTypesById), eval);
                }
            }
        }
        return List.copyOf(read);
    }

    /**
     * @param psiClass a class
     * @return whether it is a concrete {@code Configurer}, which a {@code @ConfiguredBy} may name
     */
    static boolean isConfigurer(@NotNull PsiClass psiClass) {
        return !psiClass.isInterface() && !psiClass.hasModifierProperty(PsiModifier.ABSTRACT)
                && InheritanceUtil.isInheritor(psiClass, CONFIGURER);
    }

    /**
     * @param configurer a class
     * @param scope      where to look for bindings
     * @return whether a {@code @ConfiguredBy} of {@code scope} names it, directly or repeated
     */
    static boolean isBound(@NotNull PsiClass configurer, @NotNull GlobalSearchScope scope) {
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
    static @NotNull List<PsiClass> configurerClasses(@NotNull PsiClass tagType) {
        List<PsiClass> classes = new ArrayList<>();
        for (PsiAnnotation binding : bindings(tagType)) {
            PsiClass implementation = implementation(binding);
            if (implementation != null) {
                classes.add(implementation);
            }
        }
        return classes;
    }

    private static void add(List<ModuleConfigurer> read, Set<String> seenIds, @Nullable String tagTypeId,
                            String holderId, @Nullable PsiClass tag, List<PsiAnnotation> bindings, String where,
                            PsiConstantEvaluationHelper eval) {
        for (PsiAnnotation binding : bindings) {
            PsiClass implementation = implementation(binding);
            if (implementation == null || !makeable(implementation, tag)) {
                continue;
            }
            int order = JavaPsiAnnotationHelper.evaluate(binding.findAttributeValue("order"), eval)
                    instanceof Number number ? number.intValue() : 0;
            String id = JavaGlueMethods.uniqueId(holderId, JavaPsiAnnotationModel.classId(implementation), seenIds);
            String label = implementation.getName() != null ? implementation.getName()
                    : JavaGlueMethods.qualifiedName(implementation);
            read.add(new ModuleConfigurer(new GherkinConfigurer(id, tagTypeId, order, where, label), implementation));
        }
    }

    /**
     * The glue classes holding a configurer bound by a query, on themselves or on one of their methods, by qualified
     * name: those carrying {@code @ConfiguredBy}, its repeated form, or an annotation composing it that is no tag.
     */
    private static List<PsiClass> queryHolders(JavaPsiFacade facade, GlobalSearchScope scope, PsiClass configuredBy) {
        Set<PsiClass> carriers = new LinkedHashSet<>();
        carriers.add(configuredBy);
        PsiClass list = facade.findClass(CONFIGURED_BY_LIST, scope);
        if (list != null) {
            carriers.add(list);
        }
        Deque<PsiClass> queue = new ArrayDeque<>(carriers);
        while (!queue.isEmpty()) {
            PsiClass carrier = queue.poll();
            for (PsiClass found : AnnotatedElementsSearch.searchPsiClasses(carrier, scope).findAll()) {
                if (found.isAnnotationType() && !JavaGlueDeclarations.isMetaAnnotation(found) && carriers.add(found)) {
                    queue.add(found);
                }
            }
        }
        Set<PsiClass> holders = new HashSet<>();
        for (PsiClass carrier : carriers) {
            for (PsiClass found : AnnotatedElementsSearch.searchPsiClasses(carrier, scope).findAll()) {
                if (!found.isAnnotationType()) {
                    holders.add(found);
                }
            }
            for (PsiMethod found : AnnotatedElementsSearch.searchPsiMethods(carrier, scope).findAll()) {
                PsiClass owner = found.getContainingClass();
                if (owner != null && !owner.isAnnotationType()) {
                    holders.add(owner);
                }
            }
        }
        List<PsiClass> sorted = new ArrayList<>(holders);
        sorted.sort(Comparator.comparing(JavaGlueMethods::qualifiedName));
        return sorted;
    }

    /**
     * The {@code @ConfiguredBy} bindings on {@code element}, written directly, repeated, or through an annotation
     * carrying them; an annotation that is a tag is not followed.
     */
    static @NotNull List<PsiAnnotation> bindings(@NotNull PsiModifierListOwner element) {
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
                repeated(annotation.findAttributeValue("value"), bindings);
            } else if (seen.add(name)) {
                PsiClass composed = annotation.resolveAnnotationType();
                if (composed != null && !JavaGlueDeclarations.isMetaAnnotation(composed)) {
                    collect(composed, bindings, seen);
                }
            }
        }
    }

    private static void repeated(@Nullable PsiAnnotationMemberValue value, List<PsiAnnotation> bindings) {
        if (value instanceof PsiAnnotation single) {
            bindings.add(single);
        } else if (value instanceof PsiArrayInitializerMemberValue array) {
            for (PsiAnnotationMemberValue item : array.getInitializers()) {
                if (item instanceof PsiAnnotation annotation) {
                    bindings.add(annotation);
                }
            }
        }
    }

    /** @return the class {@code binding} names, or {@code null} */
    private static @Nullable PsiClass implementation(PsiAnnotation binding) {
        return binding.findAttributeValue("value") instanceof PsiClassObjectAccessExpression literal
                && literal.getOperand().getType() instanceof PsiClassType type ? type.resolve() : null;
    }

    /**
     * Whether a run can make {@code implementation}: a public, concrete {@code Configurer} that code anywhere can
     * name, with a public no-argument constructor, or for a tag's ({@code tag} not {@code null}) one taking the tag.
     */
    private static boolean makeable(PsiClass implementation, @Nullable PsiClass tag) {
        // a plain class, as the processor accepts: no interface, enum, record or annotation
        if (implementation.isInterface() || implementation.isEnum() || implementation.isRecord()
                || implementation.hasModifierProperty(PsiModifier.ABSTRACT)
                || !InheritanceUtil.isInheritor(implementation, CONFIGURER)) {
            return false;
        }
        for (PsiClass nested = implementation; nested != null; nested = nested.getContainingClass()) {
            if (!nested.hasModifierProperty(PsiModifier.PUBLIC)
                    || (nested.getContainingClass() != null && !nested.hasModifierProperty(PsiModifier.STATIC))) {
                return false;
            }
        }
        PsiMethod[] constructors = implementation.getConstructors();
        if (constructors.length == 0) {
            return true;
        }
        for (PsiMethod constructor : constructors) {
            if (!constructor.hasModifierProperty(PsiModifier.PUBLIC)) {
                continue;
            }
            PsiParameter[] parameters = constructor.getParameterList().getParameters();
            if (parameters.length == 0) {
                return true;
            }
            if (tag != null && parameters.length == 1 && parameters[0].getType() instanceof PsiClassType type
                    && tag.equals(type.resolve())) {
                return true;
            }
        }
        return false;
    }
}
