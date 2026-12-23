plugins {
    java
    id("io.github.matheusbeoulve.pickleflow")
}

dependencies {
    implementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:@pickleflow.version@"))
    implementation("io.github.matheusbeoulve.pickleflow:pickleflow-indexer-api")
    implementation("io.github.matheusbeoulve.pickleflow:pickleflow-platform-api")

    testImplementation(project(":loans-testkit"))
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-starter-standalone-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
