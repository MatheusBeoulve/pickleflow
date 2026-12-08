package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.refactoring.listeners.RefactoringElementListener;
import com.intellij.refactoring.rename.RenameJavaClassProcessor;
import com.intellij.refactoring.rename.RenamePsiElementProcessor;
import com.intellij.refactoring.rename.RenamePsiElementProcessorBase;
import com.intellij.usageView.UsageInfo;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinFileType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TagRenames;
import io.pickleflow.gherkin.syntax.TextEdit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Propagates renames of {@code @Meta} tag annotation classes and their attributes to {@code .feature} files across
 * the project.
 */
public final class JavaMetaTagRenameProcessor extends RenamePsiElementProcessor {

    private static final String META = Meta.class.getName();

    @Override
    public boolean canProcessElement(@NotNull PsiElement element) {
        if (element instanceof PsiClass psiClass) {
            return JavaGlueImplicitUsageProvider.isMetaAnnotation(psiClass);
        }
        if (element instanceof PsiMethod method) {
            PsiClass owner = method.getContainingClass();
            return owner != null && JavaGlueImplicitUsageProvider.isMetaAnnotation(owner);
        }
        return false;
    }

    @Override
    public void renameElement(@NotNull PsiElement element,
                              @NotNull String newName,
                              UsageInfo @NotNull [] usages,
                              @Nullable RefactoringElementListener listener) throws IncorrectOperationException {
        if (element instanceof PsiClass psiClass) {
            String explicit = explicitMetaName(psiClass);
            String oldSimple = psiClass.getName();
            delegateRename(psiClass, newName, usages, listener);
            if ((explicit == null || explicit.isEmpty()) && oldSimple != null && !oldSimple.equals(newName)) {
                applyTagRenames(psiClass.getProject(), oldSimple, newName, null, null);
            }
            return;
        }
        if (element instanceof PsiMethod method) {
            PsiClass owner = method.getContainingClass();
            String oldAttr = method.getName();
            String tagName = owner != null ? effectiveTagName(owner) : null;
            delegateRename(method, newName, usages, listener);
            if (tagName != null && !oldAttr.equals(newName)) {
                applyTagRenames(method.getProject(), tagName, tagName, oldAttr, newName);
            }
            return;
        }
        super.renameElement(element, newName, usages, listener);
    }

    private static void delegateRename(PsiElement element,
                                       String newName,
                                       UsageInfo[] usages,
                                       @Nullable RefactoringElementListener listener) {
        UsageInfo[] javaUsages = filterOutFeatureTagUsages(usages);
        for (RenamePsiElementProcessorBase processor : RenamePsiElementProcessor.EP_NAME.getExtensionList()) {
            if (processor instanceof JavaMetaTagRenameProcessor) {
                continue;
            }
            if (processor.canProcessElement(element)) {
                processor.renameElement(element, newName, javaUsages, listener);
                return;
            }
        }
        if (element instanceof PsiClass cls) {
            new RenameJavaClassProcessor().renameElement(cls, newName, javaUsages, listener);
        }
    }

    private static UsageInfo[] filterOutFeatureTagUsages(UsageInfo[] usages) {
        List<UsageInfo> kept = new ArrayList<>(usages.length);
        for (UsageInfo usage : usages) {
            if (!(usage.getElement() instanceof ExtendedGherkinTagElement)) {
                kept.add(usage);
            }
        }
        return kept.toArray(UsageInfo.EMPTY_ARRAY);
    }

    private static @Nullable String explicitMetaName(PsiClass psiClass) {
        PsiAnnotation meta = psiClass.getAnnotation(META);
        if (meta == null) {
            return null;
        }
        var eval = JavaPsiFacade.getInstance(psiClass.getProject()).getConstantEvaluationHelper();
        Object raw = JavaPsiAnnotationHelper.readAnnotationAttributes(meta, eval).get("value");
        return raw instanceof String s ? s.strip() : null;
    }

    private static @Nullable String effectiveTagName(PsiClass psiClass) {
        String explicit = explicitMetaName(psiClass);
        if (explicit != null && !explicit.isEmpty()) {
            return explicit;
        }
        return psiClass.getName();
    }

    private static void applyTagRenames(Project project,
                                        String tagName,
                                        String newTagName,
                                        @Nullable String oldAttr,
                                        @Nullable String newAttr) {
        PsiManager psiManager = PsiManager.getInstance(project);
        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        for (VirtualFile vf : FileTypeIndex.getFiles(
                ExtendedGherkinFileType.INSTANCE, GlobalSearchScope.projectScope(project))) {
            PsiFile file = psiManager.findFile(vf);
            if (file == null || !file.isWritable()) {
                continue;
            }
            SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(file);
            List<TextEdit> edits = oldAttr == null
                    ? TagRenames.renameTag(tree, tagName, newTagName)
                    : TagRenames.renameAttribute(tree, tagName, oldAttr, newAttr);
            if (edits.isEmpty()) {
                continue;
            }
            Document document = docManager.getDocument(file);
            if (document == null) {
                continue;
            }
            List<TextEdit> reversed = new ArrayList<>(edits);
            reversed.sort(Comparator.comparingInt(TextEdit::offset).reversed());
            for (TextEdit edit : reversed) {
                document.replaceString(edit.offset(), edit.end(), edit.replacement());
            }
            docManager.commitDocument(document);
        }
    }
}
