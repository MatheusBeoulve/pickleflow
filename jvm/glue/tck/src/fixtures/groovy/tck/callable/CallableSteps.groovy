package tck.callable

import io.github.pickleflow.glue.annotation.api.Given

/** Glue methods nothing can call: GLUE_METHOD_NOT_CALLABLE. */
class CallableSteps {

    @Given('a private step')
    private void hidden() {}

    /** A class nothing outside can reach. */
    private static class Hidden {

        @Given('a step in a private class')
        void inside() {}
    }

    /** A class needing an instance of its enclosing class. */
    class Inner {

        @Given('a step in an inner class')
        void inner() {}
    }

    /** An abstract class has no instance of its own. */
    abstract static class Partial {

        @Given('a step in an abstract class')
        void partial() {}
    }
}
