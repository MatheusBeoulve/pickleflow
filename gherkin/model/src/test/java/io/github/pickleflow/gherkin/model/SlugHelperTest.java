package io.github.pickleflow.gherkin.model;

import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SlugHelperTest {

    /**
     * The slug {@link SlugHelper} documents, computed with the JDK's NFD decomposition (which the portable table
     * replaces): marks removed, ASCII whitespace runs as {@code -}, letters and numbers of any script kept.
     */
    private static String reference(String name) {
        String decomposed = Normalizer.normalize(name, Normalizer.Form.NFD);
        StringBuilder slug = new StringBuilder();
        boolean inWhitespace = false;
        for (int i = 0; i < decomposed.length(); ) {
            int codePoint = decomposed.codePointAt(i);
            i += Character.charCount(codePoint);
            if (" \t\n\u000B\f\r".indexOf(codePoint) >= 0) {
                if (!inWhitespace) {
                    slug.append('-');
                }
                inWhitespace = true;
                continue;
            }
            int type = Character.getType(codePoint);
            if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK) {
                continue;
            }
            inWhitespace = false;
            if (Character.isLetter(codePoint) || type == Character.DECIMAL_DIGIT_NUMBER
                    || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER || codePoint == '-') {
                slug.appendCodePoint(Character.toLowerCase(codePoint));
            }
        }
        return slug.toString();
    }

    /** Whether NFD decomposes {@code c} to one base character followed by marks only, the table's domain. */
    private static boolean decomposesToBaseAndMarks(char c) {
        String decomposed = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
        if (decomposed.equals(String.valueOf(c))) {
            return false;
        }
        int base = decomposed.codePointAt(0);
        for (int i = Character.charCount(base); i < decomposed.length(); ) {
            int codePoint = decomposed.codePointAt(i);
            i += Character.charCount(codePoint);
            int type = Character.getType(codePoint);
            if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK
                    && type != Character.ENCLOSING_MARK) {
                return false;
            }
        }
        return true;
    }

    @Test
    void foldsEveryDecomposableBmpCharacterAsNfdDoes() {
        List<String> wrong = new ArrayList<>();
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            if (Character.isSurrogate((char) c) || !decomposesToBaseAndMarks((char) c)) {
                continue;
            }
            String name = String.valueOf((char) c);
            String expected = reference(name);
            String actual = SlugHelper.toSlug(name);
            if (!expected.equals(actual)) {
                wrong.add(String.format("U+%04X: expected '%s' but was '%s'", c, expected, actual));
            }
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    void foldsToBasesOutsideTheBmp() {
        // CJK compatibility ideographs decomposing to supplementary ideographs
        assertThat(SlugHelper.toSlug("𤋮")).isEqualTo(new String(Character.toChars(0x242EE)));
        assertThat(SlugHelper.toSlug("𢡄")).isEqualTo(new String(Character.toChars(0x22844)));
    }

    @Test
    void foldsCharactersAfterTheSupplementaryBases() {
        assertThat(SlugHelper.toSlug("שׁ")).isEqualTo("ש");
        assertThat(SlugHelper.toSlug("פֿ x")).isEqualTo("פ-x");
        assertThat(SlugHelper.toSlug("並")).isEqualTo("並");
    }

    @Test
    void slugsMixedNames() {
        assertThat(SlugHelper.toSlug("Cenário de Pagamento: 2ª via!")).isEqualTo(reference("Cenário de Pagamento: 2ª via!"));
        assertThat(SlugHelper.toSlug("  Ödeme   akışı ")).isEqualTo("-odeme-akısı-");
        assertThat(SlugHelper.toSlug("")).isEmpty();
    }
}
