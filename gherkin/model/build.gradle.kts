plugins {
    id("pickleflow.library-conventions")
    `java-test-fixtures`
}

description = "Pure Extended Gherkin data model, schemas, dialects, value syntax, query language, and portable vocabulary codec."

dependencies {
    testImplementation(libs.json.schema.validator)
}

// Tag types written as data, for the tests of the modules that parse, check and edit tagged features: theirs, not
// published.
val javaComponent = components["java"] as AdhocComponentWithVariants
javaComponent.withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
javaComponent.withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
