package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.syntax.QuickFixes.Fix;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Kind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The fixes of values a step or a tag attribute gives that its type does not accept: each value it does. */
final class ValueFixes {

    private ValueFixes() {}

    static List<Fix> replaceStepValue(SyntaxTree tree, Diagnostic diagnostic) {
        Map<String, String> a = diagnostic.arguments();
        String value = a.getOrDefault("value", "");
        String sample = a.getOrDefault("sample", "");
        // an outline step's problem is at the step, for a row's value; that is fixed in the row
        if (sample.isEmpty() || !tree.text().substring(diagnostic.offset(), diagnostic.end()).equals(value)) {
            return List.of();
        }
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("value", value);
        arguments.put("parameterType", a.getOrDefault("parameterType", ""));
        arguments.put("sample", sample);
        return List.of(new Fix(Kind.REPLACE_STEP_VALUE, arguments, diagnostic,
                List.of(TextEdit.replace(diagnostic.offset(), diagnostic.end(), sample)), false));
    }

    // ------------------------------------------------------------------------------------------------
    // META_TAG_ATTRIBUTE_INVALID
    // ------------------------------------------------------------------------------------------------

    /** How many constants of an enum are offered at most. */
    private static final int MAX_CONSTANTS = 10;

    /**
     * Replaces an enum attribute's value with its constants: those like the value first, the one most like it
     * preferred when no other is as like it, then the others as the enum declares them. A value written in quotes
     * keeps its quotes; one written any other way, such as a variable, is left alone.
     */
    static List<Fix> replaceAttributeValue(SyntaxTree tree, Diagnostic diagnostic) {
        List<String> allowed = diagnostic.list("allowed");
        String found = diagnostic.arguments().getOrDefault("found", "");
        String written = tree.text().substring(diagnostic.offset(), diagnostic.end());
        int from;
        int to;
        if (written.equals(found)) {
            from = diagnostic.offset();
            to = diagnostic.end();
        } else if (written.length() >= 2 && (written.charAt(0) == '"' || written.charAt(0) == '\'')
                && written.charAt(written.length() - 1) == written.charAt(0)
                && written.substring(1, written.length() - 1).equals(found)) {
            from = diagnostic.offset() + 1;
            to = diagnostic.end() - 1;
        } else {
            return List.of();
        }
        if (allowed.isEmpty() || found.isEmpty()) {
            return List.of();
        }
        List<NameSimilarity.CandidateMatch> raw = new ArrayList<>();
        for (String constant : allowed) {
            NameSimilarity.addCandidateMatch(raw, found, constant, false);
        }
        List<NameSimilarity.CandidateMatch> close = NameSimilarity.topMatches(raw, found, true);
        Set<String> offered = new LinkedHashSet<>();
        close.forEach(match -> offered.add(match.candidate()));
        for (String constant : allowed) {
            if (offered.size() == MAX_CONSTANTS) {
                break;
            }
            if (!constant.equals(found)) {
                offered.add(constant);
            }
        }
        String tag = diagnostic.arguments().getOrDefault("tag", "");
        String attribute = diagnostic.arguments().getOrDefault("attribute", "");
        List<Fix> fixes = new ArrayList<>(offered.size());
        for (String constant : offered) {
            boolean preferred = fixes.isEmpty() && !close.isEmpty()
                    && NameSimilarity.isUnambiguousBest(close.getFirst(), close);
            fixes.add(new Fix(Kind.REPLACE_ATTRIBUTE_VALUE,
                    Diagnostic.argumentMap("tag", tag, "attribute", attribute, "from", found, "to", constant),
                    diagnostic, List.of(TextEdit.replace(from, to, constant)), preferred));
        }
        return List.copyOf(fixes);
    }
}
