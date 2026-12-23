package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import io.github.pickleflow.glue.annotation.api.Glue;
import org.jspecify.annotations.Nullable;

/**
 * Sets {@code @Glue(visibility = ...)} on a glue class, adding the annotation if the class has none, so its glue
 * reaches a feature, or its converters serve a step. A class's {@code @Glue} overrides its package's, so only that
 * class changes.
 */
final class JavaGlueVisibilityFix implements IntentionAction, PriorityAction {

    private static final String GLUE = Glue.class.getName();

    private final SmartPsiElementPointer<PsiClass> target;
    private final String className;
    private final Glue.Visibility visibility;

    private JavaGlueVisibilityFix(SmartPsiElementPointer<PsiClass> target, String className,
                                  Glue.Visibility visibility) {
        this.target = target;
        this.className = className;
        this.visibility = visibility;
    }

    /**
     * @param owner      the glue class to change
     * @param visibility the visibility to give it
     * @return the fix
     */
    static JavaGlueVisibilityFix of(PsiClass owner, Glue.Visibility visibility) {
        String name = owner.getName() != null ? owner.getName() : "the class";
        return new JavaGlueVisibilityFix(SmartPointerManager.createPointer(owner), name, visibility);
    }

    @Override
    public String getText() {
        return PickleFlowJavaBundle.message("fix.glue.visibility", visibility, className);
    }

    @Override
    public String getFamilyName() {
        return PickleFlowJavaBundle.message("fix.glue.visibility.family");
    }

    @Override
    public Priority getPriority() {
        return Priority.HIGH;
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiClass owner = target.getElement();
        if (owner == null || !owner.isValid() || !owner.isWritable()) {
            return false;
        }
        PsiElement source = owner.getNavigationElement();
        PsiFile ownerFile = (source != null ? source : owner).getContainingFile();
        return ownerFile instanceof PsiJavaFile;
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(PsiFile currentFile) {
        return target.getElement();
    }

    @Override
    @SuppressWarnings("DialogTitleCapitalization") // "@Glue(visibility = ...)" is literal Java annotation syntax
    public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiClass owner = target.getElement();
        if (owner == null || !FileModificationService.getInstance().preparePsiElementForWrite(owner)) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, owner.getContainingFile())
                .withName(getText())
                .run(() -> apply(owner));
    }

    /** Sets the visibility on {@code owner}; runs in a write action. */
    void apply(PsiClass owner) {
        PsiElementFactory factory = JavaPsiFacade.getElementFactory(owner.getProject());
        String value = GLUE + ".Visibility." + visibility;
        PsiAnnotation glue = owner.getAnnotation(GLUE);
        PsiElement changed;
        if (glue != null) {
            PsiAnnotationMemberValue newValue = factory.createExpressionFromText(value, glue);
            changed = glue.setDeclaredAttributeValue("visibility", newValue);
        } else {
            PsiModifierList modifiers = owner.getModifierList();
            if (modifiers == null) {
                return;
            }
            changed = modifiers.addAnnotation(GLUE);
            ((PsiAnnotation) changed).setDeclaredAttributeValue("visibility",
                    factory.createExpressionFromText(value, changed));
            changed = owner.getAnnotation(GLUE);
        }
        if (changed != null) {
            JavaCodeStyleManager.getInstance(owner.getProject()).shortenClassReferences(changed);
        }
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    Glue.Visibility visibility() {
        return visibility;
    }
}
