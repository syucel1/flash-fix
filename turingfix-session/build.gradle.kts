plugins {
    id("turingfix.java-library")
}

description = "FIX session layer (sans-I/O): logon, heartbeats, sequence numbers, resend and logout"

dependencies {
    api(project(":turingfix-core"))
    api(project(":turingfix-tagvalue"))
    api(project(":turingfix-dictionary"))
    testImplementation(project(":turingfix-testkit"))
    testImplementation(testFixtures(project(":turingfix-tagvalue")))
}
