plugins {
    id("flashfix.java-library")
    `java-test-fixtures`
    alias(libs.plugins.jmh)
}

description = "FIX dictionaries: IR model, QuickFIX XML and Orchestra loaders, validation tables"

dependencies {
    api(project(":flashfix-core"))
    api(project(":flashfix-tagvalue"))
    testImplementation(project(":flashfix-testkit"))
    testImplementation(testFixtures(project(":flashfix-tagvalue")))
    jmh(testFixtures(project(":flashfix-tagvalue")))
}

jmh {
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}
