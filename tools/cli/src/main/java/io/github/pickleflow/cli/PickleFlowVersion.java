package io.github.pickleflow.cli;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * The CLI and MCP server version, taken from the build's version instead of a hardcoded literal.
 */
public final class PickleFlowVersion {

    private static final String VERSION = load();

    private PickleFlowVersion() {}

    /** @return the build version */
    public static String current() {
        return VERSION;
    }

    private static String load() {
        try (InputStream in = PickleFlowVersion.class.getResourceAsStream("pickleflow-version.properties")) {
            if (in == null) {
                return "dev";
            }
            Properties properties = new Properties();
            properties.load(in);
            String version = properties.getProperty("version");
            return version == null || version.isBlank() ? "dev" : version.strip();
        } catch (IOException e) {
            return "dev";
        }
    }
}
