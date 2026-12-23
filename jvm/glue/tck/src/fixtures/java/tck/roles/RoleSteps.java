package tck.roles;

import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;

/** Methods with more than one role. */
public class RoleSteps {

    /** A converter and a step at once: GLUE_METHOD_ROLES. */
    @ParameterType(value = "{code}", regexps = "[A-Z]+")
    @Given("a code {string}")
    public String code(String raw) {
        return raw;
    }

    /** Two converters at once: CONVERTER_ROLES. */
    @ParameterType(value = "{name}", regexps = "\\w+")
    @DocStringType("text")
    public String name(String raw) {
        return raw;
    }
}
