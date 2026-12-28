package io.github.pickleflow.intellij.gherkin;

import com.intellij.codeInsight.intention.FileModifier;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.github.pickleflow.gherkin.syntax.QuickFixes;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A {@link QuickFixes.Fix} of the syntax module, as a quick fix of an inspection and an intention of an annotation.
 * Its edits are offsets into the text it was computed from, so it applies only while the file still holds that text:
 * it is offered again once the file is analyzed again.
 */
public final class ExtendedGherkinQuickFix extends LocalQuickFixAndIntentionActionOnPsiElement {

    @FileModifier.SafeFieldForPreview
    private final QuickFixes.Fix fix;
    @FileModifier.SafeFieldForPreview
    private final CharSequence analyzedText;

    /**
     * @param file         the feature file
     * @param fix          the fix
     * @param analyzedText the text the fix's edits were computed against
     */
    public ExtendedGherkinQuickFix(PsiFile file, QuickFixes.Fix fix,
                                   CharSequence analyzedText) {
        super(file);
        this.fix = fix;
        this.analyzedText = analyzedText;
    }

    @Override
    public @IntentionName String getText() {
        return fix.title();
    }

    /** One family per kind of fix, such as all that add a missing attribute. */
    @SuppressWarnings("DialogTitleCapitalization") // Extended Gherkin is a proper noun
    @Override
    public @IntentionFamilyName String getFamilyName() {
        return switch (fix.kind()) {
            case ADD_EXTENDED_HEADER -> ExtendedGherkinBundle.message("fix.family.add.extended.header");
            case SEPARATE_TAGS -> ExtendedGherkinBundle.message("fix.family.separate.tags");
            case REMOVE_TAG -> ExtendedGherkinBundle.message("fix.family.remove.tag");
            case RENAME_TAG -> ExtendedGherkinBundle.message("fix.family.rename.tag");
            case ADD_MISSING_ATTRIBUTE -> ExtendedGherkinBundle.message("fix.family.add.missing.attribute");
            case RENAME_ATTRIBUTE -> ExtendedGherkinBundle.message("fix.family.rename.attribute");
            case REMOVE_ATTRIBUTE -> ExtendedGherkinBundle.message("fix.family.remove.attribute");
            case ADD_OUTLINE_COLUMN -> ExtendedGherkinBundle.message("fix.family.add.outline.column");
            case ADD_REQUIRED_TAG -> ExtendedGherkinBundle.message("fix.family.add.required.tag");
            case REPLACE_STEP_VALUE -> ExtendedGherkinBundle.message("fix.family.replace.step.value");
            case REPLACE_ATTRIBUTE_VALUE -> ExtendedGherkinBundle.message("fix.family.replace.attribute.value");
            case ADD_EXAMPLES -> ExtendedGherkinBundle.message("fix.family.add.examples");
            case CHANGE_TO_SCENARIO -> ExtendedGherkinBundle.message("fix.family.change.to.scenario");
            case ADD_ROW_CELLS, REMOVE_ROW_CELLS -> ExtendedGherkinBundle.message("fix.family.fit.row");
        };
    }

    @Override
    public boolean isAvailable(Project project, PsiFile file, PsiElement startElement,
                               PsiElement endElement) {
        Document document = file.getViewProvider().getDocument();
        return document != null && StringUtil.equals(document.getImmutableCharSequence(), analyzedText);
    }

    @Override
    public void invoke(Project project, PsiFile file, @Nullable Editor editor,
                       PsiElement startElement, PsiElement endElement) {
        Document document = file.getViewProvider().getDocument();
        if (document == null || !StringUtil.equals(document.getImmutableCharSequence(), analyzedText)) {
            return;
        }
        List<TextEdit> edits = new ArrayList<>(fix.edits());
        edits.sort(Comparator.comparingInt(TextEdit::offset).reversed());
        for (TextEdit edit : edits) {
            document.replaceString(edit.offset(), edit.end(), edit.replacement());
        }
        PsiDocumentManager.getInstance(project).commitDocument(document);
    }

    /** Applied one at a time: once one fix changed the file, the edits of the others no longer fit it. */
    @Override
    public boolean availableInBatchMode() {
        return false;
    }
}
