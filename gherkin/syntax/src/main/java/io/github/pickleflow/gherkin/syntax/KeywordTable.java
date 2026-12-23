package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The keywords of one dialect, ready for matching the start of a line, longest first across every kind.
 */
final class KeywordTable {

    record Entry(String word, TokenKind kind, char firstLower, boolean endsWithNonLetterOrDigit) {
        int length() {
            return word.length();
        }
    }

    private static final Entry STAR = new Entry("*", TokenKind.STAR_KEYWORD, '*', true);

    private final Entry[] headers;
    private final Entry[] steps;

    KeywordTable(GherkinDialect dialect) {
        List<Entry> headerList = new ArrayList<>();
        add(headerList, dialect.featureKeywords(), TokenKind.FEATURE_KEYWORD);
        add(headerList, dialect.ruleKeywords(), TokenKind.RULE_KEYWORD);
        add(headerList, dialect.backgroundKeywords(), TokenKind.BACKGROUND_KEYWORD);
        add(headerList, dialect.scenarioKeywords(), TokenKind.SCENARIO_KEYWORD);
        add(headerList, dialect.scenarioOutlineKeywords(), TokenKind.SCENARIO_OUTLINE_KEYWORD);
        add(headerList, dialect.examplesKeywords(), TokenKind.EXAMPLES_KEYWORD);
        headerList.sort(Comparator.comparingInt(Entry::length).reversed());
        this.headers = headerList.toArray(Entry[]::new);

        List<Entry> stepList = new ArrayList<>();
        add(stepList, dialect.givenKeywords(), TokenKind.keywordOf(StepKeyword.GIVEN));
        add(stepList, dialect.whenKeywords(), TokenKind.keywordOf(StepKeyword.WHEN));
        add(stepList, dialect.thenKeywords(), TokenKind.keywordOf(StepKeyword.THEN));
        add(stepList, dialect.andKeywords(), TokenKind.keywordOf(StepKeyword.AND));
        add(stepList, dialect.butKeywords(), TokenKind.keywordOf(StepKeyword.BUT));
        stepList.sort(Comparator.comparingInt(Entry::length).reversed());
        this.steps = stepList.toArray(Entry[]::new);
    }

    /** {@code Keyword: name}, when the trimmed line opens with a header keyword directly followed by a colon. */
    @Nullable Entry header(CharSequence buffer, int start, int end) {
        int len = end - start;
        if (len <= 0) {
            return null;
        }
        char firstLower = Character.toLowerCase(buffer.charAt(start));
        for (Entry entry : headers) {
            int wordLen = entry.word().length();
            if (entry.firstLower() == firstLower && len > wordLen && buffer.charAt(start + wordLen) == ':'
                    && startsWithIgnoreCase(buffer, start, entry.word())) {
                return entry;
            }
        }
        return null;
    }

    /**
     * {@code Keyword text}, when the trimmed line opens with a step keyword (or {@code *}) that ends the word: it is
     * followed by whitespace or the end of the line, or itself ends with a non-letter ({@code qu'}).
     */
    @Nullable Entry step(CharSequence buffer, int start, int end) {
        int len = end - start;
        if (len <= 0) {
            return null;
        }
        char first = buffer.charAt(start);
        if (first == '*' && (len == 1 || buffer.charAt(start + 1) == ' ' || buffer.charAt(start + 1) == '\t')) {
            return STAR;
        }
        char firstLower = Character.toLowerCase(first);
        for (Entry entry : steps) {
            int wordLen = entry.word().length();
            if (entry.firstLower() == firstLower && len >= wordLen
                    && startsWithIgnoreCase(buffer, start, entry.word())
                    && (len == wordLen || entry.endsWithNonLetterOrDigit()
                            || Character.isWhitespace(buffer.charAt(start + wordLen)))) {
                return entry;
            }
        }
        return null;
    }

    private static boolean startsWithIgnoreCase(CharSequence buffer, int start, String word) {
        for (int i = 1; i < word.length(); i++) {
            if (Character.toLowerCase(buffer.charAt(start + i)) != Character.toLowerCase(word.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static void add(List<Entry> table, List<String> words, TokenKind kind) {
        for (String word : words) {
            String keyword = word.strip();
            if (!keyword.isEmpty() && !keyword.equals("*")) {
                boolean endsWithNonLetterOrDigit = !Character.isLetterOrDigit(keyword.charAt(keyword.length() - 1));
                table.add(new Entry(keyword, kind, Character.toLowerCase(keyword.charAt(0)), endsWithNonLetterOrDigit));
            }
        }
    }
}
