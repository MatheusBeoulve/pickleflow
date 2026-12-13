package io.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Ranks the names an unknown one may have meant, by Optimal String Alignment distance. */
final class NameSimilarity {

    /** How many names are suggested at most. */
    private static final int MAX_RENAME_SUGGESTIONS = 3;

    private NameSimilarity() {}

    record CandidateMatch(String candidate, int distance, boolean alias, int caseDiff) {}

    static void addCandidateMatch(List<CandidateMatch> out, String unknown, String candidate,
                                          boolean alias) {
        if (alias ? candidate.equalsIgnoreCase(unknown) : candidate.equals(unknown)) {
            return;
        }
        String lowerUnknown = unknown.toLowerCase(Locale.ROOT);
        String lowerCandidate = candidate.toLowerCase(Locale.ROOT);
        int maxLen = Math.max(lowerUnknown.length(), lowerCandidate.length());
        int distance = damerauLevenshtein(lowerUnknown, lowerCandidate);
        int limit = maxLen <= 3 ? 1 : (maxLen <= 5 ? 2 : Math.min(3, maxLen / 2));
        if (distance == 0 || (distance < maxLen && distance <= limit)) {
            int caseDiff = candidate.equals(unknown) ? 0 : 1;
            out.add(new CandidateMatch(candidate, distance, alias, caseDiff));
        }
    }

    static List<CandidateMatch> topMatches(List<CandidateMatch> raw, String unknown, boolean caseSensitive) {
        if (raw.isEmpty()) {
            return List.of();
        }
        List<CandidateMatch> sorted = new ArrayList<>(raw);
        sorted.sort(Comparator.comparingInt(CandidateMatch::distance)
                .thenComparingInt(m -> m.alias() ? 1 : 0)
                .thenComparingInt(CandidateMatch::caseDiff)
                .thenComparing(CandidateMatch::candidate));
        List<CandidateMatch> unique = new ArrayList<>(MAX_RENAME_SUGGESTIONS);
        Set<String> seen = new LinkedHashSet<>();
        for (CandidateMatch match : sorted) {
            if (caseSensitive ? match.candidate().equals(unknown) : match.candidate().equalsIgnoreCase(unknown)) {
                continue;
            }
            String dedupKey = caseSensitive ? match.candidate() : match.candidate().toLowerCase(Locale.ROOT);
            if (seen.add(dedupKey)) {
                unique.add(match);
                if (unique.size() == MAX_RENAME_SUGGESTIONS) {
                    break;
                }
            }
        }
        return unique;
    }

    static boolean isUnambiguousBest(CandidateMatch best, List<CandidateMatch> ranked) {
        if (best.distance() > 2) {
            return false;
        }
        return ranked.size() == 1 || best.distance() < ranked.get(1).distance();
    }

    private static int damerauLevenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) {
            return m;
        }
        if (m == 0) {
            return n;
        }
        int[] prevPrev = new int[m + 1];
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                char cb = b.charAt(j - 1);
                int cost = ca == cb ? 0 : 1;
                int val = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    val = Math.min(val, prevPrev[j - 2] + 1);
                }
                curr[j] = val;
            }
            int[] tmp = prevPrev;
            prevPrev = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }
}
