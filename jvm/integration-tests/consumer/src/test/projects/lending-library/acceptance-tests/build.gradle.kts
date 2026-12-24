plugins {
    java
    id("io.github.pickleflow")
}

dependencies {
    implementation(platform("io.github.pickleflow:pickleflow-bom:@pickleflow.version@"))
    implementation("io.github.pickleflow:pickleflow-gherkin-annotation-api")
    implementation("io.github.pickleflow:pickleflow-platform-api")

    testImplementation(project(":loans-testkit"))
    testImplementation("io.github.pickleflow:pickleflow-starter-standalone-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
