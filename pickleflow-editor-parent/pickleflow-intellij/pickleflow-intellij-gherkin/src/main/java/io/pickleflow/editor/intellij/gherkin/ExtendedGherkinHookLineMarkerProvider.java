package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Marks, in the gutter, the keyword of a feature, rule or scenario with the hooks that wrap it when it runs, such as an
 * {@code @Around(scope = "scenario")} method whose filter selects the scenario, each navigating to its declaration in
 * the order they wrap it, outermost first. A node no hook wraps gets no mark.
 *
 * <p>A scenario outline is wrapped as its rows are, so a hook selecting one of its Examples marks it.</p>
 */
public final class ExtendedGherkinHookLineMarkerProvider extends RelatedItemLineMarkerProvider {

    /** Around advice, as a hook is: it runs around what it wraps. */
    private static final Icon ICON = AllIcons.Nodes.Aspect;

    @Override
    public @NotNull Icon getIcon() {
        return ICON;
    }

    @Override
    public @NotNull String getName() {
        return ExtendedGherkinBundle.message("gutter.hooks.name");
    }

    @Override
    protected void collectNavigationMarkers(@NotNull PsiElement element,
                                            @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        if (element.getFirstChild() != null) {
            return;
        }
        NodeKind kind = kindOf(element.getNode().getElementType());
        PsiFile file = element.getContainingFile();
        if (kind == null || !(file instanceof ExtendedGherkinFile)) {
            return;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        if (analysis.glue().hooks().isEmpty()) {
            return;
        }
        SyntaxNode node = null;
        for (SyntaxNode enclosing : analysis.tree().nodesAt(element.getTextRange().getStartOffset())) {
            if (enclosing.kind() == kind) {
                node = enclosing;
            }
        }
        if (node == null) {
            return;
        }
        List<GherkinHook> wrapping = analysis.hooks().wrapping(node);
        List<PsiElement> targets = new ArrayList<>(wrapping.size());
        List<String> labels = new ArrayList<>(wrapping.size());
        for (GherkinHook hook : wrapping) {
            PsiElement target = analysis.glue().hookResolver().apply(hook.id());
            if (target != null) {
                targets.add(target);
                labels.add(hook.label());
            }
        }
        if (!targets.isEmpty()) {
            result.add(NavigationGutterIconBuilder.create(ICON)
                    .setTargets(targets)
                    .setPopupTitle(ExtendedGherkinBundle.message("gutter.hooks.popup.title"))
                    .setTooltipText(ExtendedGherkinBundle.message("gutter.hooks.tooltip", String.join(", ", labels)))
                    .createLineMarkerInfo(element));
        }
    }

    /** The kind of node whose keyword {@code type} is, when hooks can wrap it, else {@code null}. */
    private static @Nullable NodeKind kindOf(IElementType type) {
        if (type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.FEATURE_KEYWORD))) {
            return NodeKind.FEATURE;
        }
        if (type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.RULE_KEYWORD))) {
            return NodeKind.RULE;
        }
        if (type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_KEYWORD))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_OUTLINE_KEYWORD))) {
            return NodeKind.SCENARIO;
        }
        return null;
    }
}
