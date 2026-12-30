package io.github.pickleflow.compat.cucumber.glue.internal;

import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class CucumberRegexGroupsTest {

    @Test
    void anOuterGroupHoldingGroupsPassesItsFirstInnerGroup() {
        String rewritten = CucumberRegexGroups.asCucumberPasses(
                "^this (\\w+)( with key (\\w+))? is published on the ([\\w-]+) topic:$");

        assertThat(rewritten).isEqualTo("^this (\\w+)(?: with key (\\w+))? is published on the ([\\w-]+) topic:$");
        Matcher matcher = Pattern.compile(rewritten).matcher("this user with key userKey is published on the users topic:");
        assertThat(matcher.matches()).isTrue();
        assertThat(matcher.group(2)).isEqualTo("userKey");
    }

    @Test
    void theInnerGroupsAfterTheFirstNoLongerCaptureAndTheFirstKeepsItsOwn() {
        assertThat(CucumberRegexGroups.asCucumberPasses("^((\\d+)-((\\d+)x)) and ((a)|(b))$"))
                .isEqualTo("^(?:(\\d+)-(?:(?:\\d+)x)) and (?:(a)|(?:b))$");
    }

    @Test
    void namedGroupsCountAndLookaroundsAndNonCapturingGroupsDoNot() {
        assertThat(CucumberRegexGroups.asCucumberPasses("^(?<all>a (?<inner>\\w+))(?=x)(?:y)$"))
                .isEqualTo("^(?:a (?<inner>\\w+))(?=x)(?:y)$");
        assertThat(CucumberRegexGroups.asCucumberPasses("^(?<!a)(\\w+)(?<=b)$")).isEqualTo("^(?<!a)(\\w+)(?<=b)$");
    }

    @Test
    void escapedParenthesesClassesAndQuotesAreNoGroups() {
        String regex = "^\\((\\w+)\\) [(](x)[)] \\Q(y)\\E [\\]()] ([_\\-.\\w\\[\\]]*)$";

        assertThat(CucumberRegexGroups.asCucumberPasses(regex)).isEqualTo(regex);
    }

    @Test
    void anExpressionWithABackReferenceIsLeftAsItIs() {
        assertThat(CucumberRegexGroups.asCucumberPasses("^((a)b)\\2$")).isEqualTo("^((a)b)\\2$");
        assertThat(CucumberRegexGroups.asCucumberPasses("^(?<x>(a)b)\\k<x>$")).isEqualTo("^(?<x>(a)b)\\k<x>$");
    }
}
