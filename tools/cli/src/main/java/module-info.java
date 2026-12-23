/**
 * PickleFlow platform CLI and MCP server.
 */
module io.github.pickleflow.cli {
    requires io.github.pickleflow.gherkin;
    requires io.github.pickleflow.interchange;
    requires io.github.pickleflow.gherkin.interchange;
    requires info.picocli;
    requires io.modelcontextprotocol.sdk.mcp;
    requires jakarta.json;

    exports io.github.pickleflow.cli;

    opens io.github.pickleflow.cli to info.picocli;
}
