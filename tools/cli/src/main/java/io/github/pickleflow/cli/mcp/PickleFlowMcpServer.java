package io.github.pickleflow.cli.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.github.pickleflow.cli.PickleFlowVersion;
import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Factory creating and starting the official MCP Java SDK synchronous server backed by {@link WorkspaceIndex}.
 */
public final class PickleFlowMcpServer {

    /** URI of the live merged vocabulary resource. */
    public static final String VOCABULARY_URI = McpContent.VOCABULARY_URI;

    private static final String SERVER_NAME = "pickleflow";
    private static final String SERVER_VERSION = PickleFlowVersion.current();

    private PickleFlowMcpServer() {}

    /**
     * Starts an MCP server over standard input and output.
     *
     * @param index workspace index serving tools, resources, and prompts
     * @return running synchronous MCP server
     */
    public static McpSyncServer start(WorkspaceIndex index) {
        return start(index, System.in, System.out);
    }

    /**
     * Starts an MCP server over the provided {@code in} and {@code out} streams.
     *
     * @param index workspace index serving tools, resources, and prompts
     * @param in    input stream carrying newline-delimited JSON-RPC messages
     * @param out   output stream reserved strictly for JSON-RPC messages
     * @return running synchronous MCP server
     */
    public static McpSyncServer start(WorkspaceIndex index, InputStream in, OutputStream out) {
        Objects.requireNonNull(index, "index");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");

        McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();
        StdioServerTransportProvider transportProvider = new StdioServerTransportProvider(jsonMapper, in, out);

        List<McpServerFeatures.SyncToolSpecification> toolSpecs = new ArrayList<>();
        for (Map<String, Object> definition : McpTools.definitions()) {
            String name = (String) Objects.requireNonNull(definition.get("name"), "name");
            String description = (String) Objects.requireNonNull(definition.get("description"), "description");
            Object inputSchema = Objects.requireNonNull(definition.get("inputSchema"), "inputSchema");

            McpSchema.Tool tool = McpSchema.Tool.builder(name, jsonMapper, JsonCodec.toJson(inputSchema))
                    .description(description)
                    .build();

            toolSpecs.add(McpServerFeatures.SyncToolSpecification.builder()
                    .tool(tool)
                    .callHandler((exchange, request) -> executeTool(index, name, request))
                    .build());
        }

        return McpServer.sync(transportProvider)
                .serverInfo(SERVER_NAME, SERVER_VERSION)
                .capabilities(McpSchema.ServerCapabilities.builder()
                        .tools(true)
                        .resources(true, false)
                        .prompts(false)
                        .build())
                .tools(toolSpecs)
                .resources(McpContent.resources(index))
                .prompts(McpContent.prompts())
                .build();
    }

    private static McpSchema.CallToolResult executeTool(WorkspaceIndex index,
                                                        String name,
                                                        McpSchema.CallToolRequest request) {
        Map<String, Object> rawArgs = request.arguments();
        Map<String, @Nullable Object> arguments = rawArgs != null ? new LinkedHashMap<>(rawArgs) : Map.of();
        try {
            Map<String, Object> payload = McpTools.call(index, name, arguments);
            return McpSchema.CallToolResult.builder()
                    .addTextContent(McpTools.serialize(payload))
                    .isError(false)
                    .build();
        } catch (IOException | RuntimeException e) {
            String message = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
            return McpSchema.CallToolResult.builder()
                    .addTextContent(message)
                    .isError(true)
                    .build();
        }
    }
}
