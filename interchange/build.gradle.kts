plugins {
    id("pickleflow.library-conventions")
}

description = "Language-neutral interchange formats between PickleFlow producers, runners and tools: JSON schemas and their codecs."

dependencies {
    testImplementation(libs.json.schema.validator)
}
