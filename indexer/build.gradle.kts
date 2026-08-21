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
    implementation(project(":resolver"))
    testImplementation(kotlin("test"))
}

application {
    mainClass.set("dev.cockpit.bom.indexer.MainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

tasks.test {
    useJUnitPlatform()
}
