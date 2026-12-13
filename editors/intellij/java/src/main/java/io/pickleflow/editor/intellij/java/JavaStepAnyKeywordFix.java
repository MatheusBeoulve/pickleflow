package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiImportList;
import com.intellij.psi.PsiImportStatement;
import com.intellij.psi.PsiJavaCodeReferenceElement;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Step;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Makes the annotation binding a step definition for one keyword bind it for any keyword: replaces {@code @Given},
 * {@code @When} or {@code @Then} with {@code @Step}, keeping its attributes, which {@code @Step} has too; or removes
 * {@code kind} from {@code @Step(kind = ...)}.
 */
final class JavaStepAnyKeywordFix implements IntentionAction, PriorityAction {

    private static final String STEP = Step.class.getName();

    private final SmartPsiElementPointer<PsiAnnotation> target;
    private final String text;
    private final boolean replace;

    private JavaStepAnyKeywordFix(SmartPsiElementPointer<PsiAnnotation> target, String text, boolean replace) {
        this.target = target;
        this.text = text;
        this.replace = replace;
    }

    /** @return the fix replacing {@code annotation}, a {@code @Given}, {@code @When} or {@code @Then}, with {@code @Step} */
    static @NotNull JavaStepAnyKeywordFix replaceWithStep(@NotNull PsiAnnotation annotation) {
        String name = annotation.getNameReferenceElement() != null
                ? annotation.getNameReferenceElement().getReferenceName() : null;
        return new JavaStepAnyKeywordFix(SmartPointerManager.createPointer(annotation),
                PickleFlowJavaBundle.message("fix.any.keyword.replace", name != null ? name : "?"), true);
    }

    /** @return the fix removing {@code kind} from {@code step}, a {@code @Step} */
    static @NotNull JavaStepAnyKeywordFix removeKind(@NotNull PsiAnnotation step, @NotNull StepType.Kind kind) {
        return new JavaStepAnyKeywordFix(SmartPointerManager.createPointer(step),
                PickleFlowJavaBundle.message("fix.any.keyword.remove.kind", kind), false);
    }

    @Override
    public @NotNull String getText() {
        return text;
    }

    @Override
    public @NotNull String getFamilyName() {
        return PickleFlowJavaBundle.message("fix.any.keyword.family");
    }

    @Override
    public @NotNull Priority getPriority() {
        return Priority.HIGH;
    }

    @Override
    public boolean isAvailable(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiAnnotation annotation = target.getElement();
        return annotation != null && annotation.isValid() && annotation.isWritable();
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(@NotNull PsiFile currentFile) {
        return target.getElement();
    }

    @Override
    public void invoke(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiAnnotation annotation = target.getElement();
        if (annotation == null || !FileModificationService.getInstance().preparePsiElementForWrite(annotation)) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, annotation.getContainingFile())
                .withName(getText())
                .run(() -> apply(annotation));
    }

    /** Changes {@code annotation}; runs in a write action. */
    void apply(@NotNull PsiAnnotation annotation) {
        if (!replace) {
            annotation.setDeclaredAttributeValue("kind", null);
            return;
        }
        Project project = annotation.getProject();
        String replacedName = annotation.getQualifiedName();
        PsiFile file = annotation.getContainingFile();
        PsiAnnotation step = JavaPsiFacade.getElementFactory(project)
                .createAnnotationFromText("@" + STEP + annotation.getParameterList().getText(), annotation);
        PsiElement replaced = annotation.replace(step);
        JavaCodeStyleManager.getInstance(project).shortenClassReferences(replaced);
        if (replacedName != null && file instanceof PsiJavaFile javaFile) {
            removeUnusedImport(javaFile, replacedName);
        }
    }

    /** Removes the single-class import of {@code name} when nothing else in {@code file} refers to it any more. */
    private static void removeUnusedImport(PsiJavaFile file, String name) {
        PsiImportList imports = file.getImportList();
        PsiImportStatement statement = imports != null ? imports.findSingleClassImportStatement(name) : null;
        if (statement == null) {
            return;
        }
        for (PsiJavaCodeReferenceElement reference
                : PsiTreeUtil.findChildrenOfType(file, PsiJavaCodeReferenceElement.class)) {
            if (!PsiTreeUtil.isAncestor(imports, reference, false)
                    && reference.resolve() instanceof PsiClass referenced && name.equals(referenced.getQualifiedName())) {
                return;
            }
        }
        statement.delete();
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
