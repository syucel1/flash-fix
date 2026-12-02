plugins {
    id("turingfix.java-library")
    alias(libs.plugins.jmh)
    alias(libs.plugins.jcstress)
}

description = "TuringFix core runtime: off-heap buffers, rings, clocks, decimals"

dependencies {
    testImplementation(project(":turingfix-testkit"))
}

jmh {
    // -prof gc: every core benchmark should report ~0 B/op
    profilers.add("gc")
    jmhVersion.set(libs.versions.jmh)
}

jcstress {
    jcstressDependency = "org.openjdk.jcstress:jcstress-core:${libs.versions.jcstress.get()}"
    mode = "quick"
}
