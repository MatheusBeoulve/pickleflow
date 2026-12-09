package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.UsefulTestCase;
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder;
import com.intellij.testFramework.fixtures.IdeaProjectTestFixture;
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory;
import com.intellij.testFramework.fixtures.JavaCodeInsightTestFixture;
import com.intellij.testFramework.fixtures.JavaTestFixtureFactory;
import com.intellij.testFramework.fixtures.TestFixtureBuilder;
import com.intellij.util.ui.NamedColorUtil;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinDocumentationProvider;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.gherkin.model.step.StepType;
import org.jetbrains.jps.model.java.JavaResourceRootType;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The IntelliJ plugins' half of the {@code @Glue} visibility contract in {@code fixtures/visibility/expectations.txt}:
 * the same three compilations as {@code pickleflow-execution-it}'s {@code VisibilityAlignmentTest} gives the
 * processor, here as three modules ({@code app} depending on {@code lib}), must show what the processor reports, line
 * by line. Also checks what the editor adds on top: the fixes, completion of unavailable glue, hover, and ranking.
 */
public class VisibilityAlignmentIntegrationTest extends UsefulTestCase {

    private static final String ROOT = "fixtures/visibility/";
    private static final List<String> COMPILATIONS = List.of("lib", "app", "broken");

    private JavaCodeInsightTestFixture fixture;
    private final Map<String, Module> modules = new LinkedHashMap<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        TestFixtureBuilder<IdeaProjectTestFixture> project =
                IdeaTestFixtureFactory.getFixtureFactory().createFixtureBuilder(getName());
        fixture = JavaTestFixtureFactory.getFixtureFactory().createCodeInsightFixture(project.getFixture());
        Map<String, JavaModuleFixtureBuilder<?>> builders = new LinkedHashMap<>();
        Path tempDir = Path.of(fixture.getTempDirPath());
        for (String compilation : COMPILATIONS) {
            Files.createDirectories(tempDir.resolve(compilation).resolve("java"));
            Files.createDirectories(tempDir.resolve(compilation).resolve("features"));
            JavaModuleFixtureBuilder<?> module = project.addModule(JavaModuleFixtureBuilder.class);
            module.addContentRoot(fixture.getTempDirPath() + "/" + compilation).addSourceRoot("java");
            module.addJdk(System.getProperty("java.home"));
            int index = 0;
            for (String entry : System.getProperty("pickleflow.api.jars", "")
                    .split(Pattern.quote(File.pathSeparator), -1)) {
                Path jar = entry.isBlank() ? null : Path.of(entry);
                if (jar != null && Files.isRegularFile(jar)) {
                    module.addLibraryJars("pickleflow-api-" + index++, jar.getParent().toString(),
                            jar.getFileName().toString());
                }
            }
            builders.put(compilation, module);
        }
        fixture.setUp();
        fixture.enableInspections(FeatureInspections.all());
        for (Map.Entry<String, JavaModuleFixtureBuilder<?>> entry : builders.entrySet()) {
            modules.put(entry.getKey(), entry.getValue().getFixture().getModule());
        }
        ModuleRootModificationUtil.addDependency(modules.get("app"), modules.get("lib"));
        Path fixtures = fixturesRoot();
        for (String compilation : COMPILATIONS) {
            Path base = fixtures.resolve(compilation);
            copy(base.resolve("java"), compilation + "/java");
            VirtualFile resources = LocalFileSystem.getInstance()
                    .refreshAndFindFileByNioFile(tempDir.resolve(compilation).resolve("features"));
            assertThat(resources).isNotNull();
            PsiTestUtil.addSourceRoot(modules.get(compilation), resources, JavaResourceRootType.RESOURCE);
            copy(base.resolve("features"), compilation + "/features");
        }
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            fixture.tearDown();
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            fixture = null;
            modules.clear();
            super.tearDown();
        }
    }

    public void testEditorAgreesWithTheSharedVisibilityExpectations() throws Exception {
        List<String> mismatches = new ArrayList<>();
        Map<String, Set<String>> expectedErrorFiles = new LinkedHashMap<>();
        COMPILATIONS.forEach(compilation -> expectedErrorFiles.put(compilation, new TreeSet<>()));

        for (Expectation expectation : Expectation.read(fixturesRoot().resolve("expectations.txt"))) {
            if (expectation.line() < 0) {
                expectedErrorFiles.get(expectation.compilation()).add(expectation.path());
                continue;
            }
            List<HighlightInfo> onLine = highlightsOnLine(
                    expectation.compilation() + "/features/" + expectation.path(), expectation.line());
            boolean matches = switch (expectation.outcome()) {
                case "OK" -> onLine.isEmpty();
                case "OUT_OF_REACH" -> onLine.stream()
                        .anyMatch(info -> HighlightSeverity.WARNING.equals(info.getSeverity())
                        && describes(info, "does not reach this feature"));
                case "BROKEN" -> onLine.stream()
                        .anyMatch(info -> HighlightSeverity.ERROR.equals(info.getSeverity())
                        && describes(info, "cannot be used"));
                case "CONTENT_TYPE_OUT_OF_REACH" -> onLine.stream().anyMatch(info ->
                        HighlightSeverity.WARNING.equals(info.getSeverity())
                        && describes(info, "DocString content type"));
                default -> false;
            };
            if (!matches) {
                mismatches.add(expectation + " but the editor shows " + describe(onLine));
            }
        }

        for (String compilation : COMPILATIONS) {
            Set<String> withErrors = new TreeSet<>();
            for (String path : javaFiles(compilation)) {
                List<HighlightInfo> errors = highlights(compilation + "/java/" + path).stream()
                        .filter(info -> HighlightSeverity.ERROR.equals(info.getSeverity()))
                        .toList();
                if (!errors.isEmpty()) {
                    withErrors.add(path);
                    if (!expectedErrorFiles.get(compilation).contains(path)) {
                        mismatches.add(compilation + " " + path + " has unexpected errors " + describe(errors));
                    }
                }
            }
            for (String expected : expectedErrorFiles.get(compilation)) {
                if (!withErrors.contains(expected)) {
                    mismatches.add(compilation + " " + expected + " ERROR but the editor shows no error in it");
                }
            }
        }

        assertThat(mismatches).as("where the editor disagrees with fixtures/visibility/expectations.txt").isEmpty();
    }

    public void testOutOfReachStepSaysWhyAndItsFixMakesItReach() {
        String card = "app/features/shop/card/card.feature";
        HighlightInfo warning = highlightsOnLine(card, 5).get(0);
        assertThat(warning.getDescription()).isEqualTo("A step definition matches, but does not reach this feature: "
                + "ShopSteps.open is PACKAGE glue in package shop, which reaches only the features of that package, "
                + "not those of package shop.card");

        fixture.getEditor().getCaretModel().moveToOffset(warning.getStartOffset());
        IntentionAction fix = fixture.getAvailableIntention("Set @Glue(visibility = PROJECT) on ShopSteps");
        assertThat(fix).as("fix on %s", warning).isNotNull();
        fixture.launchAction(fix);
        PsiDocumentManager.getInstance(fixture.getProject()).commitAllDocuments();

        assertThat(text("app/java/shop/ShopSteps.java")).contains("@Glue(visibility = Glue.Visibility.PROJECT)");
        assertThat(highlightsOnLine(card, 5)).as("the step once ShopSteps is PROJECT glue").isEmpty();
    }

    public void testBrokenStepSaysWhyAndTheJavaEditorReportsTheConverter() {
        List<HighlightInfo> onStep = highlightsOnLine("broken/features/ledger/ledger.feature", 4);
        assertThat(onStep).anySatisfy(info -> {
            assertThat(info.getSeverity()).isEqualTo(HighlightSeverity.ERROR);
            assertThat(info.getDescription()).isEqualTo("The step definition matching this step cannot be used: "
                    + "LedgerSteps.book: {amount} is converted by LedgerTypes.amount, which is PACKAGE "
                    + "glue in package ledger and cannot serve PROJECT glue in package ledger");
        });

        List<HighlightInfo> inJava = highlights("broken/java/ledger/LedgerSteps.java").stream()
                .filter(info -> HighlightSeverity.ERROR.equals(info.getSeverity()))
                .toList();
        assertThat(inJava).extracting(HighlightInfo::getDescription).containsExactly(
                "{amount} is converted by LedgerTypes.amount, which is PACKAGE glue in package ledger and cannot "
                        + "serve PROJECT glue in package ledger");
        assertThat(inJava.get(0).getText()).isEqualTo("{amount}");

        List<HighlightInfo> overlap = highlights("broken/java/ledger/LedgerTypes.java").stream()
                .filter(info -> HighlightSeverity.ERROR.equals(info.getSeverity()))
                .toList();
        assertThat(overlap).extracting(HighlightInfo::getDescription).containsExactly(
                "parameter type {code} is declared twice, also by BookTypes.code (PROJECT glue in package books), "
                        + "whose reach overlaps this PACKAGE glue in package ledger");

        List<HighlightInfo> table = highlights("broken/java/books/BookSteps.java").stream()
                .filter(info -> HighlightSeverity.ERROR.equals(info.getSeverity()))
                .toList();
        assertThat(table).extracting(HighlightInfo::getDescription).containsExactly(
                "BookSteps.receive: its entry is converted by LedgerTypes.entry, which is PACKAGE glue in package "
                        + "ledger and cannot serve PROJECT glue in package books");
        assertThat(table.get(0).getText()).isEqualTo("Entry");

        // making the converters project glue lets them serve the steps: the feature binds
        highlights("broken/java/ledger/LedgerSteps.java");
        fixture.getEditor().getCaretModel().moveToOffset(
                fixture.getEditor().getDocument().getText().indexOf("{amount}") + 1);
        fixture.launchAction(fixture.findSingleIntention("Set @Glue(visibility = PROJECT) on LedgerTypes"));
        PsiDocumentManager.getInstance(fixture.getProject()).commitAllDocuments();
        assertThat(highlightsOnLine("broken/features/ledger/ledger.feature", 4)).isEmpty();
        assertThat(highlightsOnLine("broken/features/ledger/ledger.feature", 5)).isEmpty();
    }

    public void testSecondCompletionOffersGlueThatDoesNotReachTheFeature() {
        PsiFile feature = fixture.addFileToProject("app/features/other/complete.feature", """
                Feature: Complete
                  Scenario: Out of reach
                    Given the sh
                """);
        fixture.configureFromExistingVirtualFile(feature.getVirtualFile());
        fixture.getEditor().getCaretModel().moveToOffset(feature.getText().indexOf("the sh") + "the sh".length());

        LookupElement[] first = fixture.complete(CompletionType.BASIC, 1);
        assertThat(first == null ? List.<String>of() : lookupStrings(first)).doesNotContain("the shop opens");

        LookupElement[] second = fixture.complete(CompletionType.BASIC, 2);
        assertThat(second).isNotNull();
        // a step with arguments is inserted filled in, and still found by its pattern
        assertThat(Arrays.stream(second).flatMap(element -> element.getAllLookupStrings().stream()))
                .contains("the shop opens", "the shop charges {money}");
        LookupElement open = Arrays.stream(second)
                .filter(element -> element.getLookupString().equals("the shop opens"))
                .findFirst()
                .orElseThrow();
        LookupElementPresentation presentation = LookupElementPresentation.renderElement(open);
        assertThat(presentation.getTailText()).contains("does not reach this feature");
        assertThat(presentation.getItemTextForeground())
                .as("the theme's inactive text color, not a fixed grey")
                .isEqualTo(NamedColorUtil.getInactiveTextColor());
        assertThat(presentation.getTypeText()).contains("ShopSteps.open is PACKAGE glue in package shop");
    }

    public void testHoverExplainsWhyAStepDoesNotReach() {
        PsiFile feature = configure("app/features/other/other.feature");
        int offset = feature.getText().indexOf("the shop opens");
        PsiElement element = feature.findElementAt(offset);
        String doc = new ExtendedGherkinDocumentationProvider().generateDoc(element, element);
        assertThat(doc).contains("the shop opens")
                .contains("This definition does not reach this feature: ShopSteps.open is PACKAGE glue in package "
                        + "shop");
    }

    public void testStepsAreRankedClosestGlueFirst() {
        PsiFile feature = configure("app/features/shop/shop.feature");
        List<String> patterns = ExtendedGherkinLanguageService.getInstance(fixture.getProject()).analyze(feature)
                .language().stepTypes().stream()
                .map(StepType::pattern)
                .toList();
        assertThat(patterns).hasSize(5);
        // PACKAGE glue of shop first, then PROJECT glue of app, then LIBRARY glue of lib
        assertThat(patterns.subList(0, 3)).containsExactlyInAnyOrder(
                "the shop opens", "the shop charges {money}", "the shop prints a receipt:");
        assertThat(patterns.subList(3, 5)).containsExactly("the common clock ticks", "the library greets {word}");
    }

    public void testPackageGlueWithNoFeatureInItsPackageIsReported() {
        fixture.addFileToProject("app/java/lonely/package-info.java", """
                @Glue(visibility = Glue.Visibility.PACKAGE)
                package lonely;

                import io.pickleflow.glue.annotation.api.Glue;
                """);
        List<HighlightInfo> warnings = highlights("app/java/lonely/package-info.java").stream()
                .filter(info -> HighlightSeverity.WARNING.equals(info.getSeverity()))
                .toList();
        assertThat(warnings).extracting(HighlightInfo::getDescription).containsExactly(
                "No feature is in package lonely: PACKAGE glue reaches only the features of its own package");
        assertThat(highlights("app/java/shop/package-info.java"))
                .noneMatch(info -> HighlightSeverity.WARNING.equals(info.getSeverity()));
    }

    // ---------------------------------------------------------------------------------------------------------------

    private PsiFile configure(String path) {
        VirtualFile file = fixture.findFileInTempDir(path);
        assertThat(file).as(path).isNotNull();
        fixture.configureFromExistingVirtualFile(file);
        return fixture.getFile();
    }

    private List<HighlightInfo> highlights(String path) {
        configure(path);
        return fixture.doHighlighting();
    }

    /** The warnings and errors on a 1-based line. */
    private List<HighlightInfo> highlightsOnLine(String path, int line) {
        List<HighlightInfo> all = highlights(path);
        Document document = fixture.getEditor().getDocument();
        return all.stream()
                .filter(info -> info.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0)
                .filter(info -> document.getLineNumber(info.getStartOffset()) + 1 == line)
                .toList();
    }

    private String text(String path) {
        VirtualFile file = fixture.findFileInTempDir(path);
        return fixture.getPsiManager().findFile(file).getText();
    }

    private static boolean describes(HighlightInfo info, String text) {
        return info.getDescription() != null && info.getDescription().contains(text);
    }

    private static String describe(List<HighlightInfo> infos) {
        return infos.isEmpty()
                ? "nothing"
                : infos.stream().map(info -> info.getSeverity() + " '" + info.getDescription() + "'").toList().toString();
    }

    private static List<String> lookupStrings(LookupElement[] elements) {
        return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
    }

    private List<String> javaFiles(String compilation) throws IOException, URISyntaxException {
        Path dir = fixturesRoot().resolve(compilation).resolve("java");
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile)
                    .map(file -> relative(dir, file))
                    .filter(path -> path.endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private void copy(Path from, String to) throws IOException {
        if (!Files.isDirectory(from)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
                fixture.addFileToProject(to + "/" + relative(from, file),
                        Files.readString(file, StandardCharsets.UTF_8));
            }
        }
    }

    private static String relative(Path dir, Path file) {
        List<String> parts = new ArrayList<>();
        for (Path part : dir.relativize(file)) {
            parts.add(part.toString());
        }
        return String.join("/", parts);
    }

    private static Path fixturesRoot() throws URISyntaxException {
        URL url = VisibilityAlignmentIntegrationTest.class.getClassLoader().getResource(ROOT + "expectations.txt");
        assertThat(url).as("fixtures/visibility on the class path").isNotNull();
        return Path.of(url.toURI()).getParent();
    }

    /** One line of {@code expectations.txt}: {@code line} is -1 for a glue file. */
    private record Expectation(String compilation, String path, int line, String outcome) {

        static List<Expectation> read(Path file) throws IOException {
            List<Expectation> expectations = new ArrayList<>();
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String text = raw.strip();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                String[] parts = text.split("\\s+");
                assertThat(parts).as("expectation '%s'", text).hasSize(3);
                int colon = parts[1].lastIndexOf(':');
                expectations.add(parts[1].contains(".feature:")
                        ? new Expectation(parts[0], parts[1].substring(0, colon),
                        Integer.parseInt(parts[1].substring(colon + 1)), parts[2])
                        : new Expectation(parts[0], parts[1], -1, parts[2]));
            }
            return expectations;
        }

        @Override
        public String toString() {
            return compilation + " " + path + (line >= 0 ? ":" + line : "") + " " + outcome;
        }
    }
}
