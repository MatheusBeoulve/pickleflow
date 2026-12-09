package io.pickleflow.editor.intellij.gherkin;

import com.intellij.formatting.service.AsyncDocumentFormattingService;
import com.intellij.formatting.service.AsyncFormattingRequest;
import com.intellij.formatting.service.FormattingService;
import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleSettings;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Formats {@code .feature} files syntax-only via {@link GherkinFormatter}, honoring IDE indent and margin settings
 * without triggering Java glue scanning.
 */
public final class ExtendedGherkinFormattingService extends AsyncDocumentFormattingService {

    @Override
    protected @Nullable FormattingTask createFormattingTask(@NotNull AsyncFormattingRequest request) {
        PsiFile file = request.getContext().getContainingFile();
        String text = request.getDocumentText();
        CodeStyleSettings codeStyle = request.getContext().getCodeStyleSettings();
        return new FormattingTask() {
            private volatile boolean cancelled;

            @Override
            public void run() {
                String formatted = ReadAction.compute(() -> {
                    SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(text, file.getProject());
                    CommonCodeStyleSettings.IndentOptions indentOptions = codeStyle.getIndentOptionsByFile(file);
                    String indent = indentOptions.USE_TAB_CHARACTER
                            ? "\t"
                            : " ".repeat(Math.max(1, indentOptions.INDENT_SIZE));
                    int rightMargin = codeStyle.getRightMargin(ExtendedGherkinLanguage.INSTANCE);
                    GherkinFormatter.Options options = GherkinFormatter.Options.preservingLineSeparator(text)
                            .withIndent(indent)
                            .withTagWrapColumn(rightMargin > 0
                                    ? rightMargin
                                    : GherkinFormatter.Options.DEFAULT.tagWrapColumn());
                    DocStringLanguages docStrings =
                            ExtendedGherkinLanguageService.getInstance(file.getProject()).docStringLanguages();
                    return GherkinFormatter.format(tree, docStrings, options);
                });
                if (!cancelled) {
                    request.onTextReady(formatted);
                }
            }

            @Override
            public boolean cancel() {
                cancelled = true;
                return true;
            }
        };
    }

    @Override
    protected @NotNull String getNotificationGroupId() {
        return "Extended Gherkin";
    }

    @Override
    protected @NotNull String getName() {
        return ExtendedGherkinLanguage.INSTANCE.getDisplayName();
    }

    @Override
    public @NotNull Set<FormattingService.Feature> getFeatures() {
        return Set.of();
    }

    @Override
    public boolean canFormat(@NotNull PsiFile file) {
        return file instanceof ExtendedGherkinFile;
    }
}
