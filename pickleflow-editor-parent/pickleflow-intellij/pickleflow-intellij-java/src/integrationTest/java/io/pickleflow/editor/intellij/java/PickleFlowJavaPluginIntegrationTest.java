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
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;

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

        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                public @interface DefaultConverter {}
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.PARAMETER)
                public @interface Transpose {}
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface DataTableType {}
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface DocStringType {
                    String[] value() default {};
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.TYPE, ElementType.PACKAGE})
                public @interface Glue {
                    enum Visibility { PACKAGE, PROJECT, LIBRARY }
                    Visibility visibility() default Visibility.PROJECT;
                }
                """);
        myFixture.addClass("""
                package io.pickleflow.gherkin.model;
                public final class DataTable {}
                """);
        myFixture.addClass("""
                package io.pickleflow.gherkin.model;
                public final class DocString {}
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
                import io.pickleflow.annotation.api.AliasFor;
                import io.pickleflow.gherkin.model.tag.*;
                @Meta(targets = {MetaTarget.SCENARIO})
                public @interface Attempts {
                    @AliasFor(attribute = "max")
                    int value();
                    int max() default 1;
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
                import io.pickleflow.gherkin.model.tag.*;
                public @interface Who {
                    String id();
                    String role() default "user";
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.*;
                @Meta(description = "Inherited base", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                public @interface Described {
                    @AliasFor(annotation = Meta.class, attribute = "description")
                    String summary() default "";
                }
                """);
        myFixture.addClass("""
                package demo;
                @Described
                public @interface Audit {
                    Who by() default @Who(id = "system");
                    char grade() default 'A';
                    String[] labels() default "core";
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.*;
                import io.pickleflow.glue.annotation.api.*;
                import java.util.List;
                public class ShopGlue {
                    public record DualPayload(String value) {}
                    public record RawPayload(String body) {}

                    @DefaultConverter
                    public Object convert(Object from, java.lang.reflect.Type to) { return from; }

                    @ParameterType(value = "{sku}", regexps = "SKU-\\\\d+")
                    public String sku(String raw) { return raw; }

                    @ParameterType(value = "{qty}", regexps = "\\\\d+")
                    public int qty(String raw) { return Integer.parseInt(raw); }

                    @DataTableType
                    public DualPayload dualTable(DataTable t) { return new DualPayload("t"); }

                    @DocStringType({"json"})
                    public DualPayload dualDoc(String body) { return new DualPayload(body); }

                    @Given(value = "a stocked item {sku}", description = "Stocks an item")
                    public void stock(String sku) {}

                    @When(value = "the customer buys {qty} of {sku}")
                    public void buyQty(int qty, String sku) {}

                    @When("the customer submits dual payload:")
                    public void submitDual(DualPayload payload) {}

                    @When("the customer submits raw payload:")
                    public void submitRaw(RawPayload payload) {}

                    @When("the customer supplies transposed items:")
                    public void transposedItems(@Transpose List<String> items) {}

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

        // 5. Intra-annotation @AliasFor (default Annotation.class), nested/char/single-array defaults,
        //    composed @Meta default preservation, @DefaultConverter, @Transpose, dual converters, and expressions
        PsiFile advanced = myFixture.configureByText("advanced.feature", """
                # extended: true
                @Audit
                Feature: Advanced Contracts
                  @Attempts(2)
                  @Retry(max = "#{#maxRetries}")
                  Scenario: Dynamic Steps And Converters
                    Given a stocked item ${env.sku:SKU-1}
                    When the customer buys #{#qty} of ${sku}
                    And the customer submits dual payload:
                      | a | b |
                    And the customer submits dual payload:
                      \"\"\"json
                      {"value": "ok"}
                      \"\"\"
                    And the customer submits raw payload:
                      | x |
                    And the customer supplies transposed items:
                      | one | two |
                """);
        List<HighlightInfo> advHighlights = myFixture.doHighlighting();
        assertTrue("Expected zero warnings/errors on valid advanced feature, got: " + advHighlights,
                advHighlights.stream().noneMatch(h -> h.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0));

        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(getProject()).analyze(advanced);
        TagType auditType = analysis.language().tagType("Audit").orElseThrow();
        assertEquals("Inherited base", auditType.description());
        TagAttribute byAttr = auditType.attribute("by").orElseThrow();
        assertFalse("Expected @Who default to keep by optional", byAttr.required());
        assertEquals('A', auditType.attribute("grade").orElseThrow().defaultValue());
        assertEquals(List.of("core"), auditType.attribute("labels").orElseThrow().defaultValue());

        TagType attemptsType = analysis.language().tagType("Attempts").orElseThrow();
        assertTrue(attemptsType.attribute("max").orElseThrow().aliases().contains("value"));
        assertTrue(attemptsType.attribute("value").orElseThrow().aliases().contains("max"));

        // Conflicting @AliasFor attributes trigger error
        myFixture.configureByText("alias-conflict.feature", """
                # extended: true
                Feature: Conflict
                  @Attempts(value = 2, max = 5)
                  Scenario: Bad
                    Given a stocked item SKU-1
                """);
        assertTrue(myFixture.doHighlighting().stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.ERROR
                        && h.getDescription() != null
                        && h.getDescription().contains("aliases of each other")));

        // Cross-module and package @Glue visibility check + private @Meta filtering
        com.intellij.psi.JavaPsiFacade facade = com.intellij.psi.JavaPsiFacade.getInstance(getProject());
        assertNotNull(facade);
        PsiClass hiddenExternal = myFixture.addClass("""
                package other;
                public class HiddenGlue {}
                """);
        PsiClass libraryExternal = myFixture.addClass("""
                package otherlib;
                import io.pickleflow.glue.annotation.api.Glue;
                @Glue(visibility = Glue.Visibility.LIBRARY)
                public class LibraryGlue {
                    public static class NestedInherited {}
                    @Glue(visibility = Glue.Visibility.PROJECT)
                    public static class NestedProject {}
                }
                """);
        PsiClass projectGlueExternal = myFixture.addClass("""
                package otherproj;
                import io.pickleflow.glue.annotation.api.Glue;
                @Glue(visibility = Glue.Visibility.PROJECT)
                public class ProjectGlue {}
                """);
        // Same module: PROJECT-scoped visible to getModule()
        assertTrue(JavaPsiStepReader.isVisibleToModule(hiddenExternal, facade, getModule(),
                facade.getConstantEvaluationHelper()));

        myFixture.addFileToProject("libpkg/package-info.java", """
                @Glue(visibility = Glue.Visibility.LIBRARY)
                package libpkg;
                import io.pickleflow.glue.annotation.api.Glue;
                """);
        PsiClass pkgLibGlue = myFixture.addClass("""
                package libpkg;
                public class PkgLibraryGlue {}
                """);
        PsiClass pkgOverriddenToProject = myFixture.addClass("""
                package libpkg;
                import io.pickleflow.glue.annotation.api.Glue;
                @Glue(visibility = Glue.Visibility.PROJECT)
                public class PkgProjectOverrideGlue {}
                """);
        com.intellij.openapi.module.Module otherModule =
                (com.intellij.openapi.module.Module) java.lang.reflect.Proxy.newProxyInstance(
                        com.intellij.openapi.module.Module.class.getClassLoader(),
                        new Class<?>[]{com.intellij.openapi.module.Module.class},
                        (proxy, method, args) -> {
                            if ("equals".equals(method.getName())) {
                                return args != null && args.length == 1 && args[0] == proxy;
                            }
                            if ("hashCode".equals(method.getName())) {
                                return System.identityHashCode(proxy);
                            }
                            if ("toString".equals(method.getName())) {
                                return "otherModule";
                            }
                            return null;
                        });
        assertFalse(JavaPsiStepReader.isVisibleToModule(hiddenExternal, facade, otherModule,
                facade.getConstantEvaluationHelper()));
        assertFalse(JavaPsiStepReader.isVisibleToModule(projectGlueExternal, facade, otherModule,
                facade.getConstantEvaluationHelper()));
        assertTrue(JavaPsiStepReader.isVisibleToModule(libraryExternal, facade, otherModule,
                facade.getConstantEvaluationHelper()));
        assertTrue(JavaPsiStepReader.isVisible(libraryExternal.findInnerClassByName("NestedInherited", false),
                facade, otherModule, null, facade.getConstantEvaluationHelper()));
        assertFalse(JavaPsiStepReader.isVisible(libraryExternal.findInnerClassByName("NestedProject", false),
                facade, otherModule, null, facade.getConstantEvaluationHelper()));
        assertTrue(JavaPsiStepReader.isVisibleToModule(pkgLibGlue, facade, otherModule,
                facade.getConstantEvaluationHelper()));
        assertFalse(JavaPsiStepReader.isVisibleToModule(pkgOverriddenToProject, facade, otherModule,
                facade.getConstantEvaluationHelper()));

        // Private nested @Meta annotation is ignored (does not collide with public demo.Smoke)
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.*;
                public class PrivateMetaHolder {
                    @Meta
                    private @interface Smoke {}
                }
                """);

        // Package-scoped @Glue(visibility = PACKAGE) end-to-end tests across pkgA and pkgB in the same module
        PsiClass pkgAGlue = myFixture.addClass("""
                package pkgA;
                import io.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class PkgAGlue {
                    @Given("package local step")
                    public void localA() {}
                    @Given("only in pkgA")
                    public void onlyA() {}
                    @Given("only in pkgA alt")
                    public void onlyAAlt() {}
                }
                """);
        PsiClass pkgBGlue = myFixture.addClass("""
                package pkgB;
                import io.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class PkgBGlue {
                    @Given("package local step")
                    public void localB() {}
                }
                """);
        myFixture.addFileToProject("pkgpkg/package-info.java", """
                @Glue(visibility = Glue.Visibility.PACKAGE)
                package pkgpkg;
                import io.pickleflow.glue.annotation.api.Glue;
                """);
        myFixture.addClass("""
                package pkgpkg;
                import io.pickleflow.glue.annotation.api.*;
                public class PkgScoped {
                    @Given("hidden package default step")
                    public void hiddenPkg() {}
                }
                """);
        myFixture.addClass("""
                package pkgpkg;
                import io.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PROJECT)
                public class ProjOverride {
                    @Given("promoted project step")
                    public void promoted() {}
                }
                """);

        // PACKAGE glue is hidden across modules even if package name matches
        assertFalse(JavaPsiStepReader.isVisible(pkgAGlue, facade, otherModule, "pkgA",
                facade.getConstantEvaluationHelper()));

        // pkgA/a.feature sees pkgA PACKAGE glue + @Smoke (no META_TAG_AMBIGUOUS, no STEP_AMBIGUOUS)
        PsiFile pkgAFeature = myFixture.addFileToProject("pkgA/a.feature", """
                # extended: true
                @Smoke
                Feature: Package A
                  Scenario: Uses pkgA
                    Given package local step
                    And only in pkgA
                    And promoted project step
                """);
        myFixture.configureFromExistingVirtualFile(pkgAFeature.getVirtualFile());
        List<HighlightInfo> pkgAHighlights = myFixture.doHighlighting();
        assertTrue("Expected zero warnings/errors in pkgA feature, got: " + pkgAHighlights,
                pkgAHighlights.stream().noneMatch(h -> h.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0));
        ExtendedGherkinStepElement pkgAStep = PsiTreeUtil.findChildOfType(pkgAFeature, ExtendedGherkinStepElement.class);
        assertNotNull(pkgAStep);
        PsiElement pkgATarget = firstResolved(pkgAStep.getReferences());
        assertTrue(pkgATarget instanceof PsiMethod);
        assertEquals(pkgAGlue, ((PsiMethod) pkgATarget).getContainingClass());

        // Completion inside pkgA synthetic copy resolves pkgA via getOriginalFile()
        PsiFile pkgAComp = myFixture.addFileToProject("pkgA/comp.feature", """
                # extended: true
                Feature: Comp A
                  Scenario: Complete
                    Given only in\s
                """);
        myFixture.configureFromExistingVirtualFile(pkgAComp.getVirtualFile());
        int compOffset = pkgAComp.getText().indexOf("Given only in ") + "Given only in ".length();
        assertTrue(compOffset > "Given only in ".length());
        myFixture.getEditor().getCaretModel().moveToOffset(compOffset);
        myFixture.complete(CompletionType.BASIC);
        List<String> compLookups = myFixture.getLookupElementStrings();
        assertNotNull(compLookups);
        assertTrue("Expected 'only in pkgA' completion in pkgA, got: " + compLookups,
                compLookups.stream().anyMatch(s -> s.contains("only in pkgA")));
        assertTrue("Expected 'only in pkgA alt' completion in pkgA, got: " + compLookups,
                compLookups.stream().anyMatch(s -> s.contains("only in pkgA alt")));

        PsiFile pkgACompEmpty = myFixture.addFileToProject("pkgA/comp-empty.feature", """
                # extended: true
                Feature: Comp A Empty
                  Scenario: Complete Empty
                    Given\s
                """);
        myFixture.configureFromExistingVirtualFile(pkgACompEmpty.getVirtualFile());
        int emptyOffset = pkgACompEmpty.getText().indexOf("Given ") + "Given ".length();
        assertTrue(emptyOffset > "Given ".length());
        myFixture.getEditor().getCaretModel().moveToOffset(emptyOffset);
        myFixture.complete(CompletionType.BASIC);
        List<String> emptyLookups = myFixture.getLookupElementStrings();
        assertNotNull(emptyLookups);
        assertTrue("Expected 'only in pkgA' completion after trailing space in pkgA, got: " + emptyLookups,
                emptyLookups.stream().anyMatch(s -> s.contains("only in pkgA")));
        assertTrue("Expected 'package local step' completion after trailing space in pkgA, got: " + emptyLookups,
                emptyLookups.stream().anyMatch(s -> s.contains("package local step")));

        // pkgB/b.feature sees only pkgB's local step (not pkgA's) and cannot see pkgA-only or pkgpkg PACKAGE glue
        PsiFile pkgBFeature = myFixture.addFileToProject("pkgB/b.feature", """
                # extended: true
                Feature: Package B
                  Scenario: Uses pkgB
                    Given package local step
                    And only in pkgA
                    And hidden package default step
                """);
        myFixture.configureFromExistingVirtualFile(pkgBFeature.getVirtualFile());
        List<HighlightInfo> pkgBHighlights = myFixture.doHighlighting();
        assertTrue(pkgBHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("No step definition matches 'only in pkgA'")));
        assertTrue(pkgBHighlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("No step definition matches 'hidden package default step'")));
        ExtendedGherkinStepElement pkgBStep = PsiTreeUtil.findChildOfType(pkgBFeature, ExtendedGherkinStepElement.class);
        assertNotNull(pkgBStep);
        PsiElement pkgBTarget = firstResolved(pkgBStep.getReferences());
        assertTrue(pkgBTarget instanceof PsiMethod);
        assertEquals(pkgBGlue, ((PsiMethod) pkgBTarget).getContainingClass());

        // Shortest-depth composed @Step resolution beats deeper first-declared carrier
        myFixture.addClass("""
                package demo;
                import io.pickleflow.annotation.api.AliasFor;
                import io.pickleflow.gherkin.model.step.StepType;
                import io.pickleflow.glue.annotation.api.Step;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.ANNOTATION_TYPE)
                @Step(kind = StepType.Kind.WHEN)
                @interface DeepWhenCarrier {}
                """);
        myFixture.addClass("""
                package demo;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.ANNOTATION_TYPE)
                @DeepWhenCarrier
                @interface DeeperWhenCarrier {}
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.step.StepType;
                import io.pickleflow.glue.annotation.api.Step;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.ANNOTATION_TYPE)
                @Step(kind = StepType.Kind.GIVEN)
                @interface DirectGivenCarrier {}
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.annotation.api.AliasFor;
                import io.pickleflow.glue.annotation.api.Step;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @DeeperWhenCarrier
                @DirectGivenCarrier
                public @interface NearestWinsStep {
                    @AliasFor(annotation = Step.class) String value();
                }
                """);
        myFixture.addClass("""
                package demo;
                public class NearestDepthGlue {
                    @NearestWinsStep("nearest depth step")
                    public void nearestDepthStep() {}
                }
                """);
        PsiFile nearestFeature = myFixture.configureByText("nearest-depth.feature", """
                # extended: true
                Feature: Nearest Step Depth
                  Scenario: Uses nearest @Step carrier
                    Given nearest depth step
                """);
        assertTrue(myFixture.doHighlighting().stream()
                .noneMatch(h -> h.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0));
        StepType nearestStepType = ExtendedGherkinLanguageService.getInstance(getProject())
                .analyze(nearestFeature)
                .language()
                .stepTypes()
                .stream()
                .filter(s -> s.pattern().equals("nearest depth step"))
                .findFirst()
                .orElseThrow();
        assertEquals(StepType.Kind.GIVEN, nearestStepType.kind());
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
