package tck.cucumberproblems;

import io.cucumber.java.After;
import io.cucumber.java.BeforeAll;
import io.cucumber.java.Before;
import io.cucumber.java.DataTableType;
import io.cucumber.java.DocStringType;
import io.cucumber.java.ParameterType;
import io.cucumber.java.en.Given;

/** Cucumber glue the dialect, and the shared rules, refuse. */
public class CukeProblemSteps {

    @Given("a cucumber(s) with optional text")
    public void optional() {}

    @Before("@a and")
    public void badTagExpression() {}

    @After
    public void wrongParameter(String scenario) {}

    @BeforeAll
    public void notStatic() {}

    @ParameterType("x")
    public void returnsNothing(String raw) {}

    @ParameterType("(\\d)-(\\d)")
    public Integer tooFewGroups(String first, String second, String third) {
        return 0;
    }

    @DataTableType
    public String fromNumber(int raw) {
        return "";
    }

    @DocStringType
    public String fromTwo(String one, String two) {
        return one;
    }
}
