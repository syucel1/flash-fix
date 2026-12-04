plugins {
    id("flashfix.java-library")
}

description = "FIX session layer (sans-I/O): logon, heartbeats, sequence numbers, resend and logout"

dependencies {
    api(project(":flashfix-core"))
    api(project(":flashfix-tagvalue"))
    api(project(":flashfix-dictionary"))
    testImplementation(project(":flashfix-testkit"))
    testImplementation(testFixtures(project(":flashfix-tagvalue")))
}
