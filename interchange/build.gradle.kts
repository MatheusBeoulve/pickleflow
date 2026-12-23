plugins {
    id("pickleflow.library-conventions")
    `java-test-fixtures`
}

description = "Language-neutral interchange formats between PickleFlow producers, runners and tools: JSON schemas and their codecs."

dependencies {
    testImplementation(libs.json.schema.validator)
}

// Run events written as data, for the tests of the modules that report runs: theirs, not published.
val javaComponent = components["java"] as AdhocComponentWithVariants
javaComponent.withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
javaComponent.withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
