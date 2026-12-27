package io.github.pickleflow.intellij.gherkin;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.intellij.gherkin.settings.ExtendedGherkinConfigurable;
import io.github.pickleflow.intellij.gherkin.settings.ExtendedGherkinSettings;
import io.github.pickleflow.intellij.gherkin.settings.TagPolicy;

import java.util.List;

/**
 * The tag policy from the settings page, and from a properties file read again whenever it changes. No glue is
 * contributed here, so every tag is one no {@code @Meta} annotation declares.
 */
public class ExtendedGherkinTagPolicyIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
    }

    private static final String FEATURE = """
            # extended: true
            @smoke @Unknown(x = 1)
            Feature: Tags
              Scenario: Tagged
                Given a step
            """;
    private static final String PROPERTIES = "pickleflow.properties";
    private static final String JSON = "pickleflow.json";

    @Override
    protected void tearDown() throws Exception {
        try {
            settings().update(new TagPolicy(TagPolicy.Strictness.OFF, false), false,
                    ExtendedGherkinSettings.DEFAULT_PROPERTIES_FILE);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testUnknownTagsAreIgnoredByDefault() {
        myFixture.configureByText("tags.feature", FEATURE);

        assertEquals(TagPolicy.Strictness.OFF, settings().tagPolicy().strictness());
        assertEquals(List.of(), unknownTags());
    }

    public void testTheSettingsReportUnknownTagsAsErrorsOrWarnings() {
        myFixture.configureByText("tags.feature", FEATURE);

        settings().update(new TagPolicy(TagPolicy.Strictness.ERROR, false), false, "");
        assertEquals(List.of("ERROR @Unknown", "ERROR @smoke"), unknownTags());

        settings().update(new TagPolicy(TagPolicy.Strictness.WARNING, true), false, "");
        assertEquals("plain flags stay allowed", List.of("WARNING @Unknown"), unknownTags());
    }

    public void testThePropertiesFileOverridesTheSettingsKeyByKey() {
        myFixture.addFileToProject(PROPERTIES, "pickleflow.tags.strict = error\n");
        myFixture.configureByText("tags.feature", FEATURE);

        settings().update(new TagPolicy(TagPolicy.Strictness.WARNING, true), true, PROPERTIES);

        assertEquals("strictness from the file, flags from the settings", List.of("ERROR @Unknown"), unknownTags());
    }

    public void testAPropertiesFileNotInUseIsIgnored() {
        myFixture.addFileToProject(PROPERTIES, "pickleflow.tags.strict = error\n");
        myFixture.configureByText("tags.feature", FEATURE);

        settings().update(new TagPolicy(TagPolicy.Strictness.OFF, false), false, PROPERTIES);

        assertEquals(List.of(), unknownTags());
    }

    public void testThePropertiesFileIsReadAgainWhenSavedOrDeleted() throws Exception {
        VirtualFile file = myFixture.addFileToProject(PROPERTIES, "pickleflow.tags.strict = error\n").getVirtualFile();
        myFixture.configureByText("tags.feature", FEATURE);
        settings().update(new TagPolicy(TagPolicy.Strictness.WARNING, false), true, PROPERTIES);
        assertEquals(List.of("ERROR @Unknown", "ERROR @smoke"), unknownTags());

        WriteAction.runAndWait(() -> VfsUtil.saveText(file, "pickleflow.tags.allow-flags = true\n"));
        assertEquals("strictness back to the settings', flags from the file", List.of("WARNING @Unknown"),
                unknownTags());

        WriteAction.runAndWait(() -> file.delete(this));
        assertEquals("the settings alone", List.of("WARNING @Unknown", "WARNING @smoke"), unknownTags());
    }

    public void testTheSettingsPageAppliesAndResets() {
        ExtendedGherkinConfigurable page = new ExtendedGherkinConfigurable(getProject());
        try {
            assertNotNull(page.createComponent());
            assertEquals("PickleFlow", page.getDisplayName());
            assertFalse(page.isModified());
            assertFalse("the file field follows its check box", page.propertiesFile().isEnabled());
            assertFalse(page.strictOverrideHint().isVisible());
            assertFalse(page.allowFlagsOverrideHint().isVisible());

            page.strictTags().setSelectedItem(TagPolicy.Strictness.ERROR);
            page.allowFlags().setSelected(true);
            page.usePropertiesFile().setSelected(true);
            page.propertiesFile().setText(" " + PROPERTIES + " ");
            assertTrue(page.isModified());
            assertTrue(page.propertiesFile().isEnabled());

            page.apply();
            assertFalse(page.isModified());
            assertEquals(new TagPolicy(TagPolicy.Strictness.ERROR, true), settings().tagPolicy());
            assertTrue(settings().usePropertiesFile());
            assertEquals(PROPERTIES, settings().propertiesFile());

            settings().update(new TagPolicy(TagPolicy.Strictness.WARNING, false), false, "other.properties");
            assertTrue(page.isModified());
            page.reset();
            assertFalse(page.isModified());
            assertEquals(TagPolicy.Strictness.WARNING, page.strictTags().getSelectedItem());
            assertEquals("other.properties", page.propertiesFile().getText());
            assertFalse(page.propertiesFile().isEnabled());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testTheJsonFileOverridesSettingsAndShowsOverrideHints() {
        myFixture.addFileToProject(JSON, "{\"strictTags\": true}");
        myFixture.configureByText("tags.feature", FEATURE);
        settings().update(new TagPolicy(TagPolicy.Strictness.OFF, false), true, JSON);

        assertEquals(List.of("ERROR @Unknown", "ERROR @smoke"), unknownTags());

        ExtendedGherkinConfigurable page = new ExtendedGherkinConfigurable(getProject());
        try {
            page.createComponent();
            assertTrue(page.strictOverrideHint().isVisible());
            assertTrue(page.strictOverrideHint().getText().contains(JSON));
            assertFalse(page.allowFlagsOverrideHint().isVisible());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testTheSettingsPageIsRegistered() {
        assertTrue(Configurable.PROJECT_CONFIGURABLE.getExtensions(getProject()).stream()
                .anyMatch(ep -> "io.github.pickleflow.gherkin.settings".equals(ep.id)
                        && "language".equals(ep.parentId)));
    }

    private ExtendedGherkinSettings settings() {
        return ExtendedGherkinSettings.getInstance(getProject());
    }

    /** The unknown-tag problems, as {@code SEVERITY @tag}, sorted (upper case first). */
    private List<String> unknownTags() {
        return myFixture.doHighlighting().stream()
                .filter(info -> info.getDescription() != null
                        && info.getDescription().startsWith("No @Meta annotation declares @"))
                .map(info -> severity(info) + " @" + info.getDescription()
                        .substring("No @Meta annotation declares @".length()))
                .sorted()
                .toList();
    }

    private static String severity(HighlightInfo info) {
        return HighlightSeverity.ERROR.equals(info.getSeverity()) ? "ERROR"
                : HighlightSeverity.WARNING.equals(info.getSeverity()) ? "WARNING" : info.getSeverity().getName();
    }
}
