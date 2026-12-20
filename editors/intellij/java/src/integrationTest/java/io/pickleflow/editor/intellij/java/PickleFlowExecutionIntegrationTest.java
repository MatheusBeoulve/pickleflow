package io.pickleflow.editor.intellij.java;

import com.intellij.execution.Location;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.pickleflow.editor.intellij.java.execution.PickleFlowRunConfiguration;
import io.pickleflow.editor.intellij.java.execution.PickleFlowRunConfigurationProducer;
import io.pickleflow.editor.intellij.java.execution.PickleFlowRunConfigurationType;
import io.pickleflow.editor.intellij.java.execution.PickleFlowRunLineMarkerContributor;
import io.pickleflow.editor.intellij.java.execution.PickleFlowRunSupport;
import io.pickleflow.editor.intellij.java.execution.PickleFlowRunTargetKind;
import io.pickleflow.editor.intellij.java.execution.PickleFlowTestLocator;

import java.util.List;

/**
 * Integration tests verifying PickleFlow run configuration registration, target resolution, gutter line markers,
 * source navigation, and configuration validation in IntelliJ IDEA.
 */
public class PickleFlowExecutionIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    private void addPickleFlowMainStub() {
        myFixture.addClass("""
                package io.pickleflow.runner.core;
                public final class PickleFlowMain {
                    public static void main(String[] args) {}
                }
                """);
    }

    public void testResolvesFeatureRuleScenarioOutlineExamplesAndRowTargets() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/checkout.feature", """
                @smoke
                Feature: Checkout

                  @fast
                  Scenario: Buy item
                    Given a cart

                  Rule: Discounts
                    Scenario Outline: Apply coupon
                      When I apply <code>
                      Examples:
                        | code |
                        | SAVE |
                """);

        // Tag line resolves to the Feature keyword line (line 2)
        PsiElement featureTag = feature.findElementAt(feature.getText().indexOf("@smoke"));
        assertNotNull(featureTag);
        PickleFlowRunSupport.ResolvedTarget featureTarget = PickleFlowRunSupport.resolveTarget(featureTag);
        assertNotNull(featureTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, featureTarget.kind());
        assertEquals("features/checkout.feature", featureTarget.resourcePath());
        assertEquals(2, featureTarget.line());

        // Step inside Scenario resolves to the Scenario keyword line (line 5)
        PsiElement step = feature.findElementAt(feature.getText().indexOf("Given a cart"));
        assertNotNull(step);
        PickleFlowRunSupport.ResolvedTarget scenarioTarget = PickleFlowRunSupport.resolveTarget(step);
        assertNotNull(scenarioTarget);
        assertEquals(5, scenarioTarget.line());

        // Data row inside Examples resolves to the row line (line 13)
        PsiElement dataRow = feature.findElementAt(feature.getText().indexOf("SAVE"));
        assertNotNull(dataRow);
        PickleFlowRunSupport.ResolvedTarget rowTarget = PickleFlowRunSupport.resolveTarget(dataRow);
        assertNotNull(rowTarget);
        assertEquals(13, rowTarget.line());

        // Header row is not an executable data row — resolves to Examples keyword line (line 11)
        PsiElement headerRow = feature.findElementAt(feature.getText().indexOf("code |"));
        assertNotNull(headerRow);
        PickleFlowRunSupport.ResolvedTarget headerTarget = PickleFlowRunSupport.resolveTarget(headerRow);
        assertNotNull(headerTarget);
        assertEquals(11, headerTarget.line());
    }

    public void testLineMarkerProducerLocatorAndValidation() throws Exception {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/cart.feature", """
                Feature: Cart

                  Scenario: Add
                    Given an item
                """);

        PsiElement scenarioKeyword = feature.findElementAt(feature.getText().indexOf("Scenario:"));
        assertNotNull(scenarioKeyword);
        assertTrue(PickleFlowRunSupport.isRunnableKeywordToken(scenarioKeyword));

        PickleFlowRunLineMarkerContributor contributor = new PickleFlowRunLineMarkerContributor();
        assertNotNull(contributor.getInfo(scenarioKeyword));

        PickleFlowRunConfigurationType type = PickleFlowRunConfigurationType.getInstance();
        assertNotNull(type);
        PickleFlowRunConfiguration config = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());

        PickleFlowRunConfigurationProducer producer = new PickleFlowRunConfigurationProducer();
        ConfigurationContext context = new ConfigurationContext(scenarioKeyword);
        assertNotNull(producer.findOrCreateConfigurationFromContext(context));

        // Source locator navigates pickleflow://features/cart.feature:3 back to the editable file
        @SuppressWarnings("rawtypes")
        List<Location> locations = PickleFlowTestLocator.INSTANCE.getLocation(
                PickleFlowRunSupport.LOCATION_PROTOCOL,
                "features/cart.feature:3",
                getProject(),
                GlobalSearchScope.allScope(getProject()));
        assertEquals(1, locations.size());
        assertEquals(feature, locations.get(0).getPsiElement().getContainingFile());

        // Validation catches invalid query syntax
        config.setModule(getModule());
        config.setTargetKind(PickleFlowRunTargetKind.QUERY);
        config.setQuery("(((");
        try {
            config.checkConfiguration();
            fail("Expected RuntimeConfigurationError for invalid query");
        } catch (RuntimeConfigurationError expected) {
            assertTrue(expected.getMessageHtml().toString().contains("Invalid query expression"));
        }

        config.setQuery("@smoke");
        config.checkConfiguration();
    }
}
