plugins { id("kotlin-subproject") }

dependencies {
    compileOnly(project(":deps"))
    testImplementation(testFixtures(project(":deps")))
}
configurations.runtimeClasspath {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
}