package io.github.pickleflow.intellij.java.execution;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.util.NlsContexts;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UIUtil;
import io.github.pickleflow.intellij.java.PickleFlowJavaBundle;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings &gt; Languages &amp; Frameworks &gt; Extended Gherkin &gt; Test Runner: how PickleFlow runs show in the
 * test tree, and which {@code Examples} lines carry a run icon, for every project.
 */
public final class PickleFlowTestTreeConfigurable implements Configurable {

    private final JBCheckBox showArounds = new JBCheckBox(PickleFlowJavaBundle.message("settings.test.tree.arounds"));
    private final JBCheckBox examplesRunIcon =
            new JBCheckBox(PickleFlowJavaBundle.message("settings.test.tree.examples"));
    private final JBCheckBox examplesRowRunIcons =
            new JBCheckBox(PickleFlowJavaBundle.message("settings.test.tree.examples.rows"));
    private @Nullable JPanel panel;

    @Override
    public @NlsContexts.ConfigurableName String getDisplayName() {
        return PickleFlowJavaBundle.message("settings.test.tree.name");
    }

    @Override
    public JComponent createComponent() {
        JBLabel note = new JBLabel(PickleFlowJavaBundle.message("settings.test.tree.arounds.note"));
        note.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        note.setFontColor(UIUtil.FontColor.BRIGHTER);
        panel = FormBuilder.createFormBuilder()
                .addComponent(showArounds)
                .addComponent(note)
                .addComponent(new TitledSeparator(PickleFlowJavaBundle.message("settings.test.tree.gutter")))
                .addComponent(examplesRunIcon)
                .addComponent(examplesRowRunIcons)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return Objects.requireNonNull(panel);
    }

    @Override
    public boolean isModified() {
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        return settings.showArounds() != showArounds.isSelected()
                || settings.examplesRunIcon() != examplesRunIcon.isSelected()
                || settings.examplesRowRunIcons() != examplesRowRunIcons.isSelected();
    }

    @Override
    public void apply() {
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        settings.showArounds(showArounds.isSelected());
        if (settings.examplesRunIcon() != examplesRunIcon.isSelected()) {
            settings.examplesRunIcon(examplesRunIcon.isSelected());
        }
        if (settings.examplesRowRunIcons() != examplesRowRunIcons.isSelected()) {
            settings.examplesRowRunIcons(examplesRowRunIcons.isSelected());
        }
    }

    @Override
    public void reset() {
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        showArounds.setSelected(settings.showArounds());
        examplesRunIcon.setSelected(settings.examplesRunIcon());
        examplesRowRunIcons.setSelected(settings.examplesRowRunIcons());
    }

    @Override
    public void disposeUIResources() {
        panel = null;
    }

    @TestOnly
    public JBCheckBox showArounds() {
        return showArounds;
    }

    @TestOnly
    public JBCheckBox examplesRunIcon() {
        return examplesRunIcon;
    }

    @TestOnly
    public JBCheckBox examplesRowRunIcons() {
        return examplesRowRunIcons;
    }
}
