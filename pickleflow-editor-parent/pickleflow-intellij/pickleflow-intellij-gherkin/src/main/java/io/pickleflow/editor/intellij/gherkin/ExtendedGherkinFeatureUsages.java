package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.Processor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * {@link GherkinFeatureUsages} over the project's {@code .feature} files: each file's references are resolved once,
 * and kept with the file's {@linkplain ExtendedGherkinLanguageService#analyze analysis}, so finding the usages of one
 * declaration after another resolves nothing again until a feature or the glue changes.
 */
public final class ExtendedGherkinFeatureUsages implements GherkinFeatureUsages {

    /** A reference of a feature file, and what it resolves to. */
    private record Usage(PsiReference reference, PsiElement target) {}

    private final Project project;

    public ExtendedGherkinFeatureUsages(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public @NotNull Collection<VirtualFile> featureFiles(@NotNull GlobalSearchScope scope) {
        return FileTypeIndex.getFiles(ExtendedGherkinFileType.INSTANCE,
                scope.intersectWith(GlobalSearchScope.projectScope(project)));
    }

    @Override
    public boolean processReferences(@NotNull PsiElement target,
                                     @NotNull GlobalSearchScope scope,
                                     @NotNull Processor<? super PsiReference> processor) {
        Collection<VirtualFile> files = ReadAction.compute(() -> featureFiles(scope));
        PsiManager psiManager = PsiManager.getInstance(project);
        for (VirtualFile file : files) {
            ProgressManager.checkCanceled();
            boolean proceed = ReadAction.compute(() -> {
                if (!target.isValid() || !(psiManager.findFile(file) instanceof ExtendedGherkinFile feature)) {
                    return true;
                }
                for (Usage usage : usages(feature)) {
                    if (psiManager.areElementsEquivalent(usage.target(), target) && !processor.process(usage.reference())) {
                        return false;
                    }
                }
                return true;
            });
            if (!proceed) {
                return false;
            }
        }
        return true;
    }

    /** Every reference of {@code file} that resolves, with what it resolves to; kept as long as its analysis is. */
    private List<Usage> usages(PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> CachedValueProvider.Result.create(
                resolve(file),
                ExtendedGherkinLanguageService.getInstance(project).analysisDependencies(file)));
    }

    private static List<Usage> resolve(PsiFile file) {
        List<Usage> usages = new ArrayList<>();
        for (PsiElement element : PsiTreeUtil.findChildrenOfAnyType(file,
                ExtendedGherkinStepElement.class, ExtendedGherkinTagElement.class)) {
            for (PsiReference reference : element.getReferences()) {
                if (reference instanceof PsiPolyVariantReference poly) {
                    for (ResolveResult result : poly.multiResolve(false)) {
                        if (result.getElement() != null) {
                            usages.add(new Usage(reference, result.getElement()));
                        }
                    }
                } else {
                    PsiElement target = reference.resolve();
                    if (target != null) {
                        usages.add(new Usage(reference, target));
                    }
                }
            }
        }
        return List.copyOf(usages);
    }
}
