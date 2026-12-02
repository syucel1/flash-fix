plugins {
    id("turingfix.java-library")
    `java-test-fixtures`
    alias(libs.plugins.jmh)
}

description = "FIX dictionaries: IR model, QuickFIX XML and Orchestra loaders, validation tables"

dependencies {
    api(project(":turingfix-core"))
    api(project(":turingfix-tagvalue"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(testFixtures(project(":turingfix-tagvalue")))
    jmh(testFixtures(project(":turingfix-tagvalue")))
}

jmh {
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}
