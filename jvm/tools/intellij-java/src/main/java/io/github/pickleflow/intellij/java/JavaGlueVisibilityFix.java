package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.lang.jvm.actions.JvmElementActionFactories;
import com.intellij.lang.jvm.actions.AnnotationRequestsKt;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import io.github.pickleflow.glue.annotation.api.Glue;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UExpression;
import org.jetbrains.uast.UastContextKt;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Sets {@code @Glue(visibility = ...)} on a glue class, adding the annotation if the class has none, so its glue
 * reaches a feature, or its converters serve a step. A class's {@code @Glue} overrides its package's, so only that
 * class changes.
 *
 * <p>Glue is read in every JVM language the IDE models as classes, and so is it edited, with no dependency on their
 * plugins: Java through its PSI; Kotlin glue without {@code @Glue} through the Kotlin plugin's add-annotation action
 * (the IDE's JVM element actions), Groovy's through its modifier list; an {@code @Glue} written in Kotlin or Groovy by
 * replacing its text, found through UAST, with {@code @Glue(visibility = Glue.Visibility.X)}, which reads the same in
 * the three languages.</p>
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
        if (owner == null || !owner.isValid()) {
            return false;
        }
        PsiElement source = source(owner);
        PsiFile ownerFile = source.getContainingFile();
        if (ownerFile == null || !ownerFile.isWritable()) {
            return false;
        }
        if (ownerFile instanceof PsiJavaFile) {
            return owner.isWritable();
        }
        UClass type = UastContextKt.toUElement(source, UClass.class);
        return type != null && (type.findAnnotation(GLUE) != null || canAddAnnotation(owner, source));
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(PsiFile currentFile) {
        PsiClass owner = target.getElement();
        return owner == null ? null : source(owner);
    }

    @Override
    @SuppressWarnings("DialogTitleCapitalization") // "@Glue(visibility = ...)" is literal Java annotation syntax
    public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiClass owner = target.getElement();
        if (owner == null || !FileModificationService.getInstance().preparePsiElementForWrite(source(owner))) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, source(owner).getContainingFile())
                .withName(getText())
                .run(() -> apply(owner));
    }

    /** Sets the visibility on {@code owner}; runs in a write action. */
    void apply(PsiClass owner) {
        PsiElement source = source(owner);
        if (source.getContainingFile() instanceof PsiJavaFile) {
            applyToJava(owner);
            return;
        }
        UClass type = UastContextKt.toUElement(source, UClass.class);
        UAnnotation glue = type != null ? type.findAnnotation(GLUE) : null;
        if (glue == null) {
            addAnnotation(owner, source);
            type = UastContextKt.toUElement(source(owner), UClass.class);
            glue = type != null ? type.findAnnotation(GLUE) : null;
        }
        if (glue != null) {
            setVisibility(glue);
        }
    }

    private void applyToJava(PsiClass owner) {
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

    /** Whether {@code @Glue} can be added to a class of another language than Java. */
    private static boolean canAddAnnotation(PsiClass owner, PsiElement source) {
        return !addAnnotationActions(owner).isEmpty() || (source.equals(owner) && owner.getModifierList() != null);
    }

    /**
     * The actions of the language plugins adding {@code @Glue} with no attribute to {@code owner}, such as Kotlin's,
     * which writes it as Kotlin and imports it; the attribute is then set as on any {@code @Glue}.
     */
    private static List<IntentionAction> addAnnotationActions(PsiClass owner) {
        return JvmElementActionFactories.createAddAnnotationActions(owner, AnnotationRequestsKt.annotationRequest(GLUE));
    }

    /** Adds {@code @Glue}, with no attribute, to a class of another language than Java; runs in a write action. */
    private static void addAnnotation(PsiClass owner, PsiElement source) {
        PsiFile file = source.getContainingFile();
        for (IntentionAction action : addAnnotationActions(owner)) {
            if (action.isAvailable(owner.getProject(), null, file)) {
                action.invoke(owner.getProject(), null, file);
                commit(file);
                return;
            }
        }
        // Groovy offers no such action, but its classes are its own PSI, whose modifier list adds and imports it
        PsiModifierList modifiers = source.equals(owner) ? owner.getModifierList() : null;
        if (modifiers != null) {
            modifiers.addAnnotation(GLUE);
            commit(file);
        }
    }

    /**
     * Sets the visibility of an {@code @Glue} written in Kotlin or Groovy: replaces its value, or the annotation when
     * it has none, naming the enum through the annotation's own name ({@code Glue}, an alias, or the qualified name),
     * which the file therefore resolves; runs in a write action.
     */
    private void setVisibility(UAnnotation glue) {
        PsiElement written = glue.getSourcePsi();
        if (written == null) {
            return;
        }
        PsiFile file = written.getContainingFile();
        Document document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
        if (document == null) {
            return;
        }
        String name = annotationName(written.getText());
        String value = name + ".Visibility." + visibility;
        UExpression current = glue.findDeclaredAttributeValue("visibility");
        PsiElement currentSource = current != null ? current.getSourcePsi() : null;
        if (currentSource instanceof PsiNameValuePair pair) {
            // Groovy's UAST gives the attribute, name included, as its value's source
            currentSource = pair.getValue();
        }
        TextRange range;
        String replacement;
        if (currentSource != null) {
            range = currentSource.getTextRange();
            replacement = value;
        } else {
            range = written.getTextRange();
            replacement = "@" + name + "(visibility = " + value + ")";
        }
        PsiDocumentManager documents = PsiDocumentManager.getInstance(file.getProject());
        documents.doPostponedOperationsAndUnblockDocument(document);
        document.replaceString(range.getStartOffset(), range.getEndOffset(), replacement);
        documents.commitDocument(document);
    }

    /** The name an annotation is written with: {@code Glue} of {@code @Glue(visibility = ...)}. */
    private static String annotationName(String annotationText) {
        String text = annotationText.startsWith("@") ? annotationText.substring(1) : annotationText;
        int arguments = text.indexOf('(');
        return (arguments >= 0 ? text.substring(0, arguments) : text).strip();
    }

    private static void commit(PsiFile file) {
        PsiDocumentManager documents = PsiDocumentManager.getInstance(file.getProject());
        Document document = documents.getDocument(file);
        if (document != null) {
            documents.doPostponedOperationsAndUnblockDocument(document);
            documents.commitDocument(document);
        }
    }

    /** The class as written: a Kotlin class for its light class, else the class itself. */
    private static PsiElement source(PsiClass owner) {
        PsiElement navigation = owner.getNavigationElement();
        return navigation != null ? navigation : owner;
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    Glue.Visibility visibility() {
        return visibility;
    }
}
