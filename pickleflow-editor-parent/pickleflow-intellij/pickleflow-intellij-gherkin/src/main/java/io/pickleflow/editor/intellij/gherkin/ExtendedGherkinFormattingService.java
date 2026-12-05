package io.pickleflow.editor.intellij.gherkin;

import com.intellij.formatting.service.AsyncDocumentFormattingService;
import com.intellij.formatting.service.AsyncFormattingRequest;
import com.intellij.formatting.service.FormattingService;
import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Formats {@code .feature} files in-process via {@link GherkinFormatter} (including registered
 * {@link io.pickleflow.gherkin.api.docstring.DocStringLanguage} formatters such as JSON).
 */
public final class ExtendedGherkinFormattingService extends AsyncDocumentFormattingService {

    @Override
    protected @Nullable FormattingTask createFormattingTask(@NotNull AsyncFormattingRequest request) {
        PsiFile file = request.getContext().getContainingFile();
        String text = request.getDocumentText();
        return new FormattingTask() {
            @Override
            public void run() {
                String formatted = ReadAction.compute(() -> {
                    ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                            ExtendedGherkinLanguageService.getInstance(file.getProject())
                                    .analyzeText(file.getProject(), file, text);
                    return analysis.language().format(analysis.tree());
                });
                request.onTextReady(formatted);
            }

            @Override
            public boolean cancel() {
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
        return "Extended Gherkin";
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
