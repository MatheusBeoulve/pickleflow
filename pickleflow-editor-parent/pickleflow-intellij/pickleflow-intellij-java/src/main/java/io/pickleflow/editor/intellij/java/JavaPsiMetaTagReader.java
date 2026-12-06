package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiAnnotationMethod;
import com.intellij.psi.PsiArrayType;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypes;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.ClassUtil;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.annotation.Annotation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scans live IntelliJ Java PSI (source files and libraries) for annotation types carrying {@code @Meta}.
 */
final class JavaPsiMetaTagReader {

    static final String META = Meta.class.getName();
    private static final String ANNOTATION = Annotation.class.getName();
    private static final Set<String> NOT_CARRIERS = Set.of(
            Deprecated.class.getName(),
            FunctionalInterface.class.getName(),
            SafeVarargs.class.getName());

    record Result(@NotNull List<TagType> tagTypes, @NotNull Map<String, PsiClass> targets) {}

    private JavaPsiMetaTagReader() {}

    static @NotNull Result scan(@NotNull Project project, @NotNull GlobalSearchScope scope) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiClass metaClass = facade.findClass(META, scope);
        if (metaClass == null) {
            return new Result(List.of(), Map.of());
        }
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();

        Set<PsiClass> carriers = new HashSet<>();
        carriers.add(metaClass);
        Set<PsiClass> tagClasses = new HashSet<>();
        Deque<PsiClass> queue = new ArrayDeque<>();
        queue.add(metaClass);

        while (!queue.isEmpty()) {
            int size = queue.size();
            for (int i = 0; i < size; i++) {
                PsiClass carrier = queue.poll();
                for (PsiClass found : AnnotatedElementsSearch.searchPsiClasses(carrier, scope).findAll()) {
                    if (found.isAnnotationType()
                            && !found.equals(metaClass)
                            && !found.hasModifierProperty(PsiModifier.PRIVATE)
                            && tagClasses.add(found)) {
                        if (carriers.add(found)) {
                            queue.add(found);
                        }
                    }
                }
            }
        }

        List<PsiClass> sorted = new ArrayList<>(tagClasses);
        sorted.sort(Comparator.comparing(c -> classId(c)));

        Map<String, TagType> builtByClassId = new HashMap<>();
        List<TagType> tagTypes = new ArrayList<>(sorted.size());
        Map<String, PsiClass> targets = new LinkedHashMap<>();
        Set<String> seenIds = new HashSet<>();

        for (PsiClass tagClass : sorted) {
            TagType tagType = buildTagType(tagClass, carriers, eval, builtByClassId, new HashSet<>());
            if (tagType == null || !seenIds.add(tagType.id())) {
                continue;
            }
            tagTypes.add(tagType);
            targets.put(tagType.id(), tagClass);
        }
        return new Result(List.copyOf(tagTypes), Map.copyOf(targets));
    }

    private static @Nullable TagType buildTagType(@NotNull PsiClass type,
                                                  @NotNull Set<PsiClass> carriers,
                                                  @NotNull PsiConstantEvaluationHelper eval,
                                                  @NotNull Map<String, TagType> cache,
                                                  @NotNull Set<PsiClass> visiting) {
        String id = classId(type);
        TagType cached = cache.get(id);
        if (cached != null) {
            return cached;
        }
        if (!visiting.add(type)) {
            return null;
        }
        try {
            Map<String, Object> meta = resolveMetaValues(type, carriers, eval, new HashSet<>());
            String rawValue = JavaPsiAnnotationHelper.stringOrEmpty(meta != null ? meta.get("value") : null);
            String name = rawValue.isBlank() ? nonNullName(type) : rawValue.strip();
            if (name.isBlank()) {
                return null;
            }

            List<String> aliases = new ArrayList<>();
            if (meta != null) {
                for (String alias : JavaPsiAnnotationHelper.asStringList(meta.get("aliases"))) {
                    if (!alias.isBlank()) {
                        aliases.add(alias.strip());
                    }
                }
            }

            List<MetaTarget> targets = new ArrayList<>();
            if (meta != null && meta.get("targets") != null) {
                for (String t : JavaPsiAnnotationHelper.asStringList(meta.get("targets"))) {
                    try {
                        targets.add(MetaTarget.valueOf(t));
                    } catch (IllegalArgumentException ignored) {
                        // ignore unknown enum literal while user is typing
                    }
                }
            }
            if (targets.isEmpty() && (meta == null || meta.get("targets") == null)) {
                targets.addAll(List.of(MetaTarget.values()));
            }
            List<MetaTarget> required = new ArrayList<>();
            if (meta != null) {
                for (String t : JavaPsiAnnotationHelper.asStringList(meta.get("required"))) {
                    try {
                        required.add(MetaTarget.valueOf(t));
                    } catch (IllegalArgumentException ignored) {
                        // ignore unknown enum literal while user is typing
                    }
                }
            }

            String description = meta != null ? JavaPsiAnnotationHelper.stringOrEmpty(meta.get("description")) : "";
            boolean repeatable = meta != null && JavaPsiAnnotationHelper.asBoolean(meta.get("repeatable"), false);
            String deprecatedReason = meta != null
                    ? JavaPsiAnnotationHelper.stringOrEmpty(meta.get("deprecatedReason")) : "";
            if (deprecatedReason.isEmpty() && type.hasAnnotation(JavaPsiAnnotationHelper.DEPRECATED)) {
                deprecatedReason = "Deprecated";
            }

            List<PsiMethod> attrMethods = new ArrayList<>();
            for (PsiMethod method : type.getMethods()) {
                if (method instanceof PsiAnnotationMethod
                        && !method.hasModifierProperty(PsiModifier.STATIC)
                        && method.getParameterList().isEmpty()) {
                    attrMethods.add(method);
                }
            }
            attrMethods.sort(Comparator.comparing(PsiMethod::getName));

            List<TagAttribute> attributes = new ArrayList<>(attrMethods.size());
            String typeQName = type.getQualifiedName();
            for (PsiMethod method : attrMethods) {
                PsiAnnotationMethod annMethod = (PsiAnnotationMethod) method;
                AttributeType attrType = toAttributeType(annMethod.getReturnType(), carriers, eval, cache, visiting);
                if (attrType == null) {
                    continue;
                }
                Object defaultValue = plainDefaultValue(
                        annMethod.getDefaultValue(), annMethod.getReturnType(), attrType, eval);
                List<String> attrAliases = attributeAliases(id, typeQName, attrMethods, annMethod.getName(), eval);
                attributes.add(new TagAttribute(annMethod.getName(), attrType, defaultValue, attrAliases));
            }

            try {
                TagType built = new TagType(
                        id, name, aliases, description, targets, repeatable, deprecatedReason, attributes, required);
                cache.put(id, built);
                return built;
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        } finally {
            visiting.remove(type);
        }
    }

    private static @Nullable Map<String, Object> resolveMetaValues(@NotNull PsiClass type,
                                                                   @NotNull Set<PsiClass> carriers,
                                                                   @NotNull PsiConstantEvaluationHelper eval,
                                                                   @NotNull Set<PsiClass> visited) {
        PsiAnnotation directMeta = type.getAnnotation(META);
        if (directMeta != null) {
            return JavaPsiAnnotationHelper.readAnnotationAttributes(directMeta, eval);
        }
        if (!visited.add(type)) {
            return null;
        }
        Map<String, Object> nearest = null;
        int nearestDepth = Integer.MAX_VALUE;
        for (PsiAnnotation ann : type.getAnnotations()) {
            PsiClass annClass = ann.resolveAnnotationType();
            if (annClass == null || !carriers.contains(annClass) || isBuiltIn(annClass)) {
                continue;
            }
            int depth = metaDepth(annClass, carriers, new HashSet<>(visited));
            if (depth < nearestDepth) {
                Map<String, Object> inherited = resolveMetaValues(annClass, carriers, eval, new HashSet<>(visited));
                if (inherited != null) {
                    nearestDepth = depth;
                    Map<String, Object> merged = new LinkedHashMap<>(inherited);
                    JavaPsiAnnotationHelper.applyAliasForOverrides(ann, META, merged, eval);
                    nearest = merged;
                }
            }
        }
        return nearest;
    }

    private static int metaDepth(@NotNull PsiClass type,
                                 @NotNull Set<PsiClass> carriers,
                                 @NotNull Set<PsiClass> visiting) {
        if (type.getAnnotation(META) != null) {
            return 0;
        }
        if (!visiting.add(type)) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (PsiAnnotation ann : type.getAnnotations()) {
            PsiClass carrier = ann.resolveAnnotationType();
            if (carrier != null && carriers.contains(carrier) && !isBuiltIn(carrier)) {
                int below = metaDepth(carrier, carriers, visiting);
                if (below != Integer.MAX_VALUE) {
                    best = Math.min(best, below + 1);
                }
            }
        }
        return best;
    }

    private static boolean isBuiltIn(@NotNull PsiClass psiClass) {
        String qname = psiClass.getQualifiedName();
        return qname != null && (qname.startsWith("java.lang.annotation.") || NOT_CARRIERS.contains(qname));
    }

    private static @Nullable AttributeType toAttributeType(@Nullable PsiType psiType,
                                                           @NotNull Set<PsiClass> carriers,
                                                           @NotNull PsiConstantEvaluationHelper eval,
                                                           @NotNull Map<String, TagType> cache,
                                                           @NotNull Set<PsiClass> visiting) {
        if (psiType == null) {
            return null;
        }
        if (PsiTypes.booleanType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.BOOLEAN);
        }
        if (PsiTypes.charType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.CHAR);
        }
        if (PsiTypes.byteType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.BYTE);
        }
        if (PsiTypes.shortType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.SHORT);
        }
        if (PsiTypes.intType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.INT);
        }
        if (PsiTypes.longType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.LONG);
        }
        if (PsiTypes.floatType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.FLOAT);
        }
        if (PsiTypes.doubleType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.DOUBLE);
        }
        if (psiType.equalsToText("java.lang.String") || psiType.equalsToText("String")) {
            return AttributeType.of(AttributeType.Kind.STRING);
        }
        if (psiType instanceof PsiArrayType arrayType) {
            AttributeType component = toAttributeType(arrayType.getComponentType(), carriers, eval, cache, visiting);
            return component != null ? component.arrayOf() : null;
        }
        if (psiType instanceof PsiClassType classType) {
            PsiClass resolved = classType.resolve();
            if (resolved == null) {
                PsiClassType raw = classType.rawType();
                if (raw.equalsToText("java.lang.Class") || raw.equalsToText("Class")) {
                    return AttributeType.of(AttributeType.Kind.CLASS);
                }
                return null;
            }
            if ("java.lang.String".equals(resolved.getQualifiedName())) {
                return AttributeType.of(AttributeType.Kind.STRING);
            }
            if ("java.lang.Class".equals(resolved.getQualifiedName())) {
                return AttributeType.of(AttributeType.Kind.CLASS);
            }
            if (resolved.isEnum()) {
                List<String> constants = new ArrayList<>();
                for (PsiField field : resolved.getFields()) {
                    if (field instanceof PsiEnumConstant) {
                        constants.add(field.getName());
                    }
                }
                return AttributeType.enumOf(nonNullName(resolved), constants);
            }
            if (resolved.isAnnotationType()) {
                TagType nested = buildTagType(resolved, carriers, eval, cache, visiting);
                return nested != null ? AttributeType.tagOf(nonNullName(resolved), nested) : null;
            }
        }
        return null;
    }

    private static @Nullable Object plainDefaultValue(@Nullable PsiAnnotationMemberValue value,
                                                      @Nullable PsiType psiType,
                                                      @NotNull AttributeType attrType,
                                                      @NotNull PsiConstantEvaluationHelper eval) {
        if (value == null) {
            return null;
        }
        Object evaluated = JavaPsiAnnotationHelper.evaluate(value, eval);
        Object converted = JavaPsiAnnotationHelper.plainValue(evaluated, psiType, eval);
        if (converted == null) {
            return null;
        }
        if (attrType.array() && !(converted instanceof List<?>)) {
            return List.of(converted);
        }
        return converted;
    }

    private static List<String> attributeAliases(@NotNull String targetId,
                                                 @Nullable String targetQName,
                                                 @NotNull List<PsiMethod> methods,
                                                 @NotNull String attrName,
                                                 @NotNull PsiConstantEvaluationHelper eval) {
        Set<String> aliases = new LinkedHashSet<>();
        for (PsiMethod candidate : methods) {
            PsiAnnotation aliasFor = candidate.getAnnotation(JavaPsiAnnotationHelper.ALIAS_FOR);
            if (aliasFor == null) {
                continue;
            }
            Object targetAnn = JavaPsiAnnotationHelper.evaluate(aliasFor.findAttributeValue("annotation"), eval);
            boolean intra = !(targetAnn instanceof String s)
                    || s.isEmpty()
                    || ANNOTATION.equals(s)
                    || "Annotation".equals(s)
                    || targetId.equals(s)
                    || (targetQName != null && targetQName.equals(s));
            if (!intra) {
                continue;
            }
            Object targetAttrObj = JavaPsiAnnotationHelper.evaluate(aliasFor.findAttributeValue("attribute"), eval);
            String targetAttr = targetAttrObj instanceof String a ? a : "";
            if (candidate.getName().equals(attrName)) {
                aliases.add(targetAttr);
            } else if (attrName.equals(targetAttr)) {
                aliases.add(candidate.getName());
            }
        }
        aliases.remove(attrName);
        aliases.remove("");
        return aliases.stream().sorted().toList();
    }

    private static @NotNull String classId(@NotNull PsiClass psiClass) {
        String jvm = ClassUtil.getJVMClassName(psiClass);
        if (jvm != null) {
            return jvm;
        }
        String qname = psiClass.getQualifiedName();
        return qname != null ? qname : nonNullName(psiClass);
    }

    private static @NotNull String nonNullName(@NotNull PsiClass psiClass) {
        String name = psiClass.getName();
        return name != null ? name : "";
    }
}
