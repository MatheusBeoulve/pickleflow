package tck.patterns;

import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Transpose;
import io.github.pickleflow.glue.annotation.api.When;

/** Steps whose pattern or parameters do not fit. */
public class PatternSteps {

    @Given("  ")
    public void blank() {}

    @Given(value = "^(unclosed$", patternKind = StepType.PatternKind.REGEX)
    public void unclosed(String value) {}

    @Given("{int} and {int} apples")
    public void tooFew(int apples) {}

    @When("a thread {}")
    public void thread(Thread thread) {}

    @When("a thread is given")
    public void block(Thread thread) {}

    @When("a transposed note is given")
    public void transposedNote(@Transpose DocString note) {}

    @When("a transposed thread is given")
    public void transposedThread(@Transpose Thread thread) {}
}
