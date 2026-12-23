package io.github.pickleflow.gherkin.api;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GherkinSyntaxExceptionTest {

    private static final URI SOURCE = URI.create("file:/features/checkout.feature");

    @Test
    void reportsTheFirstIssueAndCountsTheOthers() {
        GherkinSyntaxException e = new GherkinSyntaxException(SOURCE, List.of(
                new GherkinSyntaxException.Issue("ROW_NOT_CLOSED", 4, 7, "Close the row with |"),
                new GherkinSyntaxException.Issue("SYNTAX", 9, 0, "Unexpected text")));

        assertThat(e.getMessage()).isEqualTo(SOURCE + ":4: Close the row with | (and 1 more)");
        assertThat(e.source()).isEqualTo(SOURCE);
        assertThat(e.line()).isEqualTo(4);
        assertThat(e.column()).isEqualTo(7);
        assertThat(e.issues()).hasSize(2);
    }

    @Test
    void singleProblemConstructorsUseTheSyntaxCode() {
        GherkinSyntaxException lineOnly = new GherkinSyntaxException(null, 3, "Bad line");
        GherkinSyntaxException located = new GherkinSyntaxException(null, 3, -2, "Bad column");

        assertThat(lineOnly.getMessage()).isEqualTo("line 3: Bad line");
        assertThat(lineOnly.issues()).containsExactly(new GherkinSyntaxException.Issue("SYNTAX", 3, 0, "Bad line"));
        assertThat(located.column()).isZero();
        assertThat(located.source()).isNull();
    }

    @Test
    void rejectsNoIssuesAndNullIssues() {
        assertThatThrownBy(() -> new GherkinSyntaxException(SOURCE, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GherkinSyntaxException(SOURCE, Arrays.asList(
                new GherkinSyntaxException.Issue("SYNTAX", 1, 1, "x"), null)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new GherkinSyntaxException.Issue(null, 1, 1, "x"))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void keepsItsIssuesAfterLaterChangesToTheGivenList() {
        List<GherkinSyntaxException.Issue> issues = new ArrayList<>();
        issues.add(new GherkinSyntaxException.Issue("SYNTAX", 1, 1, "x"));
        GherkinSyntaxException e = new GherkinSyntaxException(null, issues);

        issues.clear();

        assertThat(e.issues()).hasSize(1);
    }

    @Test
    void survivesSerializationWithEveryIssue() throws Exception {
        GherkinSyntaxException original = new GherkinSyntaxException(SOURCE, List.of(
                new GherkinSyntaxException.Issue("ROW_NOT_CLOSED", 4, 7, "Close the row with |"),
                new GherkinSyntaxException.Issue("SYNTAX", 9, 0, "Unexpected text")));

        GherkinSyntaxException copy = roundTrip(original);

        assertThat(copy.getMessage()).isEqualTo(original.getMessage());
        assertThat(copy.source()).isEqualTo(SOURCE);
        assertThat(copy.line()).isEqualTo(4);
        assertThat(copy.column()).isEqualTo(7);
        assertThat(copy.issues()).isEqualTo(original.issues());
    }

    private static GherkinSyntaxException roundTrip(GherkinSyntaxException e) throws IOException,
            ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(e);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (GherkinSyntaxException) in.readObject();
        }
    }
}
