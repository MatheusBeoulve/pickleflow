package io.github.pickleflow.cli.workspace;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShellCommandsTest {

    @Test
    void quoteForShellMakesPosixValuesSingleWordsAndRejectsUnsafeWindowsValues() {
        assertThat(ShellCommands.quoteForShell("a b", false)).isEqualTo("'a b'");
        assertThat(ShellCommands.quoteForShell("it's", false)).isEqualTo("'it'\\''s'");
        assertThat(ShellCommands.quoteForShell("a b", true)).isEqualTo("\"a b\"");
        assertThatThrownBy(() -> ShellCommands.quoteForShell("a%b", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cmd.exe");
    }

    @Test
    void aWindowsValueEndingInBackslashesStaysOneArgument() {
        assertThat(ShellCommands.quoteForShell("C:\\work\\", true)).isEqualTo("\"C:\\work\\\\\"");
        for (String value : List.of("C:\\work\\", "a\\\\", "\\", "C:\\my work\\billing", "@smoke and not @wip", "")) {
            String commandLine = "gradlew.bat test " + ShellCommands.quoteForShell(value, true) + " --info";
            assertThat(windowsArguments(commandLine)).as(commandLine)
                    .containsExactly("gradlew.bat", "test", value, "--info");
        }
    }

    /**
     * Splits {@code commandLine} into arguments as the Microsoft C runtime does: 2n backslashes then a quote are n
     * backslashes and a quote that opens or closes, 2n+1 are n and a literal quote, and backslashes before anything
     * else are themselves.
     */
    private static List<String> windowsArguments(String commandLine) {
        List<String> arguments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        int i = 0;
        while (i < commandLine.length()) {
            char c = commandLine.charAt(i);
            if (c == '\\') {
                int backslashes = 0;
                while (i < commandLine.length() && commandLine.charAt(i) == '\\') {
                    backslashes++;
                    i++;
                }
                if (i < commandLine.length() && commandLine.charAt(i) == '"') {
                    current.append("\\".repeat(backslashes / 2));
                    if (backslashes % 2 == 1) {
                        current.append('"');
                        i++;
                    }
                } else {
                    current.append("\\".repeat(backslashes));
                }
                started = true;
            } else if (c == '"') {
                quoted = !quoted;
                started = true;
                i++;
            } else if (c == ' ' && !quoted) {
                if (started) {
                    arguments.add(current.toString());
                    current.setLength(0);
                    started = false;
                }
                i++;
            } else {
                current.append(c);
                started = true;
                i++;
            }
        }
        if (started) {
            arguments.add(current.toString());
        }
        return arguments;
    }
}
