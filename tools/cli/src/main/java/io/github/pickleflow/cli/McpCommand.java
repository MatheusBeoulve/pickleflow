package io.github.pickleflow.cli;

import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.github.pickleflow.cli.mcp.PickleFlowMcpServer;
import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.cli.workspace.WorkspaceWatcher;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Starts the PickleFlow MCP server over stdio with optional in-process workspace watching.
 */
@Command(
        name = "mcp",
        mixinStandardHelpOptions = true,
        description = "Start the PickleFlow MCP server over stdio."
)
public final class McpCommand implements Callable<Integer> {

    @Option(
            names = "--strict-tags",
            description = "Report unknown tags as strict-tag validation errors."
    )
    private boolean strictTags;

    @Option(
            names = "--no-watch",
            description = "Disable background file watching while the MCP server is running."
    )
    private boolean noWatch;

    @Spec
    private @Nullable CommandSpec spec;

    /** Creates the {@code mcp} subcommand for Picocli. */
    public McpCommand() {}

    @Override
    public Integer call() throws IOException, InterruptedException {
        WorkspaceConfig config = PickleFlowCli.loadConfig(spec, strictTags, !noWatch);
        WorkspaceIndex index = new WorkspaceIndex(config);
        index.refresh();

        CountDownLatch done = new CountDownLatch(1);
        InputStream trackedIn = new EofSignalingInputStream(System.in, done);
        AtomicReference<@Nullable McpSyncServer> serverRef = new AtomicReference<>();
        WorkspaceWatcher watcher = config.watch()
                ? WorkspaceWatcher.start(index, () -> notifyVocabularyUpdated(serverRef.get()))
                : null;
        McpSyncServer server = PickleFlowMcpServer.start(index, trackedIn, System.out);
        serverRef.set(server);
        Thread shutdownHook = new Thread(() -> {
            server.closeGracefully();
            done.countDown();
        }, "pickleflow-mcp-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        try {
            done.await();
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM is already shutting down.
            }
            server.closeGracefully();
            if (watcher != null) {
                watcher.close();
            }
        }
        return CommandLine.ExitCode.OK;
    }

    private static void notifyVocabularyUpdated(@Nullable McpSyncServer server) {
        if (server == null) {
            return;
        }
        try {
            server.notifyResourcesUpdated(
                    new McpSchema.ResourcesUpdatedNotification(PickleFlowMcpServer.VOCABULARY_URI));
        } catch (RuntimeException ignored) {
            // Ignore notification errors during startup/shutdown races.
        }
    }

    private static final class EofSignalingInputStream extends FilterInputStream {

        private final CountDownLatch done;

        private EofSignalingInputStream(InputStream delegate, CountDownLatch done) {
            super(delegate);
            this.done = done;
        }

        @Override
        public int read() throws IOException {
            try {
                int value = super.read();
                if (value == -1) {
                    done.countDown();
                }
                return value;
            } catch (IOException e) {
                done.countDown();
                throw e;
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                int count = super.read(b, off, len);
                if (count == -1) {
                    done.countDown();
                }
                return count;
            } catch (IOException e) {
                done.countDown();
                throw e;
            }
        }
    }
}
