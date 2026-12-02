plugins {
    id("turingfix.java-library")
    `java-test-fixtures`
}

description = "FIX dictionaries: IR model, QuickFIX XML and Orchestra loaders, validation tables"

dependencies {
    api(project(":turingfix-core"))
    api(project(":turingfix-tagvalue"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(testFixtures(project(":turingfix-tagvalue")))
}
