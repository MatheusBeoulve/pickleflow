package io.pickleflow.platform;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generates copy-pasteable Java {@code @Given}/{@code @When}/{@code @Then}/{@code @Step} stub snippets for undefined
 * Gherkin steps.
 */
final class StepSnippets {

    private StepSnippets() {}

    static String suggest(StepKeyword keyword, StepNode step) {
        String annotation = switch (keyword) {
            case GIVEN -> "@Given";
            case WHEN -> "@When";
            case THEN -> "@Then";
            case AND, BUT, STAR -> "@Step";
        };
        String text = step.text();
        StringBuilder pattern = new StringBuilder(text.length());
        StringBuilder methodWords = new StringBuilder();
        List<String> params = new ArrayList<>();
        int argIndex = 1;
        int i = 0;

        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '"') {
                int end = findClosingQuote(text, i + 1);
                if (end > i) {
                    pattern.append("{string}");
                    params.add("String arg" + argIndex++);
                    i = end + 1;
                    continue;
                }
            }
            if ((c == '-' || Character.isDigit(c)) && isNumberBoundaryBefore(text, i)) {
                int numEnd = scanNumberEnd(text, i);
                if (numEnd > i) {
                    String numToken = text.substring(i, numEnd);
                    if (numToken.indexOf('.') >= 0) {
                        pattern.append("{double}");
                        params.add("double arg" + argIndex++);
                    } else {
                        pattern.append("{int}");
                        params.add("int arg" + argIndex++);
                    }
                    i = numEnd;
                    continue;
                }
            }
            appendEscaped(pattern, c);
            methodWords.append(Character.isLetterOrDigit(c) ? c : ' ');
            i++;
        }

        if (step.dataTable() != null) {
            params.add("DataTable dataTable");
        }
        if (step.docString() != null) {
            params.add("DocString docString");
        }

        String methodName = toCamelCaseMethodName(methodWords.toString());
        return annotation + "(\"" + pattern + "\")\n"
                + "void " + methodName + "(" + String.join(", ", params) + ") {\n"
                + "    throw new PendingException(\"TODO: implement step\");\n"
                + "}";
    }

    private static int findClosingQuote(String text, int start) {
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                return i;
            }
        }
        return -1;
    }

    private static boolean isNumberBoundaryBefore(String text, int idx) {
        if (idx == 0) {
            return true;
        }
        char prev = text.charAt(idx - 1);
        return !Character.isLetterOrDigit(prev) && prev != '_' && prev != '.';
    }

    private static int scanNumberEnd(String text, int start) {
        int i = start;
        if (text.charAt(i) == '-') {
            i++;
            if (i >= text.length() || !Character.isDigit(text.charAt(i))) {
                return -1;
            }
        }
        while (i < text.length() && Character.isDigit(text.charAt(i))) {
            i++;
        }
        if (i + 1 < text.length() && text.charAt(i) == '.' && Character.isDigit(text.charAt(i + 1))) {
            i++;
            while (i < text.length() && Character.isDigit(text.charAt(i))) {
                i++;
            }
        }
        if (i < text.length()) {
            char next = text.charAt(i);
            if (Character.isLetterOrDigit(next) || next == '_' || next == '.') {
                return -1;
            }
        }
        return i;
    }

    private static void appendEscaped(StringBuilder out, char c) {
        if (c == '\\' || c == '"') {
            out.append('\\');
        }
        out.append(c);
    }

    private static String toCamelCaseMethodName(String raw) {
        String[] parts = raw.trim().split("\\s+", -1);
        StringBuilder name = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            String lower = part.toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                if (!Character.isJavaIdentifierStart(lower.charAt(0))) {
                    name.append("step");
                    name.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
                } else {
                    name.append(lower);
                }
            } else {
                name.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
            }
        }
        return name.isEmpty() ? "step" : name.toString();
    }
}
