package io.pickleflow.editor.intellij.java;

import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.WHERE;

/**
 * What every kind of glue method shares, as the processor reads it: the annotations carrying a glue annotation, a
 * method's stable order and id, its label, and the {@code @Where} filter it is narrowed by, its class's and package's
 * with its own.
 */
final class JavaGlueMethods {

    private JavaGlueMethods() {}

    /** @return {@code Class.method}, for a person */
    static @NotNull String label(@NotNull PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        String className = owner != null && owner.getName() != null ? owner.getName() : "";
        return className.isEmpty() ? method.getName() : className + "." + method.getName();
    }

    /**
     * @return {@code stepClass} and every annotation type of {@code scope} composed with it, directly or through others
     */
    static Set<PsiClass> discoverCarriers(PsiClass stepClass, GlobalSearchScope scope) {
        Set<PsiClass> carriers = new LinkedHashSet<>();
        carriers.add(stepClass);
        Deque<PsiClass> queue = new ArrayDeque<>();
        queue.add(stepClass);
        while (!queue.isEmpty()) {
            int size = queue.size();
            for (int i = 0; i < size; i++) {
                PsiClass current = Objects.requireNonNull(queue.poll());
                for (PsiClass found : AnnotatedElementsSearch.searchPsiClasses(current, scope).findAll()) {
                    if (found.isAnnotationType() && carriers.add(found)) {
                        queue.add(found);
                    }
                }
            }
        }
        return carriers;
    }

    static String uniqueId(String ownerName, String methodName, Set<String> seen) {
        String base = ownerName + "#" + methodName;
        if (seen.add(base)) {
            return base;
        }
        int suffix = 2;
        while (!seen.add(base + "#" + suffix)) {
            suffix++;
        }
        return base + "#" + suffix;
    }

    /**
     * Orders methods deterministically, overloads included, so a rescan gives every method the same step id.
     */
    static String methodKey(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        String ownerName = owner != null ? JavaPsiAnnotationModel.classId(owner) : "";
        StringBuilder key = new StringBuilder(ownerName)
                .append('#').append(method.getName()).append('(');
        PsiParameter[] parameters = method.getParameterList().getParameters();
        for (int i = 0; i < parameters.length; i++) {
            key.append(i == 0 ? "" : ",").append(parameters[i].getType().getCanonicalText());
        }
        return key.append(')').toString();
    }

    /**
     * @return the {@code @Where} filter narrowing glue, its class's (and enclosing classes') and package's with its
     *         own: {@code method}'s, or with {@code method} {@code null} the class {@code owner}'s alone
     */
    static String whereOf(@Nullable PsiMethod method,
                                    @Nullable PsiClass owner,
                                    JavaPsiFacade facade,
                                    JavaPsiAnnotationModel model,
                                    PsiConstantEvaluationHelper eval,
                                    Map<String, TagType> tagTypesById) {
        List<String> parts = new ArrayList<>();
        if (method != null) {
            collectFilterConditions(method.getAnnotations(), model, eval, tagTypesById, parts);
        }
        for (PsiClass current = owner; current != null; current = current.getContainingClass()) {
            collectFilterConditions(current.getAnnotations(), model, eval, tagTypesById, parts);
        }
        if (owner != null) {
            PsiModifierList pkgMods = packageAnnotations(owner, facade);
            if (pkgMods != null) {
                collectFilterConditions(pkgMods.getAnnotations(), model, eval, tagTypesById, parts);
            }
        }
        return QueryText.andAll(parts);
    }

    /**
     * @return the filter a {@code @Meta} tag type's own {@code @Where} and tag annotations give what it binds, such as
     *         its policy and configurers, as the processor reads it
     */
    static String whereOfTagType(PsiClass tagType,
                                 JavaPsiAnnotationModel model,
                                 PsiConstantEvaluationHelper eval,
                                 Map<String, TagType> tagTypesById) {
        List<String> parts = new ArrayList<>();
        collectFilterConditions(tagType.getAnnotations(), model, eval, tagTypesById, parts);
        return QueryText.andAll(parts);
    }

    /**
     * Orders glue as a run reads it: by its class's qualified name, then as declared in it. Where several glue methods
     * of one scope share an {@code order}, this is the order they wrap in.
     */
    static final Comparator<PsiMethod> RUN_ORDER = Comparator
            .comparing((PsiMethod method) -> qualifiedName(method.getContainingClass()))
            .thenComparingInt(JavaGlueMethods::declarationIndex);

    /** @return {@code type}'s qualified name, as the processor sorts glue classes by, or {@code ""} */
    static String qualifiedName(@Nullable PsiClass type) {
        String name = type != null ? type.getQualifiedName() : null;
        return name != null ? name : "";
    }

    private static int declarationIndex(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        PsiMethod[] declared = owner != null ? owner.getMethods() : PsiMethod.EMPTY_ARRAY;
        for (int i = 0; i < declared.length; i++) {
            if (declared[i].equals(method)) {
                return i;
            }
        }
        return declared.length;
    }

    private static @Nullable PsiModifierList packageAnnotations(@NotNull PsiClass owner,
                                                              @NotNull JavaPsiFacade facade) {
        PsiFile file = owner.getContainingFile();
        PsiDirectory dir = file != null ? file.getContainingDirectory() : null;
        if (dir != null && dir.findFile("package-info.java") instanceof PsiJavaFile pkgFile) {
            PsiPackageStatement stmt = pkgFile.getPackageStatement();
            if (stmt != null) {
                return stmt.getAnnotationList();
            }
        }
        if (file instanceof PsiClassOwner classOwner) {
            String pkgName = classOwner.getPackageName();
            if (!pkgName.isEmpty()) {
                PsiPackage pkg = facade.findPackage(pkgName);
                if (pkg != null) {
                    return pkg.getAnnotationList();
                }
            }
        }
        return null;
    }

    private static void collectFilterConditions(PsiAnnotation[] annotations,
                                                JavaPsiAnnotationModel model,
                                                PsiConstantEvaluationHelper eval,
                                                Map<String, TagType> tagTypesById,
                                                List<String> parts) {
        for (PsiAnnotation ann : annotations) {
            List<PsiAnnotation> whereAnns = new ArrayList<>();
            ComposedAnnotations.collectTargetAnnotations(model, ann, WHERE, whereAnns);
            for (PsiAnnotation whereAnn : whereAnns) {
                Object val = JavaPsiAnnotationHelper.evaluate(whereAnn.findAttributeValue("value"), eval);
                if (val instanceof String query) {
                    String parenthesized = QueryText.parenthesize(query);
                    if (!parenthesized.isEmpty()) {
                        parts.add(parenthesized);
                    }
                }
            }
            PsiClass type = ann.resolveAnnotationType();
            if (type == null || WHERE.equals(type.getQualifiedName())) {
                continue;
            }
            TagType tagType = tagTypesById.get(JavaPsiAnnotationModel.classId(type));
            if (tagType == null) {
                continue;
            }
            Map<String, Object> explicitRaw = JavaPsiAnnotationHelper.explicitValues(ann, eval);
            Map<String, PsiType> attrTypes = JavaPsiAnnotationHelper.annotationAttributeTypes(type);
            Map<String, Object> explicit = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : explicitRaw.entrySet()) {
                TagAttribute attr = tagType.attribute(entry.getKey()).orElse(null);
                if (attr == null) {
                    continue;
                }
                Object plain = JavaPsiAnnotationHelper.plainValue(entry.getValue(), attrTypes.get(entry.getKey()), eval);
                if (plain != null) {
                    explicit.put(attr.name(), plain);
                }
            }
            parts.add(QueryText.tagQuery(tagType, explicit));
        }
    }
}
