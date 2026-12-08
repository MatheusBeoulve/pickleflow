package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.hints.FactoryInlayHintsCollector;
import com.intellij.codeInsight.hints.ImmediateConfigurable;
import com.intellij.codeInsight.hints.InlayHintsCollector;
import com.intellij.codeInsight.hints.InlayHintsProvider;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.NoSettings;
import com.intellij.codeInsight.hints.SettingsKey;
import com.intellij.codeInsight.hints.presentation.InlayPresentation;
import com.intellij.codeInsight.hints.presentation.PresentationFactory;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.InlayHints;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.util.List;

/**
 * Renders {@link InlayHints} (matched step parameter names and inherited {@code @Meta} tags) inline in Extended Gherkin
 * editors.
 */
public final class ExtendedGherkinInlayHintsProvider implements InlayHintsProvider<NoSettings> {

    private static final SettingsKey<NoSettings> KEY = new SettingsKey<>("extended.gherkin.inlay.hints");

    @Override
    public @NotNull SettingsKey<NoSettings> getKey() {
        return KEY;
    }

    @Override
    public @NotNull String getName() {
        return "PickleFlow parameters & inherited tags";
    }

    @Override
    public @Nullable String getPreviewText() {
        return """
                @smoke
                Feature: Store
                  Scenario: Buy items
                    Given I add 3 items
                """;
    }

    @Override
    public @NotNull NoSettings createSettings() {
        return new NoSettings();
    }

    @Override
    public @NotNull ImmediateConfigurable createConfigurable(@NotNull NoSettings settings) {
        return changeListener -> new JPanel();
    }

    @Override
    public boolean isVisibleInSettings() {
        return true;
    }

    @Override
    public @Nullable InlayHintsCollector getCollectorFor(@NotNull PsiFile file,
                                                         @NotNull Editor editor,
                                                         @NotNull NoSettings settings,
                                                         @NotNull InlayHintsSink sink) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        return new FactoryInlayHintsCollector(editor) {
            private boolean collected;

            @Override
            public boolean collect(@NotNull PsiElement element, @NotNull Editor ed, @NotNull InlayHintsSink s) {
                if (collected || !(element instanceof ExtendedGherkinFile gherkinFile)) {
                    return !collected;
                }
                collected = true;
                ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                        ExtendedGherkinLanguageService.getInstance(gherkinFile.getProject()).analyze(gherkinFile);
                List<InlayHints.Hint> hints = analysis.language().inlayHints(analysis.tree());
                PresentationFactory factory = getFactory();
                int docLen = Math.min(ed.getDocument().getTextLength(), gherkinFile.getTextLength());
                for (InlayHints.Hint hint : hints) {
                    if (hint.offset() < 0 || hint.offset() > docLen) {
                        continue;
                    }
                    InlayPresentation text = factory.smallText(hint.label());
                    InlayPresentation rounded = factory.roundWithBackground(text);
                    InlayPresentation withTooltip = hint.tooltip().isEmpty()
                            ? rounded
                            : factory.withTooltip(hint.tooltip(), rounded);
                    boolean relatesToPreceding = hint.kind() == InlayHints.Kind.INHERITED_TAG;
                    s.addInlineElement(hint.offset(), relatesToPreceding, withTooltip, false);
                }
                return false;
            }
        };
    }
}
