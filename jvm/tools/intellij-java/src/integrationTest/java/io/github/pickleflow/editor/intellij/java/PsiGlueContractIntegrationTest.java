package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.rules.GlueReader;
import io.github.pickleflow.glue.tck.GlueCase;
import io.github.pickleflow.glue.tck.GlueContract;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The editor's reading of glue, over IntelliJ PSI, holds to the glue contract the indexer holds to: each case's sources,
 * in Java, Kotlin and Groovy, read in the editor as they are written, give what the indexer gives from their classes.
 */
public class PsiGlueContractIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    /**
     * A Java project on the running JDK, as the classes' types must resolve, with the libraries the cases are written
     * against, and the Kotlin standard library.
     */
    private static final LightProjectDescriptor WITH_CONTRACT_LIBRARIES =
            new DefaultLightProjectDescriptor(PickleFlowTestProjects::jdk) {
        @Override
        public void configureModule(Module module, ModifiableRootModel model, ContentEntry contentEntry) {
            super.configureModule(module, model, contentEntry);
            Path kotlin = Path.of(PathManager.getHomePath(), "plugins", "Kotlin", "kotlinc", "lib");
            if (!Files.isRegularFile(kotlin.resolve("kotlin-stdlib.jar"))) {
                throw new IllegalStateException("no Kotlin standard library in the test IDE at " + kotlin);
            }
            PsiTestUtil.addLibrary(model, "kotlin-stdlib", kotlin.toString(), "kotlin-stdlib.jar");
            // copies, at a path of their own: the sandbox's file system caches a jar by its path, and a rebuilt jar,
            // its entries' times fixed for reproducible builds, would otherwise be read as the copy it cached
            Path copies;
            try {
                copies = Files.createTempDirectory("glue-contract-jars");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            int index = 0;
            for (String entry : Pattern.compile(Pattern.quote(File.pathSeparator))
                    .split(System.getProperty("pickleflow.glue.contract.jars", ""), -1)) {
                Path jar = entry.isBlank() ? null : Path.of(entry);
                if (jar != null && Files.isRegularFile(jar)) {
                    String name = index++ + "-" + jar.getFileName();
                    try {
                        Files.copy(jar, copies.resolve(name));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    PsiTestUtil.addLibrary(model, "contract-" + index, copies.toString(), name);
                }
            }
            if (index == 0) {
                throw new IllegalStateException("no contract libraries: pickleflow.glue.contract.jars is not set");
            }
        }
    };

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return WITH_CONTRACT_LIBRARIES;
    }

    public void testReadsEachCaseAsTheContractExpects() {
        List<GlueCase> cases = GlueContract.cases();
        assertFalse("no contract cases", cases.isEmpty());
        List<String> mismatches = new ArrayList<>();
        for (GlueCase glueCase : cases) {
            for (String mismatch : read(glueCase)) {
                mismatches.add(glueCase.name() + ": " + mismatch);
            }
        }
        assertTrue("where the editor departs from the glue contract:\n" + String.join("\n", mismatches),
                mismatches.isEmpty());
    }

    /** Reads the case's sources, and only them, as the editor reads a build module's. */
    private List<String> read(GlueCase glueCase) {
        List<VirtualFile> files = new ArrayList<>();
        for (GlueCase.Source source : glueCase.sources()) {
            PsiFile file = myFixture.addFileToProject(source.path(), source.text());
            files.add(file.getVirtualFile());
        }
        GlobalSearchScope scope = GlobalSearchScope.filesScope(getProject(), files)
                .union(GlobalSearchScope.notScope(GlobalSearchScope.projectScope(getProject()))
                        .intersectWith(GlobalSearchScope.moduleWithLibrariesScope(getModule())));
        PsiGlueBackend backend = new PsiGlueBackend(getProject(), scope, getModule());
        Glue<PsiClass, PsiMethod> glue =
                new GlueReader<PsiClass, PsiMethod, PsiAnnotation>(backend, GlueDialects.all()).read();
        return GlueContract.verify(glueCase, glue, backend);
    }
}
