package tck.roles;

import io.github.pickleflow.glue.annotation.api.ParameterType;

/** A converter of PickleFlow's and of Cucumber's at once: CONVERTER_ROLES. */
public class CucumberRoleSteps {

    @ParameterType(value = "{color}", regexps = "red|blue")
    @io.cucumber.java.ParameterType("red|blue")
    public String color(String raw) {
        return raw;
    }
}
