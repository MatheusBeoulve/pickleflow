plugins {
    id("pickleflow.java-conventions")
    `java-library`
    id("pickleflow.index")
}

description = "A step library as a team would publish it: bookstore steps, converters and tags with a policy, " +
    "a configurer, a lock and a pool, indexed as @Glue(LIBRARY) glue for other projects (never published)."

pickleflowIndex {
    indexMain.set(true)
}

dependencies {
    api(project(":pickleflow-glue-annotation-api"))
    api(project(":pickleflow-indexer-api"))
    api(project(":pickleflow-platform-api"))
}
