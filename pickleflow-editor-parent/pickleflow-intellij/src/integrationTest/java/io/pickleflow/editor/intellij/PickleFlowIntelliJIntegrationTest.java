package io.pickleflow.editor.intellij;

import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import com.redhat.devtools.lsp4ij.ServerStatus;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Headless IntelliJ IDEA 2024.3 integration tests verifying plugin wiring, LSP4IJ registration, settings UI, and
 * spawning the bundled {@code pickleflow-lsp-server.jar}.
 */
public class PickleFlowIntelliJIntegrationTest extends BasePlatformTestCase {

    public void testPluginWiringClasspathServiceSettingsUiAndBundledServerHandshake() throws Exception {
        // 1. Plugin & bundled server JAR are present in the sandbox
        IdeaPluginDescriptor plugin = PluginManagerCore.getPlugin(PluginId.getId(PickleFlowServerConnectionProvider.PLUGIN_ID));
        assertNotNull("PickleFlow plugin should be loaded in headless IDE", plugin);
        Path bundledJar = plugin.getPluginPath().resolve(PickleFlowServerConnectionProvider.BUNDLED_SERVER_RELATIVE_PATH);
        assertTrue("Bundled server JAR should exist at " + bundledJar, Files.isRegularFile(bundledJar));

        // 2. Java optional dependency wires PickleFlowJavaClasspathResolver
        PickleFlowClasspathResolver resolver = getProject().getService(PickleFlowClasspathResolver.class);
        assertTrue("Expected Java classpath resolver when Java plugin is active",
                resolver instanceof PickleFlowJavaClasspathResolver);

        // 3. Project settings & Configurable UI
        PickleFlowSettings settings = PickleFlowSettings.getInstance(getProject());
        assertNotNull(settings);
        PickleFlowSettingsConfigurable configurable = new PickleFlowSettingsConfigurable(getProject());
        assertNotNull(configurable.createComponent());
        assertFalse(configurable.isModified());
        configurable.reset();

        // 4. LSP4IJ knows the registered server definition
        LanguageServerManager manager = LanguageServerManager.getInstance(getProject());
        assertEquals(ServerStatus.none, manager.getServerStatus("pickleflowLanguageServer"));

        // 5. Connection provider launches the bundled server JAR and completes initialize/shutdown over stdio
        PickleFlowServerConnectionProvider provider = new PickleFlowServerConnectionProvider(getProject());
        provider.start();
        try {
            assertTrue("Server process should be alive after start()", provider.isAlive());
            LanguageClient noopClient = new LanguageClient() {
                @Override
                public void telemetryEvent(Object object) {
                }

                @Override
                public void publishDiagnostics(PublishDiagnosticsParams params) {
                }

                @Override
                public void showMessage(MessageParams messageParams) {
                }

                @Override
                public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams requestParams) {
                    return CompletableFuture.completedFuture(null);
                }

                @Override
                public void logMessage(MessageParams message) {
                }
            };

            var launcher = LSPLauncher.createClientLauncher(noopClient, provider.getInputStream(), provider.getOutputStream());
            launcher.startListening();
            LanguageServer remote = launcher.getRemoteProxy();

            InitializeParams init = new InitializeParams();
            init.setCapabilities(new ClientCapabilities());
            init.setInitializationOptions(provider.getInitializationOptions(null));
            InitializeResult result = remote.initialize(init).get(15, TimeUnit.SECONDS);
            assertEquals("PickleFlow Language Server", result.getServerInfo().getName());
            remote.shutdown().get(10, TimeUnit.SECONDS);
        } finally {
            provider.stop();
        }
    }

    public void testDocStringMultiHostLanguageInjection() {
        PsiFile file = myFixture.configureByText("injected.feature", """
                Feature: Embedded DocStrings
                  Scenario: XML and unclosed JSON
                    When the XML payload is:
                      \"\"\"xml
                      <order sku="SKU-1"/>
                      \"\"\"
                    And unclosed:
                      ```json
                      {"broken": true}
                """);
        assertTrue("Expected PickleFlowFeatureFile", file instanceof PickleFlowFeatureFile);

        var hosts = PsiTreeUtil.findChildrenOfType(file, PickleFlowDocStringElement.class);
        assertEquals(2, hosts.size());

        List<PickleFlowDocStringElement> list = List.copyOf(hosts);
        PickleFlowDocStringElement xmlHost = list.get(0);
        PickleFlowDocStringElement unclosedHost = list.get(1);

        assertEquals("xml", xmlHost.contentType());
        assertTrue(xmlHost.isValidHost());
        assertFalse("Unclosed DocString must not inject", unclosedHost.isValidHost());

        List<Pair<PsiElement, TextRange>> injected =
                InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(xmlHost);
        assertNotNull("Expected XML language injected into xml DocString host", injected);
        assertEquals(1, injected.size());
        PsiFile injectedFile = injected.get(0).first.getContainingFile();
        assertEquals("XML", injectedFile.getLanguage().getID());
        assertTrue(injectedFile.getText().contains("<order sku=\"SKU-1\"/>"));
    }
}
