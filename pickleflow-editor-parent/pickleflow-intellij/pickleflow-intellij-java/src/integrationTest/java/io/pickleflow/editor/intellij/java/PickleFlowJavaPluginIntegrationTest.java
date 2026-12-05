package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;

import java.util.Collection;
import java.util.List;

/**
 * Headless IntelliJ IDEA Java integration tests verifying live uncompiled Java PSI glue scanning for {@code @Meta}
 * tags, {@code @Step}/{@code @Given}/{@code @When}/{@code @Then}/composed annotations, completions, diagnostics,
 * deprecation warnings, and Go to Definition.
 */
public class PickleFlowJavaPluginIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    private void addPickleFlowApiAndGlueClasses() {
        myFixture.addClass("""
                package io.pickleflow.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface AliasFor {
                    Class<? extends Annotation> annotation() default Annotation.class;
                    String attribute() default "";
                    String value() default "";
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.gherkin.model.tag;
                public enum MetaTarget { FEATURE, RULE, SCENARIO, EXAMPLES }
                """);
        myFixture.addClass("""
                package io.pickleflow.gherkin.model.tag;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.ANNOTATION_TYPE)
                public @interface Meta {
                    String value() default "";
                    String[] aliases() default {};
                    String description() default "";
                    MetaTarget[] targets() default {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO, MetaTarget.EXAMPLES};
                    boolean repeatable() default false;
                    String deprecatedReason() default "";
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.gherkin.model.step;
                public final class StepType {
                    public enum Kind { ANY, GIVEN, WHEN, THEN }
                    public enum PatternKind { EXPRESSION, REGEX }
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import io.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
                public @interface Step {
                    String value() default "";
                    StepType.PatternKind patternKind() default StepType.PatternKind.EXPRESSION;
                    StepType.Kind kind() default StepType.Kind.ANY;
                    String description() default "";
                    String deprecated() default "";
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import io.pickleflow.annotation.api.AliasFor;
                import io.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.GIVEN)
                public @interface Given {
                    @AliasFor(annotation = Step.class) String value();
                    @AliasFor(annotation = Step.class) String description() default "";
                    @AliasFor(annotation = Step.class) String deprecated() default "";
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import io.pickleflow.annotation.api.AliasFor;
                import io.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.WHEN)
                public @interface When {
                    @AliasFor(annotation = Step.class) String value();
                    @AliasFor(annotation = Step.class) String deprecated() default "";
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface ParameterType {
                    String value();
                    String[] regexps();
                    int valueGroup() default 0;
                    String escape() default "";
                    String description() default "";
                }
                """);

        // Uncompiled user @Meta tags and Java glue
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.*;
                @Meta(description = "Smoke tests", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.*;
                @Meta(targets = {MetaTarget.SCENARIO})
                public @interface Retry {
                    int max();
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.*;
                @Meta(deprecatedReason = "Use @Smoke instead")
                public @interface LegacyTag {}
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class ShopGlue {
                    @ParameterType(value = "{sku}", regexps = "SKU-\\\\d+")
                    public String sku(String raw) { return raw; }

                    @Given(value = "a stocked item {sku}", description = "Stocks an item")
                    public void stock(String sku) {}

                    @When(value = "the customer buys {sku}", deprecated = "Use new buy")
                    public void legacyBuy(String sku) {}
                }
                """);
    }

    public void testLiveJavaPsiValidationNavigationAndCompletionsWithoutCompiling() {
        IdeaPluginDescriptor gherkinPlugin = PluginManagerCore.getPlugin(
                PluginId.getId("io.pickleflow.intellij.gherkin"));
        IdeaPluginDescriptor javaPlugin = PluginManagerCore.getPlugin(
                PluginId.getId("io.pickleflow.intellij.java"));
        assertNotNull(gherkinPlugin);
        assertNotNull(javaPlugin);

        addPickleFlowApiAndGlueClasses();

        // 1. Valid feature against uncompiled Java PSI glue: zero errors or warnings
        PsiFile valid = myFixture.configureByText("valid.feature", """
                # extended: true
                @Smoke
                Feature: Live Shop
                  @Retry(max = 3)
                  Scenario: Valid Order
                    Given a stocked item SKU-42
                """);
        List<HighlightInfo> validHighlights = myFixture.doHighlighting();
        assertTrue("Expected no errors or warnings on valid feature",
                validHighlights.stream().noneMatch(h -> h.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0));

        // 2. Go to Definition: @Smoke -> PsiClass demo.Smoke, Given step -> PsiMethod ShopGlue#stock
        ExtendedGherkinTagElement tagElement = PsiTreeUtil.findChildOfType(valid, ExtendedGherkinTagElement.class);
        assertNotNull(tagElement);
        PsiElement resolvedTag = firstResolved(tagElement.getReferences());
        assertTrue("Expected @Smoke to resolve to PsiClass demo.Smoke", resolvedTag instanceof PsiClass);
        assertEquals("demo.Smoke", ((PsiClass) resolvedTag).getQualifiedName());

        ExtendedGherkinStepElement stepElement = PsiTreeUtil.findChildOfType(valid, ExtendedGherkinStepElement.class);
        assertNotNull(stepElement);
        PsiElement resolvedStep = firstResolved(stepElement.getReferences());
        assertTrue("Expected step to resolve to PsiMethod ShopGlue#stock", resolvedStep instanceof PsiMethod);
        assertEquals("stock", ((PsiMethod) resolvedStep).getName());

        // 3. Deprecations, missing @Meta attribute error, unimplemented step, and outline without Examples
        myFixture.configureByText("issues.feature", """
                # extended: true
                @LegacyTag
                Feature: Issues
                  @Retry
                  Scenario Outline: Broken <k>
                    Given a stocked item <k>
                    When the customer buys SKU-7
                    And missing step
                """);
        List<HighlightInfo> issueHighlights = myFixture.doHighlighting();
        assertTrue(issueHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.ERROR
                        && h.getDescription() != null
                        && h.getDescription().contains("missing required attribute 'max'")));
        assertTrue(issueHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("@LegacyTag is deprecated")));
        assertTrue(issueHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("deprecated")));
        assertTrue(issueHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("has no Examples")));
        assertTrue(issueHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("No step definition matches 'missing step'")));

        // 4. Completions propose @Meta tags from live Java PSI and replace without duplicating '@'
        myFixture.configureByText("complete-tags.feature", """
                # extended: true
                @<caret>
                Feature: Complete Tags
                  Scenario: One
                    Given a stocked item SKU-1
                """);
        myFixture.complete(CompletionType.BASIC);
        List<String> tagLookups = myFixture.getLookupElementStrings();
        assertNotNull(tagLookups);
        assertTrue(tagLookups.stream().anyMatch(s -> s.contains("Smoke")));

        PsiFile autoTag = myFixture.configureByText("auto-complete-tag.feature", """
                # extended: true
                @Smo<caret>
                Feature: Auto Complete Tag
                  Scenario: One
                    Given a stocked item SKU-1
                """);
        myFixture.complete(CompletionType.BASIC);
        assertTrue(autoTag.getText().contains("@Smoke"));
        assertFalse(autoTag.getText().contains("@@Smoke"));
    }

    private static PsiElement firstResolved(PsiReference[] refs) {
        for (PsiReference ref : refs) {
            PsiElement target = ref.resolve();
            if (target != null) {
                return target;
            }
        }
        return null;
    }
}
