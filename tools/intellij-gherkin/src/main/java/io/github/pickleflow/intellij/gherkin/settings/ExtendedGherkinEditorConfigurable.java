package io.github.pickleflow.intellij.gherkin.settings;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.util.NlsContexts;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UIUtil;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinBundle;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinInlayHintsProvider;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings &gt; Languages &amp; Frameworks &gt; PickleFlow &gt; Editor: how matched step arguments are displayed in
 * every project.
 */
public final class ExtendedGherkinEditorConfigurable implements Configurable {

    private final JBCheckBox showParameterNames =
            new JBCheckBox(ExtendedGherkinBundle.message("settings.show.parameter.names"));
    private final JBCheckBox highlightArguments =
            new JBCheckBox(ExtendedGherkinBundle.message("settings.highlight.arguments"));
    private @Nullable JPanel panel;

    @Override
    public @NlsContexts.ConfigurableName String getDisplayName() {
        return ExtendedGherkinBundle.message("configurable.editor.name");
    }

    @Override
    public JComponent createComponent() {
        JBLabel editorNote = new JBLabel(ExtendedGherkinBundle.message("settings.editor.note"));
        editorNote.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        editorNote.setFontColor(UIUtil.FontColor.BRIGHTER);
        panel = FormBuilder.createFormBuilder()
                .addComponent(showParameterNames)
                .addComponent(highlightArguments)
                .addComponent(editorNote)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return Objects.requireNonNull(panel);
    }

    @Override
    public boolean isModified() {
        ExtendedGherkinEditorSettings editor = ExtendedGherkinEditorSettings.getInstance();
        return ExtendedGherkinInlayHintsProvider.shown() != showParameterNames.isSelected()
                || editor.highlightStepArguments() != highlightArguments.isSelected();
    }

    @Override
    public void apply() {
        ExtendedGherkinInlayHintsProvider.show(showParameterNames.isSelected());
        ExtendedGherkinEditorSettings editor = ExtendedGherkinEditorSettings.getInstance();
        editor.highlightStepArguments(highlightArguments.isSelected());
    }

    @Override
    public void reset() {
        showParameterNames.setSelected(ExtendedGherkinInlayHintsProvider.shown());
        ExtendedGherkinEditorSettings editor = ExtendedGherkinEditorSettings.getInstance();
        highlightArguments.setSelected(editor.highlightStepArguments());
    }

    @Override
    public void disposeUIResources() {
        panel = null;
    }

    @TestOnly
    public JBCheckBox showParameterNames() {
        return showParameterNames;
    }

    @TestOnly
    public JBCheckBox highlightArguments() {
        return highlightArguments;
    }
}
