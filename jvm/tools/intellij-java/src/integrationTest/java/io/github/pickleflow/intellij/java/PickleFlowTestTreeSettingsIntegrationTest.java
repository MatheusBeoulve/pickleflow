package io.github.pickleflow.intellij.java;

import com.intellij.openapi.options.Configurable;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.intellij.java.execution.PickleFlowTestTreeConfigurable;
import io.github.pickleflow.intellij.java.execution.PickleFlowTestTreeSettings;

/**
 * The Test Runner settings page: whether arounds and configurers are nodes of the test tree, and whether
 * {@code Examples} lines carry run icons.
 */
public class PickleFlowTestTreeSettingsIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void tearDown() throws Exception {
        try {
            PickleFlowTestTreeSettings.getInstance().showArounds(true);
            PickleFlowTestTreeSettings.getInstance().examplesRunIcon(false);
            PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons(false);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testShowsAroundsByDefault() {
        assertTrue(PickleFlowTestTreeSettings.getInstance().showArounds());
    }

    public void testHidesExamplesRunIconsByDefault() {
        assertFalse(PickleFlowTestTreeSettings.getInstance().examplesRunIcon());
        assertFalse(PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons());
    }

    public void testTheSettingsPageAppliesTheExamplesRunIcons() {
        PickleFlowTestTreeConfigurable page = new PickleFlowTestTreeConfigurable();
        try {
            page.createComponent();
            assertFalse(page.examplesRunIcon().isSelected());
            assertFalse(page.examplesRowRunIcons().isSelected());

            page.examplesRowRunIcons().setSelected(true);
            assertTrue(page.isModified());
            page.apply();
            assertFalse(page.isModified());
            assertFalse(PickleFlowTestTreeSettings.getInstance().examplesRunIcon());
            assertTrue(PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons());

            page.examplesRunIcon().setSelected(true);
            page.apply();
            assertTrue(PickleFlowTestTreeSettings.getInstance().examplesRunIcon());
            assertTrue(PickleFlowTestTreeSettings.getInstance().showArounds());

            page.examplesRunIcon().setSelected(false);
            page.reset();
            assertTrue(page.examplesRunIcon().isSelected());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testIsAPageUnderExtendedGherkin() {
        assertTrue(Configurable.APPLICATION_CONFIGURABLE.getExtensionList().stream()
                .anyMatch(page -> "io.github.pickleflow.java.settings.testTree".equals(page.id)
                        && "io.github.pickleflow.gherkin.settings".equals(page.parentId)
                        && PickleFlowTestTreeConfigurable.class.getName().equals(page.instanceClass)));
    }

    public void testTheSettingsPageAppliesAndResets() {
        PickleFlowTestTreeConfigurable page = new PickleFlowTestTreeConfigurable();
        try {
            page.createComponent();
            assertFalse(page.isModified());
            assertTrue(page.showArounds().isSelected());

            page.showArounds().setSelected(false);
            assertTrue(page.isModified());
            page.apply();
            assertFalse(page.isModified());
            assertFalse(PickleFlowTestTreeSettings.getInstance().showArounds());

            page.showArounds().setSelected(true);
            page.reset();
            assertFalse(page.showArounds().isSelected());
        } finally {
            page.disposeUIResources();
        }
    }
}
