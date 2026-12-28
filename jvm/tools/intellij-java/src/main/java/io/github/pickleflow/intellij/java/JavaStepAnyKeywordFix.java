package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiImportList;
import com.intellij.psi.PsiImportStatement;
import com.intellij.psi.PsiJavaCodeReferenceElement;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Step;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UExpression;
import org.jetbrains.uast.UastContextKt;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Makes the annotation binding a step definition for one keyword bind it for any keyword: replaces {@code @Given},
 * {@code @When} or {@code @Then} with {@code @Step}, keeping its attributes, which {@code @Step} has too; or removes
 * {@code kind} from {@code @Step(kind = ...)}.
 *
 * <p>Java glue is edited through its PSI; Kotlin and Groovy glue, which this plugin reads through UAST without
 * depending on their plugins, on its text: the annotation's name, written alike in the three languages, and its
 * {@code kind} argument, with the imports the change needs or leaves unused.</p>
 */
final class JavaStepAnyKeywordFix implements IntentionAction, PriorityAction {

    private static final String STEP = Step.class.getName();

    /** The annotation as written: a {@code PsiAnnotation} in Java, the language's own element in Kotlin or Groovy. */
    private final SmartPsiElementPointer<PsiElement> target;
    private final String text;
    private final boolean replace;

    private JavaStepAnyKeywordFix(SmartPsiElementPointer<PsiElement> target, String text, boolean replace) {
        this.target = target;
        this.text = text;
        this.replace = replace;
    }

    /**
     * @param annotation a {@code @Given}, {@code @When} or {@code @Then}, in any language glue is read in
     * @return the fix replacing it with {@code @Step}, or {@code null} when it is written nowhere
     */
    static @Nullable JavaStepAnyKeywordFix replaceWithStep(UAnnotation annotation) {
        PsiElement written = annotation.getSourcePsi();
        String qualifiedName = annotation.getQualifiedName();
        if (written == null || qualifiedName == null) {
            return null;
        }
        return new JavaStepAnyKeywordFix(SmartPointerManager.createPointer(written),
                PickleFlowJavaBundle.message("fix.any.keyword.replace", GlueSourceText.simpleName(qualifiedName)),
                true);
    }

    /**
     * @param step a {@code @Step}, in any language glue is read in
     * @return the fix removing {@code kind} from it, or {@code null} when it is written nowhere
     */
    static @Nullable JavaStepAnyKeywordFix removeKind(UAnnotation step, StepType.Kind kind) {
        PsiElement written = step.getSourcePsi();
        return written == null ? null : new JavaStepAnyKeywordFix(SmartPointerManager.createPointer(written),
                PickleFlowJavaBundle.message("fix.any.keyword.remove.kind", kind), false);
    }

    @Override
    public String getText() {
        return text;
    }

    @Override
    public String getFamilyName() {
        return PickleFlowJavaBundle.message("fix.any.keyword.family");
    }

    @Override
    public Priority getPriority() {
        return Priority.HIGH;
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiElement annotation = target.getElement();
        return annotation != null && annotation.isValid() && annotation.isWritable()
                && GlueSourceText.Language.of(annotation.getContainingFile()) != null;
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(PsiFile currentFile) {
        return target.getElement();
    }

    @Override
    public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiElement annotation = target.getElement();
        if (annotation == null || !FileModificationService.getInstance().preparePsiElementForWrite(annotation)) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, annotation.getContainingFile())
                .withName(getText())
                .run(() -> apply(annotation));
    }

    /** Changes the annotation; runs in a write action. */
    void apply(PsiElement annotation) {
        if (annotation instanceof PsiAnnotation java && annotation.getContainingFile() instanceof PsiJavaFile) {
            applyToJava(java);
            return;
        }
        UAnnotation written = UastContextKt.toUElement(annotation, UAnnotation.class);
        PsiFile file = annotation.getContainingFile();
        Document document = file != null ? GlueSourceText.editableDocument(file) : null;
        if (written == null || document == null) {
            return;
        }
        if (replace) {
            replaceName(written, annotation, file, document);
        } else {
            removeKind(written, document);
        }
        GlueSourceText.commit(file);
    }

    private void applyToJava(PsiAnnotation annotation) {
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

    /**
     * Renames a Kotlin or Groovy {@code @Given}, {@code @When} or {@code @Then} to {@code @Step}: by its simple name,
     * importing {@code Step}, when the file names it so, else by its qualified name, as an alias of the old one would
     * name nothing.
     */
    private static void replaceName(UAnnotation written, PsiElement annotation, PsiFile file, Document document) {
        String replacedName = written.getQualifiedName();
        if (replacedName == null) {
            return;
        }
        TextRange range = annotation.getTextRange();
        String text = document.getText(range);
        int at = text.indexOf('@');
        if (at < 0) {
            return;
        }
        String name = GlueSourceText.annotationName(text.substring(at));
        int nameStart = range.getStartOffset() + text.indexOf(name, at);
        boolean simple = name.equals(GlueSourceText.simpleName(replacedName));
        document.replaceString(nameStart, nameStart + name.length(), simple ? GlueSourceText.simpleName(STEP) : STEP);
        if (simple) {
            String filePackage = file instanceof PsiClassOwner owner ? owner.getPackageName() : "";
            GlueSourceText.addImports(document, filePackage, List.of(STEP));
            GlueSourceText.removeImportIfUnused(document, replacedName);
        }
    }

    /**
     * Removes {@code kind} from a Kotlin or Groovy {@code @Step}: the argument, its name if written, and the comma
     * separating it from another.
     */
    private static void removeKind(UAnnotation step, Document document) {
        UExpression kind = step.findDeclaredAttributeValue("kind");
        PsiElement value = kind != null ? kind.getSourcePsi() : null;
        if (value instanceof PsiNameValuePair pair && pair.getValue() != null) {
            // Groovy's UAST gives the attribute, name included, as its value's source
            value = pair.getValue();
        }
        if (value == null) {
            return;
        }
        String text = document.getText();
        int start = value.getTextRange().getStartOffset();
        int end = value.getTextRange().getEndOffset();
        int before = skipSpaceBack(text, start);
        if (before > 0 && text.charAt(before - 1) == '=') {
            int nameEnd = skipSpaceBack(text, before - 1);
            int nameStart = nameEnd;
            while (nameStart > 0 && Character.isJavaIdentifierPart(text.charAt(nameStart - 1))) {
                nameStart--;
            }
            if (text.substring(nameStart, nameEnd).equals("kind")) {
                start = nameStart;
            }
        }
        before = skipSpaceBack(text, start);
        if (before > 0 && text.charAt(before - 1) == ',') {
            start = before - 1;
        } else {
            int after = skipSpace(text, end);
            if (after < text.length() && text.charAt(after) == ',') {
                end = skipSpace(text, after + 1);
            }
        }
        String removed = text.substring(start, end);
        document.deleteString(start, end);
        // the kind it named, imported for it alone, as StepType or the constant itself
        for (String imported : List.of(StepType.class.getName(), StepType.Kind.class.getCanonicalName(),
                StepType.Kind.class.getCanonicalName() + "." + simpleKind(removed))) {
            GlueSourceText.removeImportIfUnused(document, imported);
        }
    }

    /** The kind's constant a removed {@code kind = StepType.Kind.GIVEN} names: {@code GIVEN}. */
    private static String simpleKind(String removed) {
        String trimmed = removed.strip();
        int end = trimmed.length();
        int start = end;
        while (start > 0 && Character.isJavaIdentifierPart(trimmed.charAt(start - 1))) {
            start--;
        }
        return trimmed.substring(start, end);
    }

    private static int skipSpaceBack(String text, int offset) {
        int at = offset;
        while (at > 0 && Character.isWhitespace(text.charAt(at - 1))) {
            at--;
        }
        return at;
    }

    private static int skipSpace(String text, int offset) {
        int at = offset;
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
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
