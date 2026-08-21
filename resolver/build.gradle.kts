plugins {
    kotlin("jvm") version "2.4.0"
    application
}

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    implementation(project(":scanner-core"))
    implementation("org.postgresql:postgresql:42.7.7")
    testImplementation(kotlin("test"))
    testImplementation(testFixtures(project(":scanner-core")))
}

application {
    mainClass.set("dev.cockpit.bom.resolver.MainKt")
}

tasks.test {
    useJUnitPlatform()
}
