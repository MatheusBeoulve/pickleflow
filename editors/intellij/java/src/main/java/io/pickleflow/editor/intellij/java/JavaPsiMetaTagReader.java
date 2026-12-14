package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Scans live IntelliJ Java PSI (source files and libraries) for annotation types carrying {@code @Meta}.
 */
final class JavaPsiMetaTagReader {

    static final String META = Meta.class.getName();

    record Result(@NotNull List<TagType> tagTypes, @NotNull Map<String, PsiClass> targets) {}

    private JavaPsiMetaTagReader() {}

    static @NotNull Result scan(@NotNull Project project, @NotNull GlobalSearchScope scope) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiClass metaClass = facade.findClass(META, scope);
        if (metaClass == null) {
            return new Result(List.of(), Map.of());
        }
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(eval);

        Set<PsiClass> carriers = new HashSet<>();
        carriers.add(metaClass);
        Set<PsiClass> tagClasses = new HashSet<>();
        Deque<PsiClass> queue = new ArrayDeque<>();
        queue.add(metaClass);

        while (!queue.isEmpty()) {
            int size = queue.size();
            for (int i = 0; i < size; i++) {
                PsiClass carrier = Objects.requireNonNull(queue.poll());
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
        sorted.sort(Comparator.comparing(JavaPsiAnnotationModel::classId));

        Map<String, TagType> builtByClassId = new HashMap<>();
        List<TagType> tagTypes = new ArrayList<>(sorted.size());
        Map<String, PsiClass> targets = new LinkedHashMap<>();
        Set<String> seenIds = new HashSet<>();

        for (PsiClass tagClass : sorted) {
            TagType tagType = buildTagType(tagClass, model, builtByClassId, new HashSet<>());
            if (tagType == null || !seenIds.add(tagType.id())) {
                continue;
            }
            tagTypes.add(tagType);
            targets.put(tagType.id(), tagClass);
        }
        return new Result(List.copyOf(tagTypes), Map.copyOf(targets));
    }

    private static @Nullable TagType buildTagType(@NotNull PsiClass type,
                                                  @NotNull JavaPsiAnnotationModel model,
                                                  @NotNull Map<String, TagType> cache,
                                                  @NotNull Set<PsiClass> visiting) {
        String id = model.binaryName(type);
        TagType cached = cache.get(id);
        if (cached != null) {
            return cached;
        }
        if (!visiting.add(type)) {
            return null;
        }
        try {
            TagType built = TagTypeReader.readLenient(
                    model, type, nested -> buildTagType(nested, model, cache, visiting));
            if (built != null) {
                cache.put(id, built);
            }
            return built;
        } finally {
            visiting.remove(type);
        }
    }
}
