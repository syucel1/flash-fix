plugins {
    id("turingfix.java-library")
    `java-test-fixtures`
    alias(libs.plugins.jmh)
}

description = "FIX tagvalue (ISO 3531-1) framing, parsing and encoding"

dependencies {
    api(project(":turingfix-core"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(libs.jazzer.junit)
    testFixturesApi(project(":turingfix-core"))
}

jmh {
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}
