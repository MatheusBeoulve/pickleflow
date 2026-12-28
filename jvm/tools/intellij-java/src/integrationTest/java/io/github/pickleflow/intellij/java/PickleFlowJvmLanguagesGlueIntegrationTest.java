package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameIdentifierOwner;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.intellij.gherkin.api.GherkinGlueSnapshot;
import io.github.pickleflow.intellij.gherkin.api.GherkinGlueUnavailability;
import io.github.pickleflow.intellij.gherkin.api.GherkinHook;
import io.github.pickleflow.intellij.gherkin.api.GherkinUnavailableStep;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the editor sees of glue written in the JVM languages other than Java that the indexer reads, Kotlin and
 * Groovy, alone and mixed with Java: the same glue the {@code polyglot-*} integration tests bind when they build. A
 * feature the build binds must bind in the editor too, its steps leading to the Kotlin or Groovy methods.
 */
public class PickleFlowJvmLanguagesGlueIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    /** The Java project on the running JDK, with the Kotlin standard library a Kotlin project has. */
    private static final LightProjectDescriptor WITH_KOTLIN_STDLIB =
            new DefaultLightProjectDescriptor(PickleFlowTestProjects::jdk) {
        @Override
        public void configureModule(Module module, ModifiableRootModel model, ContentEntry contentEntry) {
            super.configureModule(module, model, contentEntry);
            Path lib = Path.of(PathManager.getHomePath(), "plugins", "Kotlin", "kotlinc", "lib");
            if (!Files.isRegularFile(lib.resolve("kotlin-stdlib.jar"))) {
                throw new IllegalStateException("no Kotlin standard library in the test IDE at " + lib);
            }
            PsiTestUtil.addLibrary(model, "kotlin-stdlib", lib.toString(), "kotlin-stdlib.jar");
        }
    };

    private final JavaPsiGlueContributor contributor = new JavaPsiGlueContributor();

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return WITH_KOTLIN_STDLIB;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
    }

    // ---- Kotlin ----

    public void testKotlinClassStepsAreGlue() {
        addKotlinGiftCards();
        GherkinGlueSnapshot glue = glueOf(giftCardFeature());

        assertEquals(List.of("I pay with gift card {giftcard}", "I write on the gift card:",
                        "the gift card reads {string}", "these gift cards were sold:"),
                patterns(glue));
        assertTrue("the Kotlin @ParameterType is a placeholder",
                placeholders(glue).contains("{giftcard}"));
    }

    public void testKotlinClassStepsBindTheFeature() {
        addKotlinGiftCards();
        PsiFile feature = giftCardFeature();

        assertNoProblems(feature);
        assertResolvesInto(feature, "I pay with gift card", "GiftCardSteps.kt");
        assertResolvesInto(feature, "the gift card reads", "GiftCardSteps.kt");
    }

    public void testKotlinObjectGlueIsGlue() {
        myFixture.addFileToProject("demo/FraudChecks.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Around
                import io.github.pickleflow.glue.annotation.api.Then
                import io.github.pickleflow.glue.annotation.api.Where
                import io.github.pickleflow.platform.api.Execution

                /** A Kotlin object, its glue methods static. */
                object FraudChecks {
                    @JvmStatic
                    @Around(scope = "scenario")
                    @Where("@fraud-check")
                    fun checkForFraud(scenario: Execution) {
                        scenario.proceed()
                    }

                    @JvmStatic
                    @Then("the payment was checked for fraud")
                    fun checkedForFraud() {}
                }
                """);
        PsiFile feature = myFixture.configureByText("fraud.feature", """
                Feature: Fraud
                  Scenario: Checked
                    Then the payment was checked for fraud
                """);

        assertEquals(List.of("the payment was checked for fraud"), patterns(glueOf(feature)));
        assertNoProblems(feature);
        assertResolvesInto(feature, "the payment was checked", "FraudChecks.kt");
        assertTrue("the object's around is a hook", hookLabels(feature).stream()
                .anyMatch(label -> label.contains("checkForFraud")));
    }

    public void testKotlinGlueVisibilityLimitsItsReach() {
        myFixture.addFileToProject("shop/ShopSteps.kt", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Glue
                import io.github.pickleflow.glue.annotation.api.Given

                @Glue(visibility = Glue.Visibility.PACKAGE)
                class ShopSteps {
                    @Given("a shop")
                    fun shop() {}
                }
                """);
        PsiFile inShop = myFixture.addFileToProject("shop/shop.feature", """
                Feature: Shop
                  Scenario: Open
                    Given a shop
                """);
        PsiFile elsewhere = myFixture.addFileToProject("other/other.feature", """
                Feature: Other
                  Scenario: Open
                    Given a shop
                """);

        assertEquals("PACKAGE glue reaches its package's features", List.of("a shop"), patterns(glueOf(inShop)));
        GherkinGlueSnapshot other = glueOf(elsewhere);
        assertEquals("PACKAGE glue reaches no other package's features", List.of(), patterns(other));
        assertEquals("and the editor says why", List.of("a shop"),
                other.unavailableSteps().stream().map(GherkinUnavailableStep::stepType).map(StepType::pattern)
                        .toList());
    }

    public void testKotlinGlueTakesItsOwnPackagesGlueNotItsDirectorys() {
        // Kotlin lets a file's package differ from its directory: the build reads the package-info of the package
        myFixture.addFileToProject("steps/package-info.java", """
                @Glue(visibility = Glue.Visibility.PACKAGE)
                package steps;

                import io.github.pickleflow.glue.annotation.api.Glue;
                """);
        myFixture.addFileToProject("steps/ShopSteps.kt", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given

                class ShopSteps {
                    @Given("a shop")
                    fun shop() {}
                }
                """);
        PsiFile elsewhere = myFixture.addFileToProject("other/other.feature", """
                Feature: Other
                  Scenario: Open
                    Given a shop
                """);

        assertEquals("glue of package shop, which has no @Glue, is PROJECT glue", List.of("a shop"),
                patterns(glueOf(elsewhere)));

        // and once package shop has a package-info, in its own directory, the glue takes that one
        myFixture.addFileToProject("shop/package-info.java", """
                @Glue(visibility = Glue.Visibility.PACKAGE)
                package shop;

                import io.github.pickleflow.glue.annotation.api.Glue;
                """);
        PsiFile inShop = myFixture.addFileToProject("shop/shop.feature", """
                Feature: Shop
                  Scenario: Open
                    Given a shop
                """);
        assertEquals("package shop's PACKAGE glue reaches its features", List.of("a shop"), patterns(glueOf(inShop)));
        assertEquals("and no other package's", List.of(), patterns(glueOf(elsewhere)));
    }

    public void testJavaGlueVisibilityLimitsItsReach() {
        // the Kotlin test's control: the same glue in Java
        myFixture.addClass("""
                package shop;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class ShopSteps {
                    @Given("a shop")
                    public void shop() {}
                }
                """);
        PsiFile inShop = myFixture.addFileToProject("shop/shop.feature", """
                Feature: Shop
                  Scenario: Open
                    Given a shop
                """);
        PsiFile elsewhere = myFixture.addFileToProject("other/other.feature", """
                Feature: Other
                  Scenario: Open
                    Given a shop
                """);

        assertEquals(List.of("a shop"), patterns(glueOf(inShop)));
        assertEquals(List.of(), patterns(glueOf(elsewhere)));
    }

    // ---- @Glue visibility, read alike in every JVM language ----

    public void testGroovyGlueVisibilityLimitsItsReach() {
        myFixture.addFileToProject("shop/ShopSteps.groovy", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Glue
                import io.github.pickleflow.glue.annotation.api.Given

                @Glue(visibility = Glue.Visibility.PACKAGE)
                class ShopSteps {
                    @Given('a shop')
                    void shop() {}
                }
                """);
        PsiFile inShop = shopFeature();
        PsiFile elsewhere = otherFeature();

        assertEquals("PACKAGE glue reaches its package's features", List.of("a shop"), patterns(glueOf(inShop)));
        assertEquals("PACKAGE glue reaches no other package's features", List.of(), patterns(glueOf(elsewhere)));
        assertEquals("and the editor says why", GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                unavailability(elsewhere, "a shop").kind());
    }

    public void testKotlinAndGroovyGlueTakeTheJavaPackageInfoOfTheirPackage() {
        addPackageInfo("shop", "PACKAGE");
        addKotlinShopSteps("shop/KotlinShopSteps.kt", "shop", "", "a Kotlin shop");
        addGroovyShopSteps("shop/GroovyShopSteps.groovy", "shop", "", "a Groovy shop");
        PsiFile inShop = shopFeature();
        PsiFile elsewhere = otherFeature();

        assertEquals(List.of("a Groovy shop", "a Kotlin shop"), patterns(glueOf(inShop)));
        assertEquals(List.of(), patterns(glueOf(elsewhere)));
        assertEquals(List.of("a Groovy shop", "a Kotlin shop"), unavailablePatterns(elsewhere));
    }

    public void testKotlinAndGroovyGluesOwnGlueOverridesItsPackageInfo() {
        addPackageInfo("shop", "PACKAGE");
        addKotlinShopSteps("shop/KotlinShopSteps.kt", "shop", "@Glue(visibility = Glue.Visibility.LIBRARY)",
                "a Kotlin shop");
        // with no visibility written, @Glue still says PROJECT, its default, over the package's PACKAGE
        addGroovyShopSteps("shop/GroovyShopSteps.groovy", "shop", "@Glue", "a Groovy shop");
        PsiFile elsewhere = otherFeature();

        assertEquals(List.of("a Groovy shop", "a Kotlin shop"), patterns(glueOf(elsewhere)));
        assertEquals(List.of(), unavailablePatterns(elsewhere));
    }

    public void testKotlinNestedClassGlueOverridesItsEnclosingClass() {
        myFixture.addFileToProject("shop/Counters.kt", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                @Glue(visibility = Glue.Visibility.PACKAGE)
                class Counters {
                    @Given("an outer counter")
                    fun outer() {}

                    class Inherited {
                        @Given("an inherited counter")
                        fun inherited() {}
                    }

                    @Glue(visibility = Glue.Visibility.PROJECT)
                    class Widened {
                        @Given("a widened counter")
                        fun widened() {}
                    }
                }
                """);
        PsiFile inShop = shopFeature();
        PsiFile elsewhere = otherFeature();

        assertEquals(List.of("a widened counter", "an inherited counter", "an outer counter"),
                patterns(glueOf(inShop)));
        assertEquals("a nested class without @Glue takes its enclosing class's", List.of("a widened counter"),
                patterns(glueOf(elsewhere)));
        assertEquals(List.of("an inherited counter", "an outer counter"), unavailablePatterns(elsewhere));
    }

    public void testKotlinObjectGlueVisibilityLimitsItsReach() {
        myFixture.addFileToProject("shop/Doors.kt", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                @Glue(visibility = Glue.Visibility.PACKAGE)
                object Doors {
                    @Given("the doors are open")
                    fun open() {}
                }
                """);

        assertEquals(List.of("the doors are open"), patterns(glueOf(shopFeature())));
        assertEquals(List.of("the doors are open"), unavailablePatterns(otherFeature()));
    }

    public void testVisibilityIsReadThroughAnImportedConstantInKotlinAndGroovy() {
        myFixture.addFileToProject("shop/KotlinShopSteps.kt", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue
                import io.github.pickleflow.glue.annotation.api.Glue.Visibility.PACKAGE

                @Glue(visibility = PACKAGE)
                class KotlinShopSteps {
                    @Given("a Kotlin shop")
                    fun shop() {}
                }
                """);
        myFixture.addFileToProject("shop/GroovyShopSteps.groovy", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue
                import static io.github.pickleflow.glue.annotation.api.Glue.Visibility.PACKAGE

                @Glue(visibility = PACKAGE)
                class GroovyShopSteps {
                    @Given('a Groovy shop')
                    void shop() {}
                }
                """);

        assertEquals(List.of("a Groovy shop", "a Kotlin shop"), patterns(glueOf(shopFeature())));
        assertEquals(List.of("a Groovy shop", "a Kotlin shop"), unavailablePatterns(otherFeature()));
    }

    public void testGroovyGlueTakesItsOwnPackagesGlueNotItsDirectorys() {
        // Groovy, as Kotlin, lets a file's package differ from its directory
        addPackageInfo("steps", "PACKAGE");
        addGroovyShopSteps("steps/GroovyShopSteps.groovy", "shop", "", "a Groovy shop");
        PsiFile elsewhere = otherFeature();

        assertEquals("glue of package shop, which has no @Glue, is PROJECT glue", List.of("a Groovy shop"),
                patterns(glueOf(elsewhere)));

        addPackageInfo("shop", "PACKAGE");
        assertEquals("package shop's package-info, in another directory, is its", List.of("a Groovy shop"),
                patterns(glueOf(shopFeature())));
        assertEquals(List.of(), patterns(glueOf(elsewhere)));
    }

    public void testPackageGlueReachesTheFeaturesOfItsPackageNotOfItsFilesDirectory() {
        addKotlinShopSteps("steps/KotlinShopSteps.kt", "shop", "@Glue(visibility = Glue.Visibility.PACKAGE)",
                "a Kotlin shop");
        addGroovyShopSteps("steps/GroovyShopSteps.groovy", "shop", "@Glue(visibility = Glue.Visibility.PACKAGE)",
                "a Groovy shop");
        PsiFile besideTheGlue = myFixture.addFileToProject("steps/steps.feature", """
                Feature: Steps
                  Scenario: Open
                    Given a Kotlin shop
                    Given a Groovy shop
                """);

        assertEquals(List.of("a Groovy shop", "a Kotlin shop"), patterns(glueOf(shopFeature())));
        assertEquals(List.of(), patterns(glueOf(besideTheGlue)));
        assertTrue(unavailability(besideTheGlue, "a Kotlin shop").reason()
                .contains("is PACKAGE glue in package shop, which reaches only the features of that package, "
                        + "not those of package steps"));
    }

    public void testOutOfReachGlueIsExplainedAlikeInEveryLanguage() {
        addKotlinShopSteps("shop/KotlinShopSteps.kt", "shop", "@Glue(visibility = Glue.Visibility.PACKAGE)",
                "a Kotlin shop");
        addGroovyShopSteps("shop/GroovyShopSteps.groovy", "shop", "@Glue(visibility = Glue.Visibility.PACKAGE)",
                "a Groovy shop");
        myFixture.addClass("""
                package shop;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class JavaShopSteps {
                    @Given("a Java shop")
                    public void shop() {}
                }
                """);
        PsiFile elsewhere = otherFeature();

        String why = " is PACKAGE glue in package shop, which reaches only the features of that package, "
                + "not those of package other";
        assertEquals("KotlinShopSteps.shop" + why, unavailability(elsewhere, "a Kotlin shop").reason());
        assertEquals("GroovyShopSteps.shop" + why, unavailability(elsewhere, "a Groovy shop").reason());
        assertEquals("JavaShopSteps.shop" + why, unavailability(elsewhere, "a Java shop").reason());

        // and each is offered the edit widening it, written in its own language
        assertEquals(List.of("Set @Glue(visibility = PROJECT) on KotlinShopSteps"),
                availableFixes(elsewhere, "a Kotlin shop"));
        assertEquals(List.of("Set @Glue(visibility = PROJECT) on GroovyShopSteps"),
                availableFixes(elsewhere, "a Groovy shop"));
        assertEquals(List.of("Set @Glue(visibility = PROJECT) on JavaShopSteps"),
                availableFixes(elsewhere, "a Java shop"));
    }

    // ---- the visibility fix, written in the glue's language ----

    public void testVisibilityFixAddsGlueToAKotlinClassWithItsImport() {
        addPackageInfo("shop", "PACKAGE");
        myFixture.addFileToProject("shop/KotlinShopSteps.kt", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given

                class KotlinShopSteps {
                    @Given("a Kotlin shop")
                    fun shop() {}
                }
                """);
        PsiFile elsewhere = otherFeature();

        applyFix(elsewhere, "a Kotlin shop");

        String text = text("shop/KotlinShopSteps.kt");
        assertTrue(text, text.contains("import io.github.pickleflow.glue.annotation.api.Glue\n"));
        assertTrue(text, text.contains("@Glue(visibility = Glue.Visibility.PROJECT)\nclass KotlinShopSteps"));
        assertEquals("the glue now reaches the feature", List.of("a Kotlin shop"), patterns(glueOf(elsewhere)));
    }

    public void testVisibilityFixChangesTheVisibilityAKotlinGlueNames() {
        addKotlinShopSteps("shop/KotlinShopSteps.kt", "shop", "@Glue(visibility = Glue.Visibility.PACKAGE)",
                "a Kotlin shop");
        PsiFile elsewhere = otherFeature();

        applyFix(elsewhere, "a Kotlin shop");

        String text = text("shop/KotlinShopSteps.kt");
        assertTrue(text, text.contains("@Glue(visibility = Glue.Visibility.PROJECT)\nclass KotlinShopSteps"));
        assertFalse(text, text.contains("PACKAGE"));
        assertEquals(List.of("a Kotlin shop"), patterns(glueOf(elsewhere)));
    }

    public void testVisibilityFixChangesAKotlinGluesPositionalVisibility() {
        addKotlinShopSteps("shop/KotlinShopSteps.kt", "shop", "@Glue(Glue.Visibility.PACKAGE)", "a Kotlin shop");
        PsiFile elsewhere = otherFeature();
        assertEquals("a positional argument is the visibility too", List.of("a Kotlin shop"),
                unavailablePatterns(elsewhere));

        applyFix(elsewhere, "a Kotlin shop");

        String text = text("shop/KotlinShopSteps.kt");
        assertTrue(text, text.contains("@Glue(Glue.Visibility.PROJECT)\nclass KotlinShopSteps"));
        assertEquals(List.of("a Kotlin shop"), patterns(glueOf(elsewhere)));
    }

    public void testVisibilityFixAddsGlueToAGroovyClass() {
        addPackageInfo("shop", "PACKAGE");
        myFixture.addFileToProject("shop/GroovyShopSteps.groovy", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given

                class GroovyShopSteps {
                    @Given('a Groovy shop')
                    void shop() {}
                }
                """);
        PsiFile elsewhere = otherFeature();

        applyFix(elsewhere, "a Groovy shop");

        String text = text("shop/GroovyShopSteps.groovy");
        assertTrue(text, text.contains("import io.github.pickleflow.glue.annotation.api.Glue\n"));
        assertTrue(text, text.contains("@Glue(visibility = Glue.Visibility.PROJECT)\nclass GroovyShopSteps"));
        assertEquals("the glue now reaches the feature", List.of("a Groovy shop"), patterns(glueOf(elsewhere)));
    }

    public void testVisibilityFixChangesTheVisibilityAGroovyGlueNames() {
        addGroovyShopSteps("shop/GroovyShopSteps.groovy", "shop", "@Glue(visibility = Glue.Visibility.PACKAGE)",
                "a Groovy shop");
        PsiFile elsewhere = otherFeature();

        applyFix(elsewhere, "a Groovy shop");

        String text = text("shop/GroovyShopSteps.groovy");
        assertTrue(text, text.contains("@Glue(visibility = Glue.Visibility.PROJECT)\nclass GroovyShopSteps"));
        assertEquals(List.of("a Groovy shop"), patterns(glueOf(elsewhere)));
    }

    public void testVisibilityFixReplacesAnImportedConstantInGroovy() {
        myFixture.addFileToProject("shop/GroovyShopSteps.groovy", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue
                import static io.github.pickleflow.glue.annotation.api.Glue.Visibility.PACKAGE

                @Glue(visibility = PACKAGE)
                class GroovyShopSteps {
                    @Given('a Groovy shop')
                    void shop() {}
                }
                """);
        PsiFile elsewhere = otherFeature();

        applyFix(elsewhere, "a Groovy shop");

        assertTrue(text("shop/GroovyShopSteps.groovy").contains("@Glue(visibility = Glue.Visibility.PROJECT)"));
        assertEquals(List.of("a Groovy shop"), patterns(glueOf(elsewhere)));
    }

    public void testVisibilityFixWidensAKotlinConverterServingAJavaStep() {
        myFixture.addFileToProject("ledger/LedgerTypes.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Glue
                import io.github.pickleflow.glue.annotation.api.ParameterType

                @Glue(visibility = Glue.Visibility.PACKAGE)
                class LedgerTypes {
                    @ParameterType(value = "{amount}", regexps = ["\\\\d+"])
                    fun amount(raw: String): Int = raw.toInt()
                }
                """);
        myFixture.addClass("""
                package ledger;
                import io.github.pickleflow.glue.annotation.api.*;
                public class LedgerSteps {
                    @Given("I book {amount}")
                    public void book(Integer amount) {}
                }
                """);
        PsiFile ledger = myFixture.addFileToProject("ledger/ledger.feature", """
                Feature: Ledger
                  Scenario: Book
                    Given I book 5
                """);
        assertEquals(GherkinGlueUnavailability.Kind.BROKEN, unavailability(ledger, "I book {amount}").kind());

        applyFix(ledger, "I book {amount}");

        assertTrue(text("ledger/LedgerTypes.kt").contains("@Glue(visibility = Glue.Visibility.PROJECT)"));
        assertEquals("the step is served", List.of("I book {amount}"), patterns(glueOf(ledger)));
    }

    // ---- the @Step fix, written in the glue's language ----

    public void testKotlinStepUnderAnotherKeywordIsFixedToMatchAnyKeyword() {
        PsiFile glue = myFixture.addFileToProject("demo/CartSteps.kt", """
                package demo

                import io.github.pickleflow.gherkin.model.step.StepType
                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Step

                class CartSteps {
                    @Given(value = "an empty cart", description = "Clears the cart")
                    fun anEmptyCart() {}

                    @Step(value = "the cart is shown", kind = StepType.Kind.WHEN)
                    fun shown() {}
                }
                """);

        fixEveryKeywordMismatch();

        String fixed = glue.getText();
        assertTrue(fixed, fixed.contains("@Step(value = \"an empty cart\", description = \"Clears the cart\")"));
        assertTrue(fixed, fixed.contains("@Step(value = \"the cart is shown\")"));
        assertFalse("the imports no longer used are gone: " + fixed,
                fixed.contains("import io.github.pickleflow.glue.annotation.api.Given"));
        assertFalse(fixed, fixed.contains("import io.github.pickleflow.gherkin.model.step.StepType"));
        assertTrue("no warning once both match any keyword", myFixture.doHighlighting(HighlightSeverity.WARNING)
                .stream().noneMatch(info -> info.getDescription() != null
                        && info.getDescription().contains("but is used as")));
    }

    public void testGroovyStepUnderAnotherKeywordIsFixedImportingStep() {
        PsiFile glue = myFixture.addFileToProject("demo/CartSteps.groovy", """
                package demo

                import io.github.pickleflow.gherkin.model.step.StepType
                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Step

                class CartSteps {
                    @Given('an empty cart')
                    void anEmptyCart() {}

                    @Given('a full cart')
                    void aFullCart() {}

                    @Step(value = 'the cart is shown', kind = StepType.Kind.WHEN)
                    void shown() {}
                }
                """);

        fixEveryKeywordMismatch();

        String fixed = glue.getText();
        assertTrue(fixed, fixed.contains("@Step('an empty cart')"));
        assertTrue(fixed, fixed.contains("@Step(value = 'the cart is shown')"));
        assertTrue("@Given is still used, and still imported: " + fixed,
                fixed.contains("@Given('a full cart')")
                        && fixed.contains("import io.github.pickleflow.glue.annotation.api.Given"));
    }

    public void testAStepFixKeepsAQualifiedAnnotationQualified() {
        PsiFile glue = myFixture.addFileToProject("demo/CartSteps.kt", """
                package demo

                class CartSteps {
                    @io.github.pickleflow.glue.annotation.api.Given("an empty cart")
                    fun anEmptyCart() {}
                }
                """);

        fixEveryKeywordMismatch();

        String fixed = glue.getText();
        assertTrue(fixed, fixed.contains("@io.github.pickleflow.glue.annotation.api.Step(\"an empty cart\")"));
        assertFalse("nothing to import: " + fixed, fixed.contains("import "));
    }

    /** Opens a feature using the cart steps under Then, and applies each fix making a definition match it. */
    private void fixEveryKeywordMismatch() {
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Reuse
                    Then an empty cart
                    And the cart is shown
                """);
        for (String step : List.of("an empty cart", "the cart is shown")) {
            List<HighlightInfo> mismatches = myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                    .filter(info -> info.getDescription() != null && info.getDescription().contains("'" + step + "'")
                            && info.getDescription().contains("but is used as"))
                    .toList();
            if (mismatches.isEmpty()) {
                continue;
            }
            myFixture.getEditor().getCaretModel().moveToOffset(mismatches.getFirst().getStartOffset());
            List<IntentionAction> fixes = myFixture.getAvailableIntentions().stream()
                    .filter(action -> action.getText().endsWith("to match steps under any keyword"))
                    .toList();
            assertEquals("the fix for '" + step + "'", 1, fixes.size());
            myFixture.launchAction(fixes.getFirst());
        }
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
    }

    // ---- step creation, written in the glue's language ----

    public void testAStepIsCreatedInAnExistingKotlinGlueClassWithItsImports() {
        PsiFile glue = myFixture.addFileToProject("pkgA/CartSteps.kt", """
                package pkgA

                import io.github.pickleflow.glue.annotation.api.Given

                class CartSteps {
                    @Given("an empty cart")
                    fun anEmptyCart() {}
                }
                """);
        PsiFile feature = myFixture.addFileToProject("pkgA/cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given an empty cart
                    When I add 3 items weighing 2.5 kg:
                      | name  |
                      | apple |
                """);
        List<JavaStepTarget> targets = JavaStepTargets.of(feature);
        assertEquals(List.of("pkgA.CartSteps"), describeTargets(targets));

        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "I add"),
                targets.getFirst());

        assertNotNull(created);
        String text = glue.getText();
        assertTrue(text, text.contains("@When(\"I add {int} items weighing {double} kg:\")\n    fun "
                + created.getName() + "(arg1: Int, arg2: Double, dataTable: DataTable) {"));
        assertTrue(text, text.contains("throw UnsupportedOperationException("));
        assertTrue(text, text.contains("import io.github.pickleflow.glue.annotation.api.When\n"));
        assertTrue(text, text.contains("import io.github.pickleflow.gherkin.model.DataTable\n"));
        assertEquals("the body is where the step is written", '{',
                created.getNavigationElement().getContainingFile().getText()
                        .charAt(JavaStepCreator.bodyOffset(created) - 1));
        assertResolvesInto(feature, "I add", "CartSteps.kt");
    }

    public void testAStepIsCreatedInAnExistingGroovyGlueClassAsPending() {
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public class PendingException extends RuntimeException {}
                """);
        PsiFile glue = myFixture.addFileToProject("pkgA/CartSteps.groovy", """
                package pkgA

                import io.github.pickleflow.glue.annotation.api.Given

                class CartSteps {
                    @Given('an empty cart')
                    void anEmptyCart() {}
                }
                """);
        PsiFile feature = myFixture.addFileToProject("pkgA/cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                    Then the customer's total is "zero"
                """);

        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "the customer"),
                JavaStepTargets.of(feature).getFirst());

        assertNotNull(created);
        String text = glue.getText();
        assertTrue(text, text.contains("@Then('the customer\\'s total is {string}')\n    void "
                + created.getName() + "(String arg1) {"));
        assertTrue(text, text.contains("throw new PendingException()"));
        assertTrue(text, text.contains("import io.github.pickleflow.platform.api.PendingException\n"));
        assertResolvesInto(feature, "the customer", "CartSteps.groovy");
    }

    public void testANewGlueClassIsWrittenInTheLanguageOfTheModulesGlue() {
        myFixture.addFileToProject("shared/SharedSteps.kt", """
                package shared

                import io.github.pickleflow.glue.annotation.api.Given

                class SharedSteps {
                    @Given("a shop")
                    fun shop() {}
                }
                """);
        PsiFile feature = myFixture.addFileToProject("payments/pay.feature", """
                Feature: Pay
                  Scenario: Card
                    When the customer pays 42
                """);
        List<JavaStepTarget> targets = JavaStepTargets.of(feature);
        assertEquals(List.of("shared.SharedSteps", "payments.PaySteps (new)"), describeTargets(targets));
        assertEquals(GlueSourceText.Language.KOTLIN, ((JavaStepTarget.NewClass) targets.get(1)).language());

        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "pays"),
                targets.get(1));

        assertNotNull(created);
        PsiFile glue = created.getNavigationElement().getContainingFile();
        assertEquals("PaySteps.kt", glue.getName());
        String text = glue.getText();
        assertTrue(text, text.startsWith("package payments\n\nimport io.github.pickleflow.glue.annotation.api.When\n"));
        assertTrue(text, text.contains("class PaySteps {"));
        assertTrue(text, text.contains("@When(\"the customer pays {int}\")"));
    }

    public void testAStepIsAddedToAKotlinClassWithoutABody() {
        myFixture.addFileToProject("shared/SharedSteps.kt", """
                package shared

                import io.github.pickleflow.glue.annotation.api.Given

                class SharedSteps {
                    @Given("a shop")
                    fun shop() {}
                }
                """);
        PsiFile glue = myFixture.addFileToProject("pkgA/CartSteps.kt", """
                package pkgA

                class CartSteps
                """);
        PsiFile feature = myFixture.addFileToProject("pkgA/cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                """);
        List<JavaStepTarget> targets = JavaStepTargets.of(feature);
        assertEquals(List.of("shared.SharedSteps", "pkgA.CartSteps (new)"), describeTargets(targets));

        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "an empty"),
                targets.get(1));

        assertNotNull(created);
        String text = glue.getText();
        assertTrue(text, text.contains("class CartSteps {\n    @Given(\"an empty cart\")\n    fun anEmptyCart() {"));
        assertResolvesInto(feature, "an empty", "CartSteps.kt");
    }

    private StepSnippets.Skeleton skeleton(PsiFile feature, String stepTextPart) {
        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature);
        return analysis.language()
                .stepSnippetAt(analysis.tree(), feature.getText().indexOf(stepTextPart))
                .orElseThrow();
    }

    /** Such as {@code pkgA.CartSteps}, or {@code pkgA.CartSteps (new)} for a class to create. */
    private static List<String> describeTargets(List<JavaStepTarget> targets) {
        return targets.stream()
                .map(target -> (target.packageName().isEmpty() ? "" : target.packageName() + ".")
                        + target.className()
                        + (target instanceof JavaStepTarget.NewClass ? " (new)" : ""))
                .toList();
    }

    // ---- making glue the run cannot call public ----

    public void testAPrivateJavaGlueMethodIsMadePublic() {
        makePublic("CartSteps.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.Given;
                public class CartSteps {
                    @Given("an empty cart")
                    private void hidden() {}
                }
                """, "hidden", "Make hidden public");

        assertTrue(myFixture.getFile().getText(), myFixture.getFile().getText().contains("public void hidden() {}"));
    }

    public void testAPrivateKotlinGlueFunctionIsMadePublic() {
        makePublic("CartSteps.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Given

                class CartSteps {
                    @Given("a private cart")
                    private fun hidden() {}
                }
                """, "hidden", "Make hidden public");

        String text = myFixture.getFile().getText();
        assertTrue("Kotlin is public by default, and private in the pattern stays: " + text,
                text.contains("@Given(\"a private cart\")\n    fun hidden() {}"));
    }

    public void testAPrivateGroovyGlueMethodIsMadePublic() {
        makePublic("CartSteps.groovy", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Given

                class CartSteps {
                    @Given('an empty cart')
                    private void hidden() {}
                }
                """, "hidden", "Make hidden public");

        assertTrue(myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("@Given('an empty cart')\n    void hidden() {}"));
    }

    public void testThePrivateClassKeepingKotlinGluePrivateIsMadePublic() {
        makePublic("CartSteps.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Given

                class CartSteps {
                    private class Inner {
                        @Given("an empty cart")
                        fun hidden() {}
                    }
                }
                """, "hidden", "Make Inner public");

        assertTrue(myFixture.getFile().getText(), myFixture.getFile().getText().contains("    class Inner {"));
    }

    public void testThePrivateClassKeepingJavaGluePrivateIsMadePublic() {
        makePublic("CartSteps.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.Given;
                public class CartSteps {
                    private static class Inner {
                        @Given("an empty cart")
                        public void hidden() {}
                    }
                }
                """, "hidden", "Make Inner public");

        assertTrue(myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("public static class Inner {"));
    }

    public void testNoPublicFixWhereBeingPrivateIsNotWhatKeepsGlueUncallable() {
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.Given;
                public abstract class CartSteps {
                    @Given("an empty cart")
                    public void hidden() {}
                }
                """);
        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue(errors.toString(), errors.stream().anyMatch(info -> "hidden".equals(info.getText())));

        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("hidden"));
        assertTrue(myFixture.getAvailableIntentions().stream()
                .noneMatch(action -> action.getText().startsWith("Make ") && action.getText().endsWith(" public")));
    }

    /** Opens glue the run cannot call, applies {@code fix} at {@code method}, and checks the error is gone. */
    private void makePublic(String fileName, String glue, String method, String fix) {
        myFixture.configureByText(fileName, glue);
        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue("the glue cannot be called: " + errors, errors.stream().anyMatch(info ->
                method.equals(info.getText()) && info.getDescription().contains("cannot be private")));

        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf(method + "("));
        myFixture.launchAction(myFixture.findSingleIntention(fix));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

        assertTrue("callable once public", myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .noneMatch(info -> info.getDescription() != null
                        && info.getDescription().contains("cannot be private")));
    }

    // ---- an @Around scope no node opens ----

    public void testAJavaAroundScopeNoNodeOpensIsChangedToAKnownScope() {
        changeScope("Hooks.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.Around;
                import io.github.pickleflow.platform.api.Execution;
                public class Hooks {
                    @Around(scope = "scenaro")
                    public void wrap(Execution execution) throws Throwable { execution.proceed(); }
                }
                """, "\"scenaro\"", "scenario");

        assertTrue(myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("@Around(scope = \"scenario\")"));
    }

    public void testAKotlinAroundScopeNoNodeOpensIsChangedToAKnownScope() {
        changeScope("Hooks.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Around
                import io.github.pickleflow.platform.api.Execution

                class Hooks {
                    @Around(scope = "Feature", order = 1)
                    fun wrap(execution: Execution) { execution.proceed() }
                }
                """, "\"Feature\"", "feature");

        assertTrue(myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("@Around(scope = \"feature\", order = 1)"));
    }

    public void testAGroovyAroundScopeNoNodeOpensIsChangedToAKnownScope() {
        changeScope("Hooks.groovy", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Around
                import io.github.pickleflow.platform.api.Execution

                class Hooks {
                    @Around(scope = 'stepp')
                    void wrap(Execution execution) { execution.proceed() }
                }
                """, "'stepp'", "step");

        assertTrue(myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("@Around(scope = 'step')"));
    }

    public void testNoScopeFixWhereAComposedAnnotationNamesTheScope() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.Around;
                import java.lang.annotation.*;
                @Around(scope = "suite")
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface AroundSuite {}
                """);
        myFixture.configureByText("Hooks.java", """
                package demo;
                import io.github.pickleflow.platform.api.Execution;
                public class Hooks {
                    @AroundSuite
                    public void wrap(Execution execution) throws Throwable { execution.proceed(); }
                }
                """);

        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue("shown on the method, the scope being written elsewhere: " + errors, errors.stream()
                .anyMatch(info -> "wrap".equals(info.getText()) && info.getDescription().contains("'suite'")));
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("wrap"));
        assertTrue(myFixture.getAvailableIntentions().stream()
                .noneMatch(action -> action.getText().startsWith("Change the scope to")));
    }

    /**
     * Opens a hook naming an unknown scope written as {@code literal}, checks the error is on it with a fix for each
     * known scope, {@code scope} the closest, applies that one and checks the error is gone.
     */
    private void changeScope(String fileName, String hooks, String literal, String scope) {
        myFixture.configureByText(fileName, hooks);
        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue("on the scope: " + errors, errors.stream().anyMatch(info ->
                literal.equals(info.getText()) && info.getDescription().contains("no node opens the scope")));

        int at = myFixture.getFile().getText().indexOf(literal);
        PsiElement written = myFixture.getFile().findElementAt(at + 1);
        while (written != null && !written.getText().equals(literal)) {
            written = written.getParent();
        }
        assertNotNull(written);
        assertEquals("the closest scope first", "Change the scope to '" + scope + "'",
                HookScopeFix.all(written, literal.substring(1, literal.length() - 1)).getFirst().getText());

        myFixture.getEditor().getCaretModel().moveToOffset(at + 1);
        assertEquals(Set.of("run", "feature", "rule", "scenario", "step"), myFixture.getAvailableIntentions().stream()
                .map(IntentionAction::getText)
                .filter(text -> text.startsWith("Change the scope to '"))
                .map(text -> text.substring("Change the scope to '".length(), text.length() - 1))
                .collect(Collectors.toSet()));
        myFixture.launchAction(myFixture.findSingleIntention("Change the scope to '" + scope + "'"));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

        assertTrue("no unknown scope once changed", myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .noneMatch(info -> info.getDescription() != null
                        && info.getDescription().contains("no node opens the scope")));
    }

    public void testKotlinGlueIsReadAfreshOnceAnEditRemakesItsJavaView() {
        myFixture.configureByText("CartSteps.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Where

                class CartSteps {
                    @Given("an empty cart") @Where("@db")
                    fun anEmptyCart() {}
                }
                """);
        myFixture.doHighlighting();

        // the function's Java view is made anew; what was cached of the former is read again of the new one
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            var document = myFixture.getEditor().getDocument();
            int at = document.getText().indexOf(" @Where(\"@db\")");
            document.deleteString(at, at + " @Where(\"@db\")".length());
            PsiDocumentManager.getInstance(getProject()).commitDocument(document);
        });

        myFixture.doHighlighting();
        assertTrue(myFixture.getFile().getText().contains("@Given(\"an empty cart\")\n"));
    }

    // ---- annotations that do nothing where they are ----

    public void testAWhereOnAJavaRunAroundIsRemovedWithItsImport() {
        removeAnnotation("Hooks.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.Around;
                import io.github.pickleflow.glue.annotation.api.Where;
                import io.github.pickleflow.platform.api.Execution;
                public class Hooks {
                    @Around(scope = "run")
                    @Where("@db")
                    public void wrap(Execution execution) throws Throwable { execution.proceed(); }
                }
                """, "@Where(\"@db\")", "Where", "does not apply to it");

        String text = myFixture.getFile().getText();
        assertTrue(text, text.contains("    @Around(scope = \"run\")\n    public void wrap("));
        assertFalse(text, text.contains("import io.github.pickleflow.glue.annotation.api.Where;"));
    }

    public void testAWhereOnAKotlinRunAroundSharingItsLineIsRemoved() {
        removeAnnotation("Hooks.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Around
                import io.github.pickleflow.glue.annotation.api.Where
                import io.github.pickleflow.platform.api.Execution

                class Hooks {
                    @Around(scope = "run") @Where("@db")
                    fun wrap(execution: Execution) { execution.proceed() }
                }
                """, "@Where(\"@db\")", "Where", "does not apply to it");

        String text = myFixture.getFile().getText();
        assertTrue(text, text.contains("    @Around(scope = \"run\") \n    fun wrap(")
                || text.contains("    @Around(scope = \"run\")\n    fun wrap("));
        assertFalse(text, text.contains("import io.github.pickleflow.glue.annotation.api.Where"));
    }

    public void testAFrameworkAnnotationOnGroovyGlueItDoesNotMakeIsRemoved() {
        addShopContext();
        removeAnnotation("AuditSteps.groovy", """
                package shop

                import io.github.pickleflow.glue.annotation.api.Then

                class AuditSteps {
                    @Lookup
                    Object auditor() { null }

                    @Then('it is audited')
                    void audited() {}
                }
                """, "@Lookup", "Lookup", "works only on objects the framework makes");

        String text = myFixture.getFile().getText();
        assertTrue(text, text.contains("class AuditSteps {\n    Object auditor() { null }"));
    }

    public void testAnAnnotationTheContextReadsOnlyOnItsClassIsRemovedFromAJavaField() {
        addShopContext();
        removeAnnotation("AuditSteps.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.Then;
                import shop.Mock;
                public class AuditSteps {
                    @Mock
                    Object ledger;

                    @Then("it is audited")
                    public void audited() {}
                }
                """, "@Mock", "Mock", "belongs only on OrderSteps (ShopContext)");

        String text = myFixture.getFile().getText();
        assertTrue(text, text.contains("public class AuditSteps {\n    Object ledger;"));
        assertFalse(text, text.contains("import shop.Mock;"));
    }

    /**
     * A context made with the class {@code OrderSteps}, which alone may carry {@code @Mock}, of a framework making no
     * glue, which alone may carry {@code @Lookup}.
     */
    private void addShopContext() {
        PickleFlowApiStubs.addConfigurers(myFixture);
        myFixture.addClass("""
                package shop;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.FIELD, ElementType.METHOD})
                public @interface Mock {}
                """);
        myFixture.addClass("""
                package shop;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface Lookup {}
                """);
        myFixture.addClass("""
                package shop;
                public final class ShopContext implements io.github.pickleflow.platform.api.Configurer {
                    public ShopContext(Class<?> described) {}
                }
                """);
        myFixture.addClass("""
                package shop;
                import io.github.pickleflow.glue.annotation.api.Given;
                import io.github.pickleflow.platform.api.ConfiguredBy;
                @ConfiguredBy(value = ShopContext.class, exclusive = "shop.Mock", unsupported = "shop.Lookup")
                public class OrderSteps {
                    @Given("an order")
                    public void order() {}
                }
                """);
    }

    /**
     * Opens glue with {@code written}, an annotation doing nothing there, checks the error is on it, applies the fix
     * removing it and checks the error is gone.
     */
    private void removeAnnotation(String fileName, String glue, String written, String name, String error) {
        PsiFile file = myFixture.configureByText(fileName, glue);
        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue("on the annotation: " + errors, errors.stream().anyMatch(info ->
                written.equals(info.getText()) && info.getDescription().contains(error)));

        myFixture.getEditor().getCaretModel().moveToOffset(file.getText().indexOf(written) + 1);
        myFixture.launchAction(myFixture.findSingleIntention("Remove @" + name));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

        assertFalse(myFixture.getFile().getText(), myFixture.getFile().getText().contains(written));
        assertTrue("nothing wrong once removed", myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .noneMatch(info -> info.getDescription() != null && info.getDescription().contains(error)));
    }

    /** Applies the one fix offered for an unavailable step. */
    private void applyFix(PsiFile feature, String pattern) {
        List<IntentionAction> fixes = unavailability(feature, pattern).fixes().stream()
                .filter(fix -> fix.isAvailable(getProject(), null, feature))
                .toList();
        assertEquals("fixes for '" + pattern + "'", 1, fixes.size());
        fixes.getFirst().invoke(getProject(), null, feature);
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
    }

    /** The text of a file of the project, as it is now. */
    private String text(String path) {
        VirtualFile file = myFixture.findFileInTempDir(path);
        assertNotNull(path, file);
        PsiFile psi = getPsiManager().findFile(file);
        assertNotNull(path, psi);
        return psi.getText();
    }

    public void testJavaPackageConverterCannotServeAGroovyStepOfAnotherPackage() {
        addPackageInfo("types", "PACKAGE");
        myFixture.addFileToProject("types/LedgerTypes.java", """
                package types;
                import io.github.pickleflow.glue.annotation.api.ParameterType;
                public class LedgerTypes {
                    @ParameterType(value = "{amount}", regexps = "\\\\d+")
                    public Integer amount(String raw) { return Integer.valueOf(raw); }
                }
                """);
        myFixture.addFileToProject("ledger/LedgerSteps.groovy", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given

                class LedgerSteps {
                    @Given('I book {amount}')
                    void book(Integer amount) {}
                }
                """);
        PsiFile ledger = myFixture.addFileToProject("ledger/ledger.feature", """
                Feature: Ledger
                  Scenario: Book
                    Given I book 5
                """);

        assertEquals("the step reaches the feature, but cannot be built", GherkinGlueUnavailability.Kind.BROKEN,
                unavailability(ledger, "I book {amount}").kind());
        assertTrue(unavailability(ledger, "I book {amount}").reason(),
                unavailability(ledger, "I book {amount}").reason().contains("LedgerTypes.amount"));
    }

    public void testGroovyPackageGlueWithoutFeaturesIsWarned() {
        shopFeature();
        PsiFile steps = myFixture.addFileToProject("ledger/LedgerSteps.groovy", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                @Glue(visibility = Glue.Visibility.PACKAGE)
                class LedgerSteps {
                    @Given('the ledger is open')
                    void open() {}
                }
                """);
        myFixture.configureFromExistingVirtualFile(steps.getVirtualFile());

        assertTrue(myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                .anyMatch(info -> PickleFlowJavaBundle.message("glue.package.without.features", "ledger")
                        .equals(info.getDescription())));
    }

    private void addPackageInfo(String packageName, String visibility) {
        myFixture.addFileToProject(packageName + "/package-info.java", """
                @Glue(visibility = Glue.Visibility.%s)
                package %s;

                import io.github.pickleflow.glue.annotation.api.Glue;
                """.formatted(visibility, packageName));
    }

    /** A Kotlin glue class, its name the file's, declaring one step, with {@code glue} written on the class. */
    private void addKotlinShopSteps(String path, String packageName, String glue, String step) {
        String name = path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.'));
        myFixture.addFileToProject(path, """
                package %s

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                %s
                class %s {
                    @Given("%s")
                    fun shop() {}
                }
                """.formatted(packageName, glue, name, step));
    }

    /** A Groovy glue class, its name the file's, declaring one step, with {@code glue} written on the class. */
    private void addGroovyShopSteps(String path, String packageName, String glue, String step) {
        String name = path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.'));
        myFixture.addFileToProject(path, """
                package %s

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                %s
                class %s {
                    @Given('%s')
                    void shop() {}
                }
                """.formatted(packageName, glue, name, step));
    }

    /** A feature of package shop using every step the visibility tests declare. */
    private PsiFile shopFeature() {
        return myFixture.addFileToProject("shop/shop.feature", VISIBILITY_FEATURE.formatted("Shop"));
    }

    /** The same feature, in package other. */
    private PsiFile otherFeature() {
        return myFixture.addFileToProject("other/other.feature", VISIBILITY_FEATURE.formatted("Other"));
    }

    private static final String VISIBILITY_FEATURE = """
            Feature: %s
              Scenario: Open
                Given a Kotlin shop
                Given a Groovy shop
                Given a Java shop
                Given a shop
            """;

    private List<String> unavailablePatterns(PsiFile feature) {
        return glueOf(feature).unavailableSteps().stream()
                .map(GherkinUnavailableStep::stepType).map(StepType::pattern).sorted().toList();
    }

    private GherkinGlueUnavailability unavailability(PsiFile feature, String pattern) {
        return glueOf(feature).unavailableSteps().stream()
                .filter(step -> step.stepType().pattern().equals(pattern))
                .findFirst()
                .map(GherkinUnavailableStep::unavailability)
                .orElseThrow(() -> new AssertionError("'" + pattern + "' is available, or unknown, in "
                        + feature.getName()));
    }

    /** The texts of the fixes offered for an unavailable step, those that are available where the feature is. */
    private List<String> availableFixes(PsiFile feature, String pattern) {
        return unavailability(feature, pattern).fixes().stream()
                .filter(fix -> fix.isAvailable(getProject(), null, feature))
                .map(IntentionAction::getText)
                .toList();
    }

    // ---- Groovy ----

    public void testGroovyGlueIsGroovyCodeTheIdeKnows() {
        // the Groovy tests' precondition: the IDE reads the file as Groovy, its class and annotations resolve
        addGroovyWishlist();
        VirtualFile source = myFixture.findFileInTempDir("demo/WishlistSteps.groovy");
        assertNotNull(source);
        PsiFile file = getPsiManager().findFile(source);
        assertNotNull(file);
        assertEquals("Groovy", file.getLanguage().getID());
        PsiClass steps = JavaPsiFacade.getInstance(getProject())
                .findClass("demo.WishlistSteps", GlobalSearchScope.projectScope(getProject()));
        assertNotNull("the Groovy class is a PsiClass", steps);
        PsiMethod wishlist = steps.findMethodsByName("myWishlist", false)[0];
        assertNotNull("its @Given resolves", wishlist.getAnnotation("io.github.pickleflow.glue.annotation.api.Given"));
    }

    public void testGroovyClassStepsAreGlue() {
        addGroovyWishlist();
        GherkinGlueSnapshot glue = glueOf(wishlistFeature());

        assertEquals(List.of("I share it with:", "my wishlist is:", "price alerts are on",
                "{int} books are on my wishlist"), patterns(glue));
    }

    public void testGroovyClassStepsBindTheFeature() {
        addGroovyWishlist();
        PsiFile feature = wishlistFeature();

        assertNoProblems(feature);
        assertResolvesInto(feature, "my wishlist is", "WishlistSteps.groovy");
        assertResolvesInto(feature, "books are on my wishlist", "WishlistSteps.groovy");
    }

    public void testGroovyHooksAreGlue() {
        addGroovyWishlist();
        PsiFile feature = wishlistFeature();

        assertTrue("the Groovy around is a hook", hookLabels(feature).stream()
                .anyMatch(label -> label.contains("collectNotifications")));
    }

    // ---- the glue rules' problems, in the file they are about ----

    public void testKotlinGlueProblemsShowWhereTheyAre() {
        myFixture.configureByText("LedgerSteps.kt", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.ParameterType

                class LedgerSteps {
                    @Given("I book {int} and {int} entries")
                    fun book(count: Int) {}

                    @Given("a hidden ledger")
                    private fun hidden() {}

                    @Given("a ledger named {word}")
                    fun named(ledger: Thread) {}

                    @ParameterType(value = "{code}", regexps = ["[A-Z]+"], example = "lower")
                    fun code(raw: String): String = raw
                }
                """);

        List<String> errors = errors();
        assertContainsElements(errors,
                "\"I book {int} and {int} entries\": LedgerSteps.book: it takes 1 parameter, but \"I book {int} and "
                        + "{int} entries\" captures 2: it should take 2, or 3 with a table or DocString",
                "Thread: LedgerSteps.named: parameter 'ledger' is java.lang.Thread, which {word} cannot become without "
                        + "a @DefaultConverter",
                "\"lower\": LedgerSteps.code: the example 'lower' of parameter type {code} matches none of its "
                        + "regexps");
        assertTrue("a private function the build cannot call, on its name: " + errors, errors.stream()
                .anyMatch(error -> error.startsWith("hidden: LedgerSteps.hidden: ")));
    }

    public void testGroovyGlueProblemsShowWhereTheyAre() {
        myFixture.configureByText("TillSteps.groovy", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Given

                class TillSteps {
                    @Given("I ring up {int} and {int} items")
                    void ring(int count) {}

                    @Given("a till named {word}")
                    void named(Thread till) {}
                }
                """);

        assertContainsElements(errors(),
                "\"I ring up {int} and {int} items\": TillSteps.ring: it takes 1 parameter, but \"I ring up {int} and "
                        + "{int} items\" captures 2: it should take 2, or 3 with a table or DocString",
                "Thread: TillSteps.named: parameter 'till' is java.lang.Thread, which {word} cannot become without a "
                        + "@DefaultConverter");
    }

    public void testKotlinStepsShowConvertersThatCannotServeThemOnTheirPlaceholders() {
        myFixture.addFileToProject("ledger/package-info.java", """
                @Glue(visibility = Glue.Visibility.PACKAGE)
                package ledger;
                import io.github.pickleflow.glue.annotation.api.Glue;
                """);
        myFixture.addFileToProject("ledger/LedgerTypes.java", """
                package ledger;
                import io.github.pickleflow.glue.annotation.api.ParameterType;
                public class LedgerTypes {
                    @ParameterType(value = "{amount}", regexps = "\\\\d+")
                    public Integer amount(String raw) { return Integer.valueOf(raw); }
                }
                """);
        myFixture.addFileToProject("ledger/ledger.feature", """
                Feature: Ledger
                  Scenario: Book
                    Given I book 5
                """);
        PsiFile steps = myFixture.addFileToProject("ledger/LedgerSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                @Glue(visibility = Glue.Visibility.PROJECT)
                class LedgerSteps {
                    @Given("I book {amount}")
                    fun book(amount: Int) {}
                }
                """);
        myFixture.configureFromExistingVirtualFile(steps.getVirtualFile());

        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue("on the placeholder, with the edit widening the converter: " + errors, errors.stream()
                .anyMatch(error -> "{amount}".equals(error.getText())
                        && error.getDescription().equals("{amount} is converted by LedgerTypes.amount, which is "
                        + "PACKAGE glue in package ledger and cannot serve PROJECT glue in package ledger")));
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("{amount}") + 1);
        assertNotNull(myFixture.findSingleIntention("Set @Glue(visibility = PROJECT) on LedgerTypes"));
    }

    public void testKotlinStepsNoFeatureUsesAreReportedWithSafeDelete() {
        myFixture.enableInspections(new UnusedStepDefinitionInspection());
        myFixture.addFileToProject("ledger.feature", """
                Feature: Ledger
                  Scenario: Open
                    Given the ledger is open
                """);
        myFixture.configureByText("LedgerSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.When

                class LedgerSteps {
                    @Given("the ledger is open")
                    fun open() {}

                    @When("the ledger is closed")
                    fun <caret>close() {}
                }
                """);

        List<String> unused = myFixture.doHighlighting().stream()
                .filter(info -> PickleFlowJavaBundle.message("inspection.unused.step.definition.problem")
                        .equals(info.getDescription()))
                .map(HighlightInfo::getText)
                .toList();
        assertEquals(List.of("close"), unused);
        assertTrue(myFixture.getAvailableIntentions().stream()
                .anyMatch(action -> action.getText().startsWith("Safe delete")));
    }

    public void testGroovyStepsNoFeatureUsesAreReported() {
        myFixture.enableInspections(new UnusedStepDefinitionInspection());
        myFixture.addFileToProject("till.feature", """
                Feature: Till
                  Scenario: Open
                    Given the till is open
                """);
        myFixture.configureByText("TillSteps.groovy", """
                package till

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.When

                class TillSteps {
                    @Given("the till is open")
                    void open() {}

                    @When("the till is closed")
                    void close() {}
                }
                """);

        List<String> unused = myFixture.doHighlighting().stream()
                .filter(info -> PickleFlowJavaBundle.message("inspection.unused.step.definition.problem")
                        .equals(info.getDescription()))
                .map(HighlightInfo::getText)
                .toList();
        assertEquals(List.of("close"), unused);
    }

    public void testKotlinPackageGlueWithoutFeaturesIsWarned() {
        myFixture.addFileToProject("shop/cart.feature", """
                Feature: Cart
                  Scenario: Fill
                    Given the cart is ready
                """);
        myFixture.configureByText("LedgerSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Glue

                @Glue(visibility = Glue.Visibility.PACKAGE)
                class LedgerSteps {
                    @Given("the ledger is open")
                    fun open() {}
                }
                """);

        assertTrue(myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                .anyMatch(info -> PickleFlowJavaBundle.message("glue.package.without.features", "ledger")
                        .equals(info.getDescription())));
    }

    public void testKotlinGlueShowsItsFeatureUsesInTheGutterAndCodeVision() {
        myFixture.addFileToProject("ledger.feature", """
                Feature: Ledger
                  Scenario: Open
                    Given the ledger is open
                  Scenario: Reopen
                    Given the ledger is open
                """);
        myFixture.configureByText("LedgerSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given

                class LedgerSteps {
                    @Given("the ledger is open")
                    fun <caret>open() {}
                }
                """);

        assertGlueUses("open", "2 feature steps");
    }

    public void testGroovyGlueShowsItsFeatureUsesInTheGutterAndCodeVision() {
        myFixture.addFileToProject("till.feature", """
                Feature: Till
                  Scenario: Open
                    Given the till is open
                """);
        myFixture.configureByText("TillSteps.groovy", """
                package till

                import io.github.pickleflow.glue.annotation.api.Given

                class TillSteps {
                    @Given("the till is open")
                    void <caret>open() {}
                }
                """);

        assertGlueUses("open", "1 feature step");
    }

    /**
     * Asserts the declaration whose name is at the caret has one gutter icon and a Code Vision hint, both reading
     * {@code label}.
     */
    private void assertGlueUses(String name, String label) {
        List<String> gutters = myFixture.findGuttersAtCaret().stream()
                .filter(LineMarkerInfo.LineMarkerGutterIconRenderer.class::isInstance)
                .map(mark -> {
                    String tip = mark.getTooltipText();
                    return tip != null ? tip : "";
                })
                .toList();
        assertEquals(name + ": its gutter icon", List.of(label), gutters);

        PsiElement leaf = Objects.requireNonNull(myFixture.getFile().findElementAt(myFixture.getCaretOffset()));
        PsiNameIdentifierOwner declaration = PsiTreeUtil.getParentOfType(leaf, PsiNameIdentifierOwner.class);
        assertNotNull(declaration);
        GlueCodeVisionProvider hint = new GlueCodeVisionProvider.Steps();
        assertTrue(hint.acceptsFile(myFixture.getFile()));
        assertTrue(name + " takes a hint", hint.acceptsElement(declaration));
        assertEquals(name + ": its Code Vision hint", label, hint.getHint(declaration, myFixture.getFile()));
    }

    public void testKotlinStepPatternsAreReadAsJavaOnesAre() {
        myFixture.configureByText("LedgerSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.ParameterType

                class LedgerSteps {
                    @ParameterType(value = "{code}", regexps = ["[A-Z]+"])
                    fun code(raw: String): String = raw

                    @Given("I book \\"{code}\\" for {int}")
                    fun book(code: String, count: Int) {}
                }
                """);

        assertEquals("each placeholder highlighted as a parameter, past the escaped quotes",
                List.of("{code}", "{int}"), parameterHighlights());
        int offset = myFixture.getFile().getText().indexOf("{code}\\\"") + 2;
        PsiReference reference = myFixture.getFile().findReferenceAt(offset);
        assertNotNull("{code} leads to its parameter type", reference);
        assertTrue(reference.resolve() instanceof PsiMethod method && "code".equals(method.getName()));
        assertEquals("{code}", HoverDocs.at(myFixture, offset).title());
    }

    public void testKotlinStepPatternsAndQueriesComplete() {
        myFixture.configureByText("LedgerSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given

                class LedgerSteps {
                    @Given("I book {<caret>}")
                    fun book(count: Int) {}
                }
                """);
        assertTrue(lookups().contains("{int}"));

        myFixture.addFileToProject("ledger/Audit.java", """
                package ledger;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Audit {}
                """);
        myFixture.configureByText("AuditSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Where

                class AuditSteps {
                    @Where("@Au<caret>")
                    @Given("audited")
                    fun audited() {}
                }
                """);
        assertNull("the one tag type it can be is completed at once", myFixture.completeBasic());
        assertTrue(myFixture.getEditor().getDocument().getText().contains("@Where(\"@Audit\")"));
    }

    public void testKotlinQueriesShowWhereTheyCannotBeRead() {
        myFixture.configureByText("AuditSteps.kt", """
                package ledger

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Where

                class AuditSteps {
                    @Where("@a and")
                    @Given("audited")
                    fun audited() {}
                }
                """);

        List<String> errors = errors();
        assertEquals("once, inside the query, not on the method: " + errors, 1,
                errors.stream().filter(error -> error.contains("Expected a term")).count());
        assertTrue(errors.toString(), errors.stream().noneMatch(error -> error.startsWith("audited")));
    }

    public void testGroovyStepPatternsAreReadAsJavaOnesAre() {
        myFixture.configureByText("TillSteps.groovy", """
                package till

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.ParameterType

                class TillSteps {
                    @ParameterType(value = "{code}", regexps = ["[A-Z]+"])
                    String code(String raw) { raw }

                    @Given("I ring up {code} for {int}")
                    void ring(String code, int count) {}
                }
                """);

        assertEquals(List.of("{code}", "{int}"), parameterHighlights());
        PsiReference reference = myFixture.getFile().findReferenceAt(
                myFixture.getFile().getText().indexOf("{code} for") + 2);
        assertNotNull("{code} leads to its parameter type", reference);
        assertTrue(reference.resolve() instanceof PsiMethod method && "code".equals(method.getName()));
    }

    /** The texts highlighted as parameters in the file open in the editor, in order. */
    private List<String> parameterHighlights() {
        return myFixture.doHighlighting().stream()
                .filter(info -> DefaultLanguageHighlighterColors.PARAMETER.equals(info.forcedTextAttributesKey))
                .sorted(Comparator.comparingInt(HighlightInfo::getStartOffset))
                .map(HighlightInfo::getText)
                .toList();
    }

    /** The lookup strings completion offers at the caret. */
    private List<String> lookups() {
        LookupElement[] found = myFixture.completeBasic();
        assertNotNull("completion offered more than one item", found);
        return Stream.of(found).map(LookupElement::getLookupString).toList();
    }

    /** The errors of the file open in the editor, each as {@code text: message}. */
    private List<String> errors() {
        return myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .map(info -> info.getText() + ": " + info.getDescription())
                .toList();
    }

    // ---- Java, Kotlin and Groovy in one project ----

    public void testMixedLanguagesServeEachOther() {
        myFixture.addClass("""
                package shipping;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Regions {
                    public enum Region { NORTH, SOUTH }
                    @ParameterType(value = "{region}", regexps = "north|south")
                    public Region region(String name) { return Region.valueOf(name.toUpperCase()); }
                }
                """);
        myFixture.addFileToProject("shipping/ShippingSteps.kt", """
                package shipping

                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.ParameterType

                enum class Carrier { POST, COURIER }

                class ShippingSteps {
                    @ParameterType(value = "{carrier}", regexps = ["post|courier"])
                    fun carrier(name: String) = Carrier.valueOf(name.uppercase())

                    @Given("I live in {region}")
                    fun liveIn(region: Regions.Region) {}
                }
                """);
        myFixture.addFileToProject("shipping/CarrierSteps.groovy", """
                package shipping

                import io.github.pickleflow.glue.annotation.api.When

                class CarrierSteps {
                    @When('I choose {carrier} for {region}')
                    void choose(Carrier carrier, Regions.Region region) {}
                }
                """);
        PsiFile feature = myFixture.addFileToProject("shipping/shipping.feature", """
                Feature: Shipping
                  Scenario: Choose a carrier
                    Given I live in north
                    When I choose courier for south
                """);
        myFixture.configureFromExistingVirtualFile(feature.getVirtualFile());

        GherkinGlueSnapshot glue = glueOf(feature);
        assertEquals(List.of("I choose {carrier} for {region}", "I live in {region}"), patterns(glue));
        assertTrue("the Java and the Kotlin parameter types are placeholders",
                placeholders(glue).containsAll(List.of("{region}", "{carrier}")));
        assertNoProblems(feature);
        assertResolvesInto(feature, "I live in", "ShippingSteps.kt");
        assertResolvesInto(feature, "I choose", "CarrierSteps.groovy");
    }

    // ---- fixtures ----

    private void addKotlinGiftCards() {
        myFixture.addFileToProject("demo/GiftCardSteps.kt", """
                package demo

                import io.github.pickleflow.gherkin.model.DataTable
                import io.github.pickleflow.glue.annotation.api.DataTableType
                import io.github.pickleflow.glue.annotation.api.DocStringType
                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.ParameterType
                import io.github.pickleflow.glue.annotation.api.Then
                import io.github.pickleflow.glue.annotation.api.When

                data class GiftCardCode(val value: String)
                data class GiftCard(val code: String)
                data class GiftMessage(val text: String)

                class GiftCardSteps {
                    @ParameterType(value = "{giftcard}", regexps = ["GC-\\\\d{4}-\\\\d{4}"], example = "GC-1234-5678")
                    fun giftCardCode(code: String) = GiftCardCode(code)

                    @DataTableType
                    fun giftCards(table: DataTable): List<GiftCard> = emptyList()

                    @DocStringType("text")
                    fun giftMessage(text: String) = GiftMessage(text.trim())

                    @Given("these gift cards were sold:")
                    fun giftCardsSold(sold: List<GiftCard>) {}

                    @When("I pay with gift card {giftcard}")
                    fun payWith(code: GiftCardCode) {}

                    @When("I write on the gift card:")
                    fun write(written: GiftMessage) {}

                    @Then("the gift card reads {string}")
                    fun reads(expected: String) {}

                    // compiled with a synthetic balanceOf$default: no glue
                    private fun balanceOf(code: GiftCardCode, fallback: String? = null): String =
                        fallback ?: code.value
                }
                """);
    }

    private PsiFile giftCardFeature() {
        return myFixture.configureByText("giftcards.feature", """
                Feature: Gift cards
                  Scenario: Paying with a gift card
                    Given these gift cards were sold:
                      | code         |
                      | GC-1234-5678 |
                    When I pay with gift card GC-1234-5678
                    And I write on the gift card:
                      ""\"text
                      Happy birthday
                      ""\"
                    Then the gift card reads "Happy birthday"
                """);
    }

    private void addGroovyWishlist() {
        myFixture.addFileToProject("demo/WishlistSteps.groovy", """
                package demo

                import io.github.pickleflow.gherkin.model.DataTable
                import io.github.pickleflow.glue.annotation.api.DataTableType
                import io.github.pickleflow.glue.annotation.api.DocStringType
                import io.github.pickleflow.glue.annotation.api.Given
                import io.github.pickleflow.glue.annotation.api.Then
                import io.github.pickleflow.glue.annotation.api.When

                class WishlistSteps {

                    static class Wish {
                        String title
                    }

                    static class Sharing {
                        Map<String, String> settings
                    }

                    @DataTableType
                    List<Wish> wishes(DataTable table) {
                        []
                    }

                    @DocStringType(['yaml', 'yml'])
                    Sharing sharing(String yaml) {
                        new Sharing(settings: [:])
                    }

                    @Given('my wishlist is:')
                    void myWishlist(List<Wish> wished) {}

                    @When('I share it with:')
                    void share(Sharing sharing) {}

                    @Then('{int} books are on my wishlist')
                    void count(int books) {}
                }
                """);
        myFixture.addFileToProject("demo/WishlistNotifications.groovy", """
                package demo

                import io.github.pickleflow.glue.annotation.api.Around
                import io.github.pickleflow.glue.annotation.api.Then
                import io.github.pickleflow.glue.annotation.api.Where
                import io.github.pickleflow.platform.api.Execution

                class WishlistNotifications {

                    @Around(scope = 'scenario')
                    @Where('@notifies')
                    void collectNotifications(Execution scenario) throws Throwable {
                        scenario.proceed()
                    }

                    @Then('price alerts are on')
                    void priceAlertsAreOn() {}
                }
                """);
    }

    private PsiFile wishlistFeature() {
        return myFixture.configureByText("wishlists.feature", """
                Feature: Wishlists
                  Scenario: Sharing a wishlist
                    Given my wishlist is:
                      | title  |
                      | Dune   |
                      | Emma   |
                    When I share it with:
                      ""\"yaml
                      public: true
                      ""\"
                    Then 2 books are on my wishlist
                    And price alerts are on
                """);
    }

    // ---- assertions ----

    private GherkinGlueSnapshot glueOf(PsiFile feature) {
        return contributor.contribute(getProject(), feature);
    }

    private static List<String> patterns(GherkinGlueSnapshot glue) {
        return glue.vocabulary().stepTypes().stream().map(StepType::pattern).sorted().toList();
    }

    private static List<String> placeholders(GherkinGlueSnapshot glue) {
        return glue.vocabulary().parameterTypes().stream().map(ParameterTypeSchema::placeholder).toList();
    }

    private List<String> hookLabels(PsiFile feature) {
        return ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature).glue().hooks().stream()
                .map(GherkinHook::label)
                .toList();
    }

    /** The feature, open in the editor, has no warning or error: each of its steps binds. */
    private void assertNoProblems(PsiFile feature) {
        if (!feature.equals(myFixture.getFile())) {
            myFixture.configureFromExistingVirtualFile(feature.getVirtualFile());
        }
        List<HighlightInfo> problems = myFixture.doHighlighting().stream()
                .filter(info -> info.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0)
                .toList();
        assertTrue("problems in " + feature.getName() + ":\n" + problems.stream()
                        .map(info -> "  " + info.getSeverity() + " at '"
                                + feature.getText().substring(info.getStartOffset(), info.getEndOffset()) + "': "
                                + info.getDescription())
                        .collect(Collectors.joining("\n")),
                problems.isEmpty());
    }

    /** The step whose text starts at {@code stepText} leads to a method declared in {@code fileName}. */
    private static void assertResolvesInto(PsiFile feature, String stepText, String fileName) {
        int offset = feature.getText().indexOf(stepText);
        assertTrue("no step '" + stepText + "'", offset >= 0);
        PsiReference reference = feature.findReferenceAt(offset);
        assertNotNull("step '" + stepText + "' has no reference", reference);
        PsiElement target = reference.resolve();
        assertNotNull("step '" + stepText + "' resolves to nothing", target);
        PsiFile declaredIn = navigationFile(target);
        assertEquals("step '" + stepText + "' leads into", fileName,
                declaredIn != null ? declaredIn.getName() : null);
    }

    private static @Nullable PsiFile navigationFile(PsiElement target) {
        PsiElement navigation = target.getNavigationElement();
        return navigation != null ? navigation.getContainingFile() : target.getContainingFile();
    }
}
