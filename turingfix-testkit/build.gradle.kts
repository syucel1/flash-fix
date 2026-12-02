plugins {
    id("turingfix.java-library")
}

description = "Test support shared by all TuringFix modules (allocation checks, arch rules)"

dependencies {
    api(project(":turingfix-core"))
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    api(libs.archunit)
}
