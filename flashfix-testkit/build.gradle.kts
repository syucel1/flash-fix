plugins {
    id("flashfix.java-library")
}

description = "Test support shared by all FlashFix modules (allocation checks, arch rules)"

dependencies {
    api(project(":flashfix-core"))
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    api(libs.archunit)
}
