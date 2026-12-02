plugins {
    id("turingfix.java-library")
}

description = "TuringFix core runtime: off-heap buffers, rings, clocks, decimals"

dependencies {
    testImplementation(project(":turingfix-testkit"))
}
