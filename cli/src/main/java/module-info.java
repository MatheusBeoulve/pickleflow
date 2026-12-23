/**
 * PickleFlow platform CLI and MCP server.
 */
module io.pickleflow.cli {
    requires io.pickleflow.gherkin;
    requires io.pickleflow.interchange;
    requires io.pickleflow.gherkin.interchange;
    requires info.picocli;
    requires io.modelcontextprotocol.sdk.mcp;
    requires jakarta.json;

    exports io.pickleflow.cli;

    opens io.pickleflow.cli to info.picocli;
}
