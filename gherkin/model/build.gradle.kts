plugins {
    id("pickleflow.library-conventions")
}

description = "Pure Extended Gherkin data model, schemas, dialects, value syntax, query language, and portable vocabulary codec."

dependencies {
    testImplementation(libs.json.schema.validator)
}
