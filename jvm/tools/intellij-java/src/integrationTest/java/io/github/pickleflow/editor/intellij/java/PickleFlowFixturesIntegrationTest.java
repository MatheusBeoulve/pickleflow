package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.lang.Language;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.lang.folding.FoldingDescriptor;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinFoldingBuilder;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinStructureViewFactory;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.github.pickleflow.editor.intellij.gherkin.settings.ExtendedGherkinSettings;
import io.github.pickleflow.editor.intellij.gherkin.settings.TagPolicy;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Headless IntelliJ IDEA integration tests exercising all shared real fixture files ({@code passing/},
 * {@code warnings/}, {@code failing/}, and uncompiled Java glue under {@code demo/}) from
 * {@code pickleflow-fixtures-it}.
 */
public class PickleFlowFixturesIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
    }

    private static final List<String> GLUE_FIXTURE_FILES = List.of(
            "Smoke.java",
            "Retry.java",
            "RetryPolicy.java",
            "ResourceLock.java",
            "BrowserPool.java",
            "ShopHooks.java",
            "LegacyTag.java",
            "Issue.java",
            "OldJavaTag.java",
            "Contact.java",
            "Owner.java",
            "Arrange.java",
            "ShopGlue.java",
            "ConversionsGlue.java");

    /**
     * The shared fixtures this test leaves to other suites: the library glue, which takes a compiled library module,
     * and the visibility fixtures, which {@link VisibilityAlignmentIntegrationTest} walks.
     */
    private static final List<String> FIXTURES_TESTED_ELSEWHERE = List.of("glue/sharedlib/", "visibility/");

    /** The shared fixtures read so far, relative to {@code fixtures/}. */
    private final Set<String> readFixtures = new TreeSet<>();

    private static final LightProjectDescriptor PROJECT_DESCRIPTOR = new DefaultLightProjectDescriptor() {
        @Override
        public Sdk getSdk() {
            return JavaSdk.getInstance().createJdk("TestJDK", System.getProperty("java.home"), false);
        }

        @Override
        public void configureModule(Module module,
                                    ModifiableRootModel model,
                                    ContentEntry contentEntry) {
            super.configureModule(module, model, contentEntry);
            String rawJars = System.getProperty("pickleflow.api.jars", "");
            if (rawJars.isBlank()) {
                return;
            }
            int idx = 0;
            for (String entry : rawJars.split(Pattern.quote(File.pathSeparator), -1)) {
                if (entry.isBlank()) {
                    continue;
                }
                Path jar = Path.of(entry);
                if (Files.isRegularFile(jar)) {
                    PsiTestUtil.addLibrary(
                            model,
                            "pickleflow-api-" + idx++,
                            jar.getParent().toString(),
                            jar.getFileName().toString());
                }
            }
        }
    };

    private record OpenedFixture(
            PsiFile file,
            List<HighlightInfo> highlights,
            List<Diagnostic> diagnostics) {}

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PROJECT_DESCRIPTOR;
    }

    public void testAllRealSharedFixturesPassingWarningsAndFailing() throws IOException, URISyntaxException {
        for (String glueName : GLUE_FIXTURE_FILES) {
            String source = readResource("fixtures/glue/demo/" + glueName);
            myFixture.addFileToProject("demo/" + glueName, source);
        }

        // 1. Passing fixtures
        OpenedFixture standard = openFixture("passing/standard-gherkin.feature");
        assertPassing(standard);
        ExtendedGherkinStepElement firstStep =
                PsiTreeUtil.findChildOfType(standard.file(), ExtendedGherkinStepElement.class);
        assertThat(firstStep).isNotNull();
        PsiElement resolvedStep = Objects.requireNonNull(firstResolved(firstStep.getReferences()));
        assertThat(resolvedStep).isInstanceOf(PsiMethod.class);
        assertThat(((PsiMethod) resolvedStep).getName()).isEqualTo("stock");

        OpenedFixture extended = openFixture("passing/extended-gherkin.feature");
        assertPassing(extended);
        ExtendedGherkinTagElement smokeTag =
                PsiTreeUtil.findChildOfType(extended.file(), ExtendedGherkinTagElement.class);
        assertThat(smokeTag).isNotNull();
        PsiElement resolvedTag = Objects.requireNonNull(firstResolved(smokeTag.getReferences()));
        assertThat(resolvedTag).isInstanceOf(PsiClass.class);
        assertThat(((PsiClass) resolvedTag).getQualifiedName()).isEqualTo("demo.Smoke");

        ExtendedGherkinStepElement extendedStep =
                PsiTreeUtil.findChildOfType(extended.file(), ExtendedGherkinStepElement.class);
        assertThat(extendedStep).isNotNull();
        assertThat(HoverDocs.at(myFixture, extendedStep.getTextOffset() + 1).text()).contains("Stocks an item");

        OpenedFixture caseInsensitive = openFixture("passing/case-insensitive-keywords.feature");
        assertPassing(caseInsensitive);
        WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
                CodeStyleManager.getInstance(getProject()).reformat(caseInsensitive.file()));

        assertPassing(openFixture("passing/rich-extended-tags.feature"));
        assertPassing(openFixture("passing/localized-dialects.feature"));

        OpenedFixture starSteps = openFixture("passing/descriptions-and-star-steps.feature");
        assertPassing(starSteps);
        StructureViewBuilder structureBuilder = Objects.requireNonNull(
                new ExtendedGherkinStructureViewFactory().getStructureViewBuilder(starSteps.file()));
        assertThat(structureBuilder).isInstanceOf(TreeBasedStructureViewBuilder.class);
        StructureViewModel structureModel = ((TreeBasedStructureViewBuilder) structureBuilder)
                .createStructureViewModel(myFixture.getEditor());
        assertThat(structureModel.getRoot().getChildren()).hasSize(1);
        FoldingDescriptor[] foldRegions = new ExtendedGherkinFoldingBuilder()
                .buildFoldRegions(starSteps.file(), myFixture.getEditor().getDocument(), false);
        assertThat(foldRegions).isNotEmpty();

        assertPassing(openFixture("passing/multi-feature-and-mixed-directives.feature"));
        assertPassing(openFixture("passing/nested-meta-tags-and-composed-steps.feature"));
        assertPassing(openFixture("passing/rule-backgrounds-and-comments.feature"));
        assertPassing(openFixture("passing/unicode-and-single-quoted-tags.feature"));

        OpenedFixture hooksPolicies = openFixture("passing/hooks-policies-and-constraints.feature");
        assertPassing(hooksPolicies);
        ExtendedGherkinTagElement lockTag = PsiTreeUtil.findChildrenOfType(
                        hooksPolicies.file(), ExtendedGherkinTagElement.class)
                .stream()
                .filter(tag -> tag.getText().startsWith("@ResourceLock"))
                .findFirst()
                .orElse(null);
        assertThat(lockTag).isNotNull();
        PsiElement resolvedLock = Objects.requireNonNull(firstResolved(lockTag.getReferences()));
        assertThat(resolvedLock).isInstanceOf(PsiClass.class);
        assertThat(((PsiClass) resolvedLock).getQualifiedName()).isEqualTo("demo.ResourceLock");

        OpenedFixture conversions = openFixture("passing/conversions-and-disambiguation.feature");
        assertPassing(conversions);
        ExtendedGherkinStepElement profileStep = PsiTreeUtil.findChildrenOfType(
                        conversions.file(), ExtendedGherkinStepElement.class)
                .stream()
                .filter(step -> step.getText().contains("account profile"))
                .findFirst()
                .orElse(null);
        assertThat(profileStep).isNotNull();
        PsiElement resolvedProfile = Objects.requireNonNull(firstResolved(profileStep.getReferences()));
        assertThat(resolvedProfile).isInstanceOf(PsiMethod.class);
        assertThat(((PsiMethod) resolvedProfile).getName()).isEqualTo("accountProfile");

        myFixture.addFileToProject("payments/package-info.java",
                readResource("fixtures/glue/payments/package-info.java"));
        myFixture.addFileToProject("payments/PaymentGlue.java",
                readResource("fixtures/glue/payments/PaymentGlue.java"));
        myFixture.addFileToProject("refunds/package-info.java",
                readResource("fixtures/glue/refunds/package-info.java"));
        myFixture.addFileToProject("refunds/RefundGlue.java",
                readResource("fixtures/glue/refunds/RefundGlue.java"));
        OpenedFixture pkgPayments = openProjectFixture("payments/package-payments.feature",
                "fixtures/features/passing/payments/package-payments.feature");
        assertPassing(pkgPayments);
        ExtendedGherkinStepElement payStep =
                PsiTreeUtil.findChildOfType(pkgPayments.file(), ExtendedGherkinStepElement.class);
        assertThat(payStep).isNotNull();
        PsiElement resolvedPay = Objects.requireNonNull(firstResolved(payStep.getReferences()));
        assertThat(resolvedPay).isInstanceOf(PsiMethod.class);
        PsiClass payOwner = Objects.requireNonNull(((PsiMethod) resolvedPay).getContainingClass());
        assertThat(payOwner.getQualifiedName()).isEqualTo("payments.PaymentGlue");
        OpenedFixture pkgRefunds = openProjectFixture("refunds/package-refunds.feature",
                "fixtures/features/passing/refunds/package-refunds.feature");
        assertPassing(pkgRefunds);
        ExtendedGherkinStepElement refundStep =
                PsiTreeUtil.findChildOfType(pkgRefunds.file(), ExtendedGherkinStepElement.class);
        assertThat(refundStep).isNotNull();
        PsiElement resolvedRefund = Objects.requireNonNull(firstResolved(refundStep.getReferences()));
        assertThat(resolvedRefund).isInstanceOf(PsiMethod.class);
        PsiClass refundOwner = Objects.requireNonNull(((PsiMethod) resolvedRefund).getContainingClass());
        assertThat(refundOwner.getQualifiedName()).isEqualTo("refunds.RefundGlue");

        // 2. Warning fixtures
        OpenedFixture deprecated = openFixture("warnings/deprecated-usage.feature");
        assertWarningsOnly(deprecated, "META_TAG_DEPRECATED", "STEP_DEPRECATED");

        OpenedFixture javaDeprecated = openFixture("warnings/deprecated-java-annotations.feature");
        assertWarningsOnly(javaDeprecated, "META_TAG_DEPRECATED", "STEP_DEPRECATED");

        OpenedFixture lints = openFixture("warnings/outline-and-lints.feature");
        assertWarningsOnly(lints,
                "NAME_MISSING",
                "SCENARIO_WITHOUT_STEPS",
                "OUTLINE_WITHOUT_EXAMPLES",
                "OUTLINE_UNKNOWN_PARAMETER",
                "STEP_UNIMPLEMENTED");
        assertQuickFixPresent("Add column 'missing' to Examples");

        OpenedFixture noHeader = openFixture("warnings/extended-without-header.feature");
        assertWarningsOnly(noHeader, "EXTENDED_SYNTAX_WITHOUT_HEADER");
        assertQuickFixPresent("Add '# extended: true' header");

        OpenedFixture noFeature = openFixture("warnings/no-feature.feature");
        assertWarningsOnly(noFeature, "NO_FEATURE");

        OpenedFixture repeated = openFixture("warnings/repeated-feature-name.feature");
        assertWarningsOnly(repeated, "FEATURE_NAME_REPEATED");

        OpenedFixture rowMismatch = openFixture("warnings/outline-row-step-mismatch.feature");
        assertWarningsOnly(rowMismatch, "STEP_UNIMPLEMENTED");

        OpenedFixture multiLint = openFixture("warnings/multiple-lint-warnings.feature");
        assertWarningsOnly(multiLint,
                "NAME_MISSING",
                "NAME_MISSING",
                "NAME_MISSING",
                "SCENARIO_WITHOUT_STEPS",
                "OUTLINE_WITHOUT_EXAMPLES",
                "SCENARIO_WITHOUT_STEPS",
                "SCENARIO_WITHOUT_STEPS");

        OpenedFixture allCaps = openFixture("warnings/all-caps-and-mixed-case-warnings.feature");
        assertWarningsOnly(allCaps, "OUTLINE_WITHOUT_EXAMPLES", "STEP_UNIMPLEMENTED");

        // 3. Failing fixtures
        OpenedFixture syntax = openFixture("failing/syntax-errors.feature");
        assertHasErrorHighlights(syntax);
        assertThat(codesOf(syntax.diagnostics())).contains(
                "TAGS_ON_BACKGROUND",
                "ROW_WIDTH",
                "STEP_AFTER_EXAMPLES",
                "DOCSTRING_NOT_CLOSED");

        OpenedFixture headerErr = openFixture("failing/header-and-directive-errors.feature");
        assertHasErrorHighlights(headerErr);
        assertThat(codesOf(headerErr.diagnostics())).contains(
                "UNKNOWN_LANGUAGE",
                "EXTENDED_FLAG_INVALID",
                "UNEXPECTED_HEADER",
                "UNEXPECTED_STEP",
                "BACKGROUND_MISPLACED");

        OpenedFixture tagErr = openFixture("failing/tag-syntax-errors.feature");
        assertHasErrorHighlights(tagErr);
        assertThat(codesOf(tagErr.diagnostics())).contains(
                "TAGS_NOT_SEPARATED",
                "TAG_WITHOUT_NAME",
                "ATTRIBUTE_REPEATED",
                "NULL_VALUE",
                "ESCAPE_INVALID",
                "UNEXPECTED_TOKEN",
                "TAG_NOT_CLOSED",
                "TAGS_WITHOUT_ELEMENT");
        assertQuickFixPresent("Insert space between tags");

        OpenedFixture tableErr = openFixture("failing/table-and-argument-errors.feature");
        assertHasErrorHighlights(tableErr);
        assertThat(codesOf(tableErr.diagnostics())).contains(
                "UNEXPECTED_TABLE",
                "UNEXPECTED_DOCSTRING",
                "ROW_NOT_CLOSED",
                "ARGUMENT_REPEATED",
                "ARGUMENT_WITHOUT_STEP");

        OpenedFixture metaTag = openFixture("failing/meta-tag-errors.feature");
        assertErrorsOnly(metaTag,
                "META_TAG_NOT_ALLOWED_HERE",
                "META_TAG_ATTRIBUTE_MISSING",
                "META_TAG_UNKNOWN_ATTRIBUTE",
                "META_TAG_ATTRIBUTE_INVALID",
                "META_TAG_REPEATED");

        OpenedFixture stepError = openFixture("failing/step-errors.feature");
        assertErrorsOnly(stepError,
                "STEP_AMBIGUOUS",
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH");

        OpenedFixture strayBg = openFixture("failing/stray-text-and-rule-background-errors.feature");
        assertErrorsOnly(strayBg,
                "UNEXPECTED_TEXT",
                "BACKGROUND_MISPLACED",
                "BACKGROUND_MISPLACED");

        OpenedFixture moreTagErr = openFixture("failing/more-tag-errors.feature");
        assertHasErrorHighlights(moreTagErr);
        assertThat(codesOf(moreTagErr.diagnostics())).contains(
                "NOT_A_TAG",
                "TAG_TOO_DEEP",
                "META_TAG_UNKNOWN_ATTRIBUTE");
        assertQuickFixPresent("Rename attribute 'mx' to 'max'");

        OpenedFixture crossMismatch = openFixture("failing/cross-argument-mismatch.feature");
        assertThat(crossMismatch.diagnostics()).extracting(Diagnostic::severity)
                .containsOnly(Diagnostic.Severity.ERROR);
        assertThat(codesOf(crossMismatch.diagnostics())).containsExactly(
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH");
        assertHasErrorHighlights(crossMismatch);

        OpenedFixture tagBehaviorErr = openFixture("failing/tag-behavior-errors.feature");
        assertErrorsOnly(tagBehaviorErr,
                "META_TAG_ATTRIBUTE_MISSING",
                "META_TAG_ATTRIBUTE_INVALID",
                "META_TAG_ATTRIBUTE_INVALID");

        OpenedFixture invalidJson = openFixture("failing/invalid-docstring-json.feature");
        assertThat(invalidJson.diagnostics()).isEmpty();
        ExtendedGherkinDocStringElement jsonHost =
                PsiTreeUtil.findChildOfType(invalidJson.file(), ExtendedGherkinDocStringElement.class);
        assertThat(jsonHost).isNotNull();
        assertThat(jsonHost.contentType()).isEqualTo("json");
        assertThat(jsonHost.isValidHost()).isTrue();
        if (Language.findLanguageByID("JSON") != null) {
            var injectedJson = InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(jsonHost);
            assertThat(injectedJson).isNotNull().hasSize(1);
            assertThat(injectedJson.get(0).first.getLanguage().getID()).isEqualTo("JSON");
            assertThat(warningOrErrorHighlights(invalidJson.highlights()))
                    .anyMatch(h -> HighlightSeverity.ERROR.equals(h.getSeverity()));
        }

        // 4. Live edit clears diagnostics on previously failing feature
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            myFixture.getEditor().getDocument().setText("""
                    Feature: Fixed Arguments
                      Scenario: All Valid
                        Then the order is confirmed
                    """);
            PsiDocumentManager.getInstance(getProject()).commitDocument(myFixture.getEditor().getDocument());
        });
        assertThat(warningOrErrorHighlights(myFixture.doHighlighting())).isEmpty();

        // 5. strictTags toggle flags unknown plain tag @plain in standard-gherkin.feature
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(getProject());
        settings.update(new TagPolicy(TagPolicy.Strictness.ERROR, false), false,
                ExtendedGherkinSettings.DEFAULT_PROPERTIES_FILE);
        try {
            OpenedFixture strictStandard = openFixture("passing/standard-gherkin.feature");
            assertThat(codesOf(strictStandard.diagnostics())).containsExactly("META_TAG_UNKNOWN");
            assertThat(warningOrErrorHighlights(strictStandard.highlights())).hasSize(1);
        } finally {
            settings.update(new TagPolicy(TagPolicy.Strictness.OFF, false), false,
                    ExtendedGherkinSettings.DEFAULT_PROPERTIES_FILE);
        }

        // 6. Duplicate @Meta annotation names are surfaced in Problems (META_TAG_AMBIGUOUS)
        myFixture.addFileToProject("dup/Smoke.java", """
                package dup;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Smoke {}
                """);
        OpenedFixture ambiguousFeature = openFixture("passing/extended-gherkin.feature");
        assertErrorsOnly(ambiguousFeature, "META_TAG_AMBIGUOUS");
        assertThat(ambiguousFeature.diagnostics().get(0).message())
                .contains("demo.Smoke")
                .contains("dup.Smoke");
        assertPassing(openFixture("passing/standard-gherkin.feature"));

        assertThat(unreadFixtures())
                .as("shared fixtures this test never opens: give each its assertions, or leave it to another suite")
                .isEmpty();
    }

    /** @return the shared fixtures, but those left to other suites, that this test has not read, relative to fixtures/ */
    private List<String> unreadFixtures() throws IOException, URISyntaxException {
        URL anchor = PickleFlowFixturesIntegrationTest.class.getClassLoader()
                .getResource("fixtures/features/passing/standard-gherkin.feature");
        assertThat(anchor).as("fixtures on the class path").isNotNull();
        URI uri = anchor.toURI();
        if ("jar".equals(uri.getScheme())) {
            try (FileSystem jar = FileSystems.newFileSystem(uri, Map.of())) {
                return unreadFixturesIn(jar.getPath("/fixtures"));
            } catch (FileSystemAlreadyExistsException ignored) {
                return unreadFixturesIn(FileSystems.getFileSystem(uri).getPath("/fixtures"));
            }
        }
        return unreadFixturesIn(Path.of(uri).getParent().getParent().getParent());
    }

    private List<String> unreadFixturesIn(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .map(file -> root.relativize(file).toString().replace(File.separatorChar, '/'))
                    .filter(fixture -> FIXTURES_TESTED_ELSEWHERE.stream().noneMatch(fixture::startsWith))
                    .filter(fixture -> !readFixtures.contains(fixture))
                    .sorted()
                    .toList();
        }
    }

    private OpenedFixture openFixture(String relative) throws IOException {
        String content = readResource("fixtures/features/" + relative);
        PsiFile file = myFixture.configureByText(relative.replace('/', '-'), content);
        List<HighlightInfo> highlights = myFixture.doHighlighting();
        List<Diagnostic> diagnostics = analyzeDiagnostics(file);
        return new OpenedFixture(file, highlights, diagnostics);
    }

    private OpenedFixture openProjectFixture(String projectRelative, String resourcePath) throws IOException {
        String content = readResource(resourcePath);
        PsiFile file = myFixture.addFileToProject(projectRelative, content);
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
        List<HighlightInfo> highlights = myFixture.doHighlighting();
        List<Diagnostic> diagnostics = analyzeDiagnostics(file);
        return new OpenedFixture(file, highlights, diagnostics);
    }

    private List<Diagnostic> analyzeDiagnostics(PsiFile file) {
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(getProject()).analyze(file);
        return analysis.language().diagnostics(analysis.tree());
    }

    private static void assertPassing(OpenedFixture fixture) {
        assertThat(fixture.diagnostics()).isEmpty();
        assertThat(warningOrErrorHighlights(fixture.highlights())).isEmpty();
    }

    private static void assertWarningsOnly(OpenedFixture fixture, String... expectedCodes) {
        assertThat(fixture.diagnostics()).extracting(Diagnostic::severity)
                .containsOnly(Diagnostic.Severity.WARNING);
        assertThat(codesOf(fixture.diagnostics())).containsExactlyInAnyOrder(expectedCodes);

        List<HighlightInfo> active = warningOrErrorHighlights(fixture.highlights());
        assertThat(active).extracting(HighlightInfo::getSeverity)
                .containsOnly(HighlightSeverity.WARNING);
        for (Diagnostic diag : fixture.diagnostics()) {
            assertThat(active).extracting(HighlightInfo::getDescription).contains(diag.message());
        }
    }

    private static void assertErrorsOnly(OpenedFixture fixture, String... expectedCodes) {
        assertThat(fixture.diagnostics()).extracting(Diagnostic::severity)
                .containsOnly(Diagnostic.Severity.ERROR);
        assertThat(codesOf(fixture.diagnostics())).containsExactlyInAnyOrder(expectedCodes);

        List<HighlightInfo> active = warningOrErrorHighlights(fixture.highlights());
        assertThat(active).extracting(HighlightInfo::getSeverity)
                .containsOnly(HighlightSeverity.ERROR);
        for (Diagnostic diag : fixture.diagnostics()) {
            assertThat(active).extracting(HighlightInfo::getDescription).contains(diag.message());
        }
    }

    private static void assertHasErrorHighlights(OpenedFixture fixture) {
        assertThat(fixture.diagnostics()).anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
        assertThat(warningOrErrorHighlights(fixture.highlights()))
                .anyMatch(h -> HighlightSeverity.ERROR.equals(h.getSeverity()));
    }

    private void assertQuickFixPresent(String title) {
        List<IntentionAction> fixes = myFixture.getAllQuickFixes();
        assertThat(fixes).extracting(IntentionAction::getText).contains(title);
    }

    private static List<HighlightInfo> warningOrErrorHighlights(List<HighlightInfo> highlights) {
        return highlights.stream()
                .filter(h -> h.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0)
                .toList();
    }

    private static List<String> codesOf(List<Diagnostic> diagnostics) {
        return diagnostics.stream()
                .map(d -> d.problem().name())
                .toList();
    }

    private static @Nullable PsiElement firstResolved(PsiReference[] refs) {
        for (PsiReference ref : refs) {
            PsiElement target = ref.resolve();
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    private String readResource(String resourcePath) throws IOException {
        if (resourcePath.startsWith("fixtures/")) {
            readFixtures.add(resourcePath.substring("fixtures/".length()));
        }
        try (InputStream in = PickleFlowFixturesIntegrationTest.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertThat(in).as("missing classpath resource %s", resourcePath).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
