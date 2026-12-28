package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.SyntaxTraverser;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UDeclaration;
import org.jetbrains.uast.UElement;
import org.jetbrains.uast.UastContextKt;
import org.jspecify.annotations.Nullable;

/**
 * Makes a glue method, or the class keeping it private, public, so that the run can call it
 * ({@code GLUE_METHOD_NOT_CALLABLE}): in Java through its PSI; in Kotlin and Groovy, which are public by default and
 * whose plugins this one does not depend on, by removing the {@code private} keyword the declaration is written with.
 */
final class GlueMakePublicFix implements IntentionAction, PriorityAction {

    private final SmartPsiElementPointer<PsiMember> target;
    private final String name;

    private GlueMakePublicFix(SmartPsiElementPointer<PsiMember> target, String name) {
        this.target = target;
        this.name = name;
    }

    /**
     * @param method a glue method the run cannot call
     * @return the fix making it, or the class keeping it private, public; {@code null} when privacy is not what keeps
     *         it from being called, such as an instance method of an abstract class
     */
    static @Nullable GlueMakePublicFix of(PsiMember method) {
        if (method.hasModifierProperty(PsiModifier.PRIVATE)) {
            return create(method);
        }
        for (PsiClass current = method.getContainingClass(); current != null;
             current = current.getContainingClass()) {
            if (current.hasModifierProperty(PsiModifier.PRIVATE)) {
                return create(current);
            }
        }
        return null;
    }

    private static @Nullable GlueMakePublicFix create(PsiMember member) {
        String name = member.getName();
        return name == null ? null : new GlueMakePublicFix(SmartPointerManager.createPointer(member), name);
    }

    @Override
    public String getText() {
        return PickleFlowJavaBundle.message("fix.make.public", name);
    }

    @Override
    public String getFamilyName() {
        return PickleFlowJavaBundle.message("fix.make.public.family");
    }

    @Override
    public Priority getPriority() {
        return Priority.HIGH;
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiMember member = target.getElement();
        if (member == null || !member.isValid() || !member.hasModifierProperty(PsiModifier.PRIVATE)) {
            return false;
        }
        // a read-only file is made writable when it is applied
        return GlueSourceText.Language.of(source(member).getContainingFile()) != null;
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(PsiFile currentFile) {
        PsiMember member = target.getElement();
        return member == null ? null : source(member);
    }

    @Override
    @SuppressWarnings("DialogTitleCapitalization") // "public" is a Java keyword, and intention text uses sentence case
    public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiMember member = target.getElement();
        if (member == null || !FileModificationService.getInstance().preparePsiElementForWrite(source(member))) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, source(member).getContainingFile())
                .withName(getText())
                .run(() -> apply(member));
    }

    /** Makes {@code member} public; runs in a write action. */
    void apply(PsiMember member) {
        PsiElement source = source(member);
        PsiFile file = source.getContainingFile();
        if (file instanceof PsiJavaFile) {
            PsiUtil.setModifierProperty(member, PsiModifier.PUBLIC, true);
            return;
        }
        PsiElement keyword = privateKeyword(source);
        Document document = keyword != null ? GlueSourceText.editableDocument(file) : null;
        if (keyword == null || document == null) {
            return;
        }
        int start = keyword.getTextRange().getStartOffset();
        int end = keyword.getTextRange().getEndOffset();
        CharSequence text = document.getCharsSequence();
        while (end < text.length() && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        document.deleteString(start, end);
        GlueSourceText.commit(file);
    }

    /**
     * The {@code private} keyword a Kotlin or Groovy declaration is written with: a leaf of that text before its name,
     * in none of its annotations or comments, where a {@code private} in a pattern or a parameter name is not.
     */
    private static @Nullable PsiElement privateKeyword(PsiElement declaration) {
        UElement declared = UastContextKt.toUElement(declaration);
        PsiElement anchor = declared instanceof UDeclaration uDeclaration && uDeclaration.getUastAnchor() != null
                ? uDeclaration.getUastAnchor().getSourcePsi() : null;
        int nameOffset = anchor != null ? anchor.getTextRange().getStartOffset()
                : declaration.getTextRange().getEndOffset();
        for (PsiElement leaf : SyntaxTraverser.psiTraverser(declaration).filter(e -> e.getFirstChild() == null)) {
            if (leaf.getTextRange().getStartOffset() >= nameOffset) {
                break;
            }
            if ("private".equals(leaf.getText())
                    && PsiTreeUtil.getParentOfType(leaf, PsiComment.class, false) == null
                    && !inAnnotation(leaf, declaration)) {
                return leaf;
            }
        }
        return null;
    }

    private static boolean inAnnotation(PsiElement leaf, PsiElement declaration) {
        for (PsiElement current = leaf; current != null && !current.equals(declaration);
             current = current.getParent()) {
            if (UastContextKt.toUElement(current) instanceof UAnnotation) {
                return true;
            }
        }
        return false;
    }

    /** The member as written: a Kotlin declaration for its light member, else the member itself. */
    private static PsiElement source(PsiMember member) {
        PsiElement navigation = member.getNavigationElement();
        return navigation != null ? navigation : member;
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
