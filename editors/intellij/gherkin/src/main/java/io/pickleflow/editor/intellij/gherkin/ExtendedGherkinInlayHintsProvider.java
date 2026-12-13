package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.hints.declarative.DeclarativeInlayHintsSettings;
import com.intellij.codeInsight.hints.declarative.HintFormat;
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector;
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider;
import com.intellij.codeInsight.hints.declarative.InlayTreeSink;
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition;
import com.intellij.codeInsight.hints.declarative.SharedBypassCollector;
import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPassFactory;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.InlayHints;
import kotlin.Unit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Shows the glue parameter's name before each argument of a matched step, such as {@code count:}, from
 * {@link InlayHints}. It is turned off and on under Settings | Editor | Inlay Hints, or on the Extended Gherkin
 * settings page. The tags a scenario inherits are shown in its documentation and in the Structure view instead.
 */
public final class ExtendedGherkinInlayHintsProvider implements InlayHintsProvider {

    /** Its id, as {@code plugin.xml} registers it. */
    public static final String PROVIDER_ID = "extended.gherkin.step.parameter.names";

    /**
     * @return whether the names are shown, as the IDE's inlay hints settings have it
     */
    public static boolean shown() {
        Boolean enabled = DeclarativeInlayHintsSettings.Companion.getInstance().isProviderEnabled(PROVIDER_ID);
        return enabled == null || enabled;
    }

    /**
     * Shows or hides the names, and has open editors show the change.
     *
     * @param shown whether to show them
     */
    public static void show(boolean shown) {
        if (shown == shown()) {
            return;
        }
        DeclarativeInlayHintsSettings.Companion.getInstance().setProviderEnabled(PROVIDER_ID, shown);
        // hints are collected again only when an editor asks for it: each open feature asks
        for (Editor editor : EditorFactory.getInstance().getAllEditors()) {
            Project project = editor.getProject();
            VirtualFile file = editor.getVirtualFile();
            if (project != null && !project.isDisposed() && file != null
                    && file.getFileType() == ExtendedGherkinFileType.INSTANCE) {
                DeclarativeInlayHintsPassFactory.Companion.scheduleRecompute(editor, project);
            }
        }
    }

    @Override
    public @Nullable InlayHintsCollector createCollector(@NotNull PsiFile file, @NotNull Editor editor) {
        return file instanceof ExtendedGherkinFile ? new Collector() : null;
    }

    /** Collects the whole file's hints when given the file, as they come from its analysis. */
    private static final class Collector implements SharedBypassCollector {

        @Override
        public void collectFromElement(@NotNull PsiElement element, @NotNull InlayTreeSink sink) {
            if (!(element instanceof ExtendedGherkinFile file)) {
                return;
            }
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            int length = file.getTextLength();
            for (InlayHints.Hint hint : analysis.language().inlayHints(analysis.tree())) {
                if (hint.kind() != InlayHints.Kind.STEP_PARAMETER || hint.offset() < 0 || hint.offset() > length) {
                    continue;
                }
                sink.addPresentation(new InlineInlayPosition(hint.offset(), false, 0), null,
                        hint.tooltip().isEmpty() ? null : hint.tooltip(), HintFormat.Companion.getDefault(),
                        builder -> {
                            builder.text(hint.label(), null);
                            return Unit.INSTANCE;
                        });
            }
        }
    }
}
