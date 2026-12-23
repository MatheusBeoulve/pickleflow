plugins {
    id("pickleflow.library-conventions")
    `java-test-fixtures`
}

description = "The contract a dependency-injection framework implements to provide PickleFlow's objects: ObjectContainer and Lifetime."

// An in-memory Lifetime for the tests of modules that build or run execution trees: theirs, not published.
val javaComponent = components["java"] as AdhocComponentWithVariants
javaComponent.withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
javaComponent.withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
