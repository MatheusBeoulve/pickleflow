package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind;
import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering;
import com.intellij.codeInsight.codeVision.settings.CodeVisionGroupSettingProvider;
import com.intellij.codeInsight.hints.codeVision.CodeVisionProviderBase;
import com.intellij.codeInsight.hint.HintUtil;
import com.intellij.codeInsight.navigation.PsiTargetNavigator;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.Balloon;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.event.MouseEvent;
import java.util.List;

/**
 * Shows, at a glue declaration, what of the feature files it leads to: the same {@link GlueFeatureUses} as its gutter
 * icon, by text, popup and target, such as {@code 3 feature steps} or {@code wraps 2 scenarios, 1 feature}. Java's own
 * usage count leaves glue out, as glue is used implicitly; this hint comes right after it.
 *
 * <p>One provider per {@link GlueKind}, each its own Code Vision group, so each can be turned off under
 * Settings | Editor | Inlay Hints | Code Vision, as its gutter icon can under Gutter Icons. A declaration nothing in a
 * feature uses shows nothing: an inspection reports it.</p>
 */
public abstract class JavaGlueCodeVisionProvider extends CodeVisionProviderBase {

    /** The id of Java's own usage count, which these follow. */
    private static final String JAVA_REFERENCES = "java.references";

    private final GlueKind kind;

    JavaGlueCodeVisionProvider(GlueKind kind) {
        this.kind = kind;
    }

    @Override
    public final boolean acceptsFile(@NotNull PsiFile file) {
        return file instanceof PsiJavaFile;
    }

    @Override
    public final boolean acceptsElement(@NotNull PsiElement element) {
        return GlueKind.of(element) == kind;
    }

    @Override
    public final @Nullable String getHint(@NotNull PsiElement element, @NotNull PsiFile file) {
        GlueFeatureUses uses = GlueFeatureUses.of(element);
        return uses != null ? uses.label() : null;
    }

    /**
     * Leads where a click on the declaration's gutter icon does: its uses are read in the background, once indexing has
     * ended, then shown as the gutter shows them.
     */
    @Override
    @SuppressWarnings("FutureReturnValueIgnored") // the platform logs a failed read; nothing waits for a click
    public final void handleClick(@NotNull Editor editor, @NotNull PsiElement element, @Nullable MouseEvent event) {
        GlueFeatureUses uses = GlueFeatureUses.of(element);
        if (uses == null) {
            return;
        }
        Project project = element.getProject();
        GlueFeatureUses.readTargets(element)
                .expireWith(project)
                .finishOnUiThread(ModalityState.defaultModalityState(),
                        targets -> show(targets, uses.popupTitle(), project, editor, event))
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    /**
     * Shows {@code targets} with what the platform's gutter icon shows them with: the one at once, a popup titled
     * {@code title} of them all, or an error balloon when none is left.
     */
    private static void show(List<PsiElement> targets, @Nls String title, Project project, Editor editor,
                             @Nullable MouseEvent event) {
        if (targets.isEmpty()) {
            JBPopupFactory.getInstance().createBalloonBuilder(HintUtil.createErrorLabel(GlueFeatureUses.noTargetsText()))
                    .setFadeoutTime(3000)
                    .setFillColor(HintUtil.getErrorColor())
                    .createBalloon()
                    .show(event != null ? new RelativePoint(event)
                            : JBPopupFactory.getInstance().guessBestPopupLocation(editor), Balloon.Position.above);
        } else if (event != null) {
            new PsiTargetNavigator<>(targets).navigate(event, title, project);
        } else {
            new PsiTargetNavigator<>(targets).navigate(editor, title);
        }
    }

    @Override
    public final @NotNull String getId() {
        return kind.codeVisionGroup();
    }

    @Override
    public final @NotNull String getGroupId() {
        return kind.codeVisionGroup();
    }

    @Override
    public final @NotNull String getName() {
        return kind.settingName();
    }

    @Override
    public final @NotNull CodeVisionAnchorKind getDefaultAnchor() {
        return CodeVisionAnchorKind.Default;
    }

    @Override
    public final @NotNull List<CodeVisionRelativeOrdering> getRelativeOrderings() {
        return List.of(new CodeVisionRelativeOrdering.CodeVisionRelativeOrderingAfter(JAVA_REFERENCES));
    }

    /** Shows at a step definition how many feature steps it matches. */
    public static final class Steps extends JavaGlueCodeVisionProvider {
        public Steps() {
            super(GlueKind.STEPS);
        }
    }

    /** Shows at a parameter type or a converter how many steps and Examples values it converts. */
    public static final class Converters extends JavaGlueCodeVisionProvider {
        public Converters() {
            super(GlueKind.CONVERTERS);
        }
    }

    /** Shows at a {@code @Meta} type how many tags name it, and at a policy how many tags of the types given it. */
    public static final class Tags extends JavaGlueCodeVisionProvider {
        public Tags() {
            super(GlueKind.TAGS);
        }
    }

    /** Shows at a hook which features, rules and scenarios it wraps. */
    public static final class Hooks extends JavaGlueCodeVisionProvider {
        public Hooks() {
            super(GlueKind.HOOKS);
        }
    }

    /** The Settings entry of one kind's Code Vision group: its name and what it shows. */
    public abstract static class Group implements CodeVisionGroupSettingProvider {

        private final GlueKind kind;

        Group(GlueKind kind) {
            this.kind = kind;
        }

        @Override
        public final @NotNull String getGroupId() {
            return kind.codeVisionGroup();
        }

        @Override
        public final @NotNull String getGroupName() {
            return kind.settingName();
        }

        @Override
        public final @NotNull String getDescription() {
            return kind.settingDescription();
        }

        public static final class Steps extends Group {
            public Steps() {
                super(GlueKind.STEPS);
            }
        }

        public static final class Converters extends Group {
            public Converters() {
                super(GlueKind.CONVERTERS);
            }
        }

        public static final class Tags extends Group {
            public Tags() {
                super(GlueKind.TAGS);
            }
        }

        public static final class Hooks extends Group {
            public Hooks() {
                super(GlueKind.HOOKS);
            }
        }
    }
}
