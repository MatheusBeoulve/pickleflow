plugins {
    `java-library`
    id("io.github.matheusbeoulve.pickleflow")
}

description = "The loans steps every team's acceptance tests share."

pickleflow {
    // The steps are this module's product: index them for the projects that use the jar.
    indexMain.set(true)
}

dependencies {
    api(project(":loans"))
    api(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:@pickleflow.version@"))
    api("io.github.matheusbeoulve.pickleflow:pickleflow-glue-annotation-api")
    api("io.github.matheusbeoulve.pickleflow:pickleflow-indexer-api")
    api("io.github.matheusbeoulve.pickleflow:pickleflow-platform-api")
}
