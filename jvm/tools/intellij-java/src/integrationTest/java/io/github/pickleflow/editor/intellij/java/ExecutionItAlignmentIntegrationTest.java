package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.Language;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.openapi.roots.SourceFolder;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import org.jetbrains.jps.model.java.JavaResourceRootType;
import org.jetbrains.jps.model.java.JavaSourceRootType;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reproduces opening the real {@code pickleflow-execution-it} module in IntelliJ IDEA (with Maven-style
 * {@code TEST_SOURCE} and {@code TEST_RESOURCE} roots) and verifies zero false warnings/errors and accurate
 * Go-to-Definition resolution across every feature file.
 */
public class ExecutionItAlignmentIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
    }

    private static final LightProjectDescriptor EXECUTION_IT_DESCRIPTOR = new DefaultLightProjectDescriptor() {
        @Override
        public Sdk getSdk() {
            return JavaSdk.getInstance().createJdk("TestJDK", System.getProperty("java.home"), false);
        }

        @Override
        public void configureModule(Module module,
                                    ModifiableRootModel model,
                                    ContentEntry contentEntry) {
            super.configureModule(module, model, contentEntry);
            VirtualFile contentRoot = contentEntry.getFile();
            if (contentRoot != null) {
                for (SourceFolder folder : List.of(contentEntry.getSourceFolders())) {
                    contentEntry.removeSourceFolder(Objects.requireNonNull(folder));
                }
                try {
                    VirtualFile testJava = createChildDir(contentRoot, "test-java");
                    VirtualFile testResources = createChildDir(contentRoot, "test-resources");
                    contentEntry.addSourceFolder(testJava, JavaSourceRootType.TEST_SOURCE);
                    contentEntry.addSourceFolder(testResources, JavaResourceRootType.TEST_RESOURCE);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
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

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return EXECUTION_IT_DESCRIPTOR;
    }

    public void testExecutionItFeaturesHaveZeroWarningsOrErrorsAndResolveProperly() throws IOException {
        Path executionItDir = Path.of(System.getProperty("pickleflow.execution.it.dir"));
        Path javaRoot = executionItDir.resolve("src/test/java");
        Path resourcesRoot = executionItDir.resolve("src/test/resources");

        try (Stream<Path> walk = Files.walk(javaRoot)) {
            List<Path> javaFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.getFileName().toString().endsWith("Test.java"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
            for (Path javaFile : javaFiles) {
                String rel = javaRoot.relativize(javaFile).toString().replace(File.separatorChar, '/');
                myFixture.addFileToProject("test-java/" + rel, Files.readString(javaFile, StandardCharsets.UTF_8));
            }
        }

        List<Path> featureFiles;
        try (Stream<Path> walk = Files.walk(resourcesRoot)) {
            featureFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".feature"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        }
        assertThat(featureFiles).isNotEmpty();

        enableJsonInspectionIfPresent();

        List<String> problems = new ArrayList<>();
        PsiFile checkoutFile = null;
        PsiFile environmentsFile = null;
        PsiFile paymentsFile = null;
        PsiFile refundsFile = null;

        for (Path featureFile : featureFiles) {
            String rel = resourcesRoot.relativize(featureFile).toString().replace(File.separatorChar, '/');
            String content = Files.readString(featureFile, StandardCharsets.UTF_8);
            PsiFile psiFile = myFixture.addFileToProject("test-resources/" + rel, content);
            myFixture.configureFromExistingVirtualFile(psiFile.getVirtualFile());
            List<HighlightInfo> highlights = myFixture.doHighlighting();
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(getProject()).analyze(psiFile);
            List<Diagnostic> diagnostics = analysis.language().diagnostics(analysis.tree());

            for (Diagnostic diag : diagnostics) {
                problems.add(rel + " [diag " + diag.severity() + " " + diag.problem() + "]: " + diag.message());
            }
            for (HighlightInfo info : highlights) {
                if (info.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0) {
                    problems.add(rel + " [highlight " + info.getSeverity() + " '" + info.getText() + "']: "
                            + info.getDescription());
                }
            }
            if (rel.equals("features/checkout.feature")) {
                checkoutFile = psiFile;
            } else if (rel.equals("features/environments.feature")) {
                environmentsFile = psiFile;
            } else if (rel.equals("features/payments/payments.feature")) {
                paymentsFile = psiFile;
            } else if (rel.equals("features/refunds/refunds.feature")) {
                refundsFile = psiFile;
            }
        }

        assertThat(problems)
                .as("Unexpected warnings or errors in pickleflow-execution-it features")
                .isEmpty();

        assertThat(environmentsFile).isNotNull();
        Collection<ExtendedGherkinStepElement> envSteps =
                PsiTreeUtil.findChildrenOfType(environmentsFile, ExtendedGherkinStepElement.class);
        assertThat(envSteps).hasSize(2);
        List<ExtendedGherkinStepElement> envList = List.copyOf(envSteps);
        assertResolvedMethod(envList.get(0), "com.acme.shop.glue.EnvSteps", "verifyProd");
        assertResolvedMethod(envList.get(1), "com.acme.shop.glue.EnvSteps", "verifyDev");

        assertThat(paymentsFile).isNotNull();
        ExtendedGherkinStepElement payStep =
                PsiTreeUtil.findChildOfType(paymentsFile, ExtendedGherkinStepElement.class);
        assertResolvedMethod(payStep, "features.payments.PaymentSteps", "transaction");

        assertThat(refundsFile).isNotNull();
        ExtendedGherkinStepElement refundStep =
                PsiTreeUtil.findChildOfType(refundsFile, ExtendedGherkinStepElement.class);
        assertResolvedMethod(refundStep, "features.refunds.RefundSteps", "transaction");

        assertThat(checkoutFile).isNotNull();
        if (Language.findLanguageByID("JSON") != null) {
            ExtendedGherkinDocStringElement jsonHost =
                    PsiTreeUtil.findChildOfType(checkoutFile, ExtendedGherkinDocStringElement.class);
            assertThat(jsonHost).isNotNull();
            List<Pair<PsiElement, TextRange>> injected =
                    InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(jsonHost);
            assertThat(injected).isNotNull().isNotEmpty();
            PsiElement injectedPsi = injected.get(0).first;
            assertThat(injectedPsi.getLanguage().getID()).isEqualTo("JSON");
            assertThat(injectedPsi.getText()).isEqualTo("{\"sum\": 3, \"feature\": \"Store Checkout Lifecycle\"}");
            assertThat(PsiTreeUtil.findChildrenOfType(injectedPsi, PsiErrorElement.class)).isEmpty();
        }
    }

    @SuppressWarnings("unchecked") // enableInspections(Class...) creates a generic varargs array
    private void enableJsonInspectionIfPresent() {
        try {
            Class<?> inspectionClass = Class.forName("com.intellij.json.codeinsight.JsonStandardComplianceInspection");
            if (LocalInspectionTool.class.isAssignableFrom(inspectionClass)) {
                myFixture.enableInspections(inspectionClass.asSubclass(LocalInspectionTool.class));
            }
        } catch (ClassNotFoundException ignored) {
            // optional JSON plugin not present
        }
    }

    private static void assertResolvedMethod(@Nullable ExtendedGherkinStepElement step, String ownerFqn,
                                             String methodName) {
        assertNotNull("no step to resolve", step);
        PsiElement target = Objects.requireNonNull(firstResolved(step.getReferences()));
        assertThat(target).isInstanceOf(PsiMethod.class);
        PsiMethod method = (PsiMethod) target;
        assertThat(Objects.requireNonNull(method.getContainingClass()).getQualifiedName()).isEqualTo(ownerFqn);
        assertThat(method.getName()).isEqualTo(methodName);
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

    private static VirtualFile createChildDir(VirtualFile parent, String name) throws IOException {
        VirtualFile existing = parent.findChild(name);
        return existing != null ? existing : parent.createChildDirectory(ExecutionItAlignmentIntegrationTest.class, name);
    }
}
