plugins {
    kotlin("jvm") version "2.4.0"
    `java-test-fixtures`
}

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    api("org.ow2.asm:asm:9.10.1")

    testImplementation(kotlin("test"))
    testImplementation(testFixtures(project(":scanner-core")))

    testFixturesImplementation("org.ow2.asm:asm:9.10.1")
}

tasks.test {
    useJUnitPlatform()
}
