package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * A tag required on every feature, as the editor shows it: an error on each feature without it, fixed by adding it.
 */
public class ExtendedGherkinRequiredTagIntegrationTest extends BasePlatformTestCase {

    private static final TagType OWNER = new TagType("demo.Owner", "Owner", List.of(), "",
            List.of(MetaTarget.FEATURE), false, "", List.of(), List.of(MetaTarget.FEATURE));

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        GherkinGlueSnapshot glue = new GherkinGlueSnapshot(
                GherkinVocabulary.builder().tagTypes(List.of(OWNER)).build(), id -> null, id -> null);
        ExtensionTestUtil.maskExtensions(GherkinGlueContributor.EP_NAME, List.of(new GherkinGlueContributor() {
            @Override
            public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
                return glue;
            }

            @Override
            public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
                return ModificationTracker.NEVER_CHANGED;
            }
        }), getTestRootDisposable());
    }

    public void testAFeatureWithoutTheTagIsAnErrorFixedByAddingIt() {
        PsiFile file = myFixture.configureByText("orders.feature", """
                Feature: Orders
                  Scenario: Place
                    Given an order
                """);

        List<HighlightInfo> missing = missing();
        assertEquals(1, missing.size());
        assertEquals(HighlightSeverity.ERROR, missing.get(0).getSeverity());
        assertEquals("Feature", file.getText().substring(missing.get(0).getStartOffset(),
                missing.get(0).getEndOffset()));

        IntentionAction add = myFixture.getAllQuickFixes().stream()
                .filter(fix -> fix.getText().equals("Add @Owner"))
                .findFirst()
                .orElseThrow();
        myFixture.launchAction(add);

        assertEquals("""
                @Owner
                Feature: Orders
                  Scenario: Place
                    Given an order
                """, file.getText());
        assertEquals(List.of(), missing());
    }

    public void testAFeatureCarryingTheTagIsFine() {
        myFixture.configureByText("orders.feature", """
                @Owner
                Feature: Orders
                """);

        assertEquals(List.of(), missing());
    }

    private List<HighlightInfo> missing() {
        return myFixture.doHighlighting().stream()
                .filter(info -> "@Owner is required on every feature".equals(info.getDescription()))
                .toList();
    }
}
