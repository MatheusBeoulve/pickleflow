package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinFileType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Resolves live usages of Java step methods and {@code @Meta} annotation types in {@code .feature} files.
 */
final class JavaGlueUsages {

    private JavaGlueUsages() {}

    static @NotNull List<PsiElement> findStepTargets(@NotNull PsiMethod stepMethod, @NotNull GlobalSearchScope scope) {
        List<PsiElement> elements = new ArrayList<>();
        Project project = stepMethod.getProject();
        PsiManager psiManager = PsiManager.getInstance(project);
        for (VirtualFile vf : featureFiles(project, scope)) {
            PsiFile file = psiManager.findFile(vf);
            if (file == null) {
                continue;
            }
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(project).analyze(file);
            for (ExtendedGherkinStepElement step : PsiTreeUtil.findChildrenOfType(file, ExtendedGherkinStepElement.class)) {
                Optional<StepMatcher.Match> match = analysis.language().matchedStepAt(
                        analysis.tree(), step.getTextRange().getStartOffset());
                if (match.isPresent()) {
                    PsiElement resolved = analysis.stepResolver().apply(match.get().stepType().id());
                    if (resolved != null && psiManager.areElementsEquivalent(resolved, stepMethod)) {
                        elements.add(step);
                    }
                }
            }
        }
        return elements;
    }

    static @NotNull List<PsiElement> findTagTargets(@NotNull PsiClass metaClass, @NotNull GlobalSearchScope scope) {
        List<PsiElement> elements = new ArrayList<>();
        Project project = metaClass.getProject();
        PsiManager psiManager = PsiManager.getInstance(project);
        for (VirtualFile vf : featureFiles(project, scope)) {
            PsiFile file = psiManager.findFile(vf);
            if (file == null) {
                continue;
            }
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(project).analyze(file);
            for (ExtendedGherkinTagElement tag : PsiTreeUtil.findChildrenOfType(file, ExtendedGherkinTagElement.class)) {
                var tagToken = tag.getNode().findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.TAG));
                if (tagToken == null || tagToken.getTextLength() <= 1) {
                    continue;
                }
                String name = tagToken.getText().substring(1);
                for (TagType tagType : analysis.language().tagTypes(name)) {
                    PsiElement resolved = analysis.tagResolver().apply(tagType.id());
                    if (resolved != null && psiManager.areElementsEquivalent(resolved, metaClass)) {
                        elements.add(tag);
                        break;
                    }
                }
            }
        }
        return elements;
    }

    static @NotNull List<PsiReference> findStepReferences(@NotNull PsiMethod stepMethod,
                                                          @NotNull GlobalSearchScope scope) {
        List<PsiReference> refs = new ArrayList<>();
        PsiManager psiManager = PsiManager.getInstance(stepMethod.getProject());
        for (PsiElement step : findStepTargets(stepMethod, scope)) {
            for (PsiReference ref : step.getReferences()) {
                PsiElement target = ref.resolve();
                if (target != null && psiManager.areElementsEquivalent(target, stepMethod)) {
                    refs.add(ref);
                }
            }
        }
        return refs;
    }

    static @NotNull List<PsiReference> findTagReferences(@NotNull PsiClass metaClass,
                                                         @NotNull GlobalSearchScope scope) {
        List<PsiReference> refs = new ArrayList<>();
        PsiManager psiManager = PsiManager.getInstance(metaClass.getProject());
        for (PsiElement tag : findTagTargets(metaClass, scope)) {
            for (PsiReference ref : tag.getReferences()) {
                if (ref.isReferenceTo(metaClass)
                        || (ref.resolve() != null && psiManager.areElementsEquivalent(ref.resolve(), metaClass))) {
                    refs.add(ref);
                }
            }
        }
        return refs;
    }

    private static Collection<VirtualFile> featureFiles(Project project, GlobalSearchScope scope) {
        GlobalSearchScope effective = scope.isSearchInLibraries()
                ? GlobalSearchScope.projectScope(project)
                : scope;
        return FileTypeIndex.getFiles(ExtendedGherkinFileType.INSTANCE, effective);
    }
}
