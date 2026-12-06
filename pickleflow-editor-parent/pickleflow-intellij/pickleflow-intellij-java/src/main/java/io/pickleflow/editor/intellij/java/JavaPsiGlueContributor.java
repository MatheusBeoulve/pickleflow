package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Contributes live IntelliJ Java PSI glue ({@code @Meta} tags, {@code @Step}s, {@code @ParameterType}s,
 * {@code @DataTableType}s, and {@code @DocStringType}s) to Extended Gherkin, cached per module/project modification count.
 */
public final class JavaPsiGlueContributor implements GherkinGlueContributor {

    @Override
    public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
        return snapshotFor(project, file);
    }

    static @NotNull GherkinGlueSnapshot snapshotFor(@NotNull Project project, @NotNull PsiFile file) {
        if (DumbService.isDumb(project)) {
            return GherkinGlueSnapshot.EMPTY;
        }
        Module module = ModuleUtilCore.findModuleForFile(file);
        if (module != null) {
            return CachedValuesManager.getManager(project).getCachedValue(module, () ->
                    CachedValueProvider.Result.create(
                            scanScope(project, GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true)),
                            PsiModificationTracker.MODIFICATION_COUNT));
        }
        return CachedValuesManager.getManager(project).getCachedValue(project, () ->
                CachedValueProvider.Result.create(
                        scanScope(project, GlobalSearchScope.allScope(project)),
                        PsiModificationTracker.MODIFICATION_COUNT));
    }

    private static GherkinGlueSnapshot scanScope(Project project, GlobalSearchScope scope) {
        JavaPsiMetaTagReader.Result tags = JavaPsiMetaTagReader.scan(project, scope);
        JavaPsiStepReader.Result steps = JavaPsiStepReader.scan(project, scope);

        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .tagTypes(tags.tagTypes())
                .stepTypes(steps.stepTypes())
                .replaceParameterTypes(steps.parameterTypes())
                .docStringTypes(steps.docStringTypes())
                .build();

        SmartPointerManager pointers = SmartPointerManager.getInstance(project);
        Map<String, SmartPsiElementPointer<PsiMethod>> stepPointers = new HashMap<>(steps.targets().size());
        steps.targets().forEach((id, method) -> stepPointers.put(id, pointers.createSmartPsiElementPointer(method)));

        Map<String, SmartPsiElementPointer<PsiClass>> tagPointers = new HashMap<>(tags.targets().size());
        tags.targets().forEach((id, cls) -> tagPointers.put(id, pointers.createSmartPsiElementPointer(cls)));

        return new GherkinGlueSnapshot(
                vocabulary,
                id -> resolvePointer(stepPointers.get(id)),
                id -> resolvePointer(tagPointers.get(id)));
    }

    private static @Nullable PsiElement resolvePointer(@Nullable SmartPsiElementPointer<? extends PsiElement> pointer) {
        if (pointer == null) {
            return null;
        }
        PsiElement element = pointer.getElement();
        return element != null && element.isValid() ? element : null;
    }
}
