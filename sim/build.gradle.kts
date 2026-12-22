// SPS-Simulator: OPC-UA-Server, der sich wie die Kuppel-SPS (DB_Ascom) verhält.
// Nur für Entwicklung und automatische Tests – nie Teil des Gateway-JARs, nie auf der Anlage.
plugins {
    java
    application
    alias(libs.plugins.shadow)
}

group = "at.innovametall.orbyx"
version = rootProject.version

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Gateway-Projekt nur für ConfigLoader/PlcConfig: die NodeIds kommen aus derselben config/gateway.yaml
    implementation(project(":"))
    implementation(libs.milo.server)
    implementation(platform(libs.jackson.bom))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.yaml)
    implementation(libs.logback.classic)

    testImplementation(libs.milo.client)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

application {
    mainClass = "at.innovametall.orbyx.sim.SimulatorMain"
}

// Arbeitsverzeichnis = Projektwurzel, damit config/gateway.yaml und sim/sim.yaml gefunden werden
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-parameters"))
}

tasks.test {
    useJUnitPlatform()
    workingDir = rootProject.projectDir
}

tasks.shadowJar {
    archiveBaseName = "kuppel-sim"
    archiveClassifier = "all"
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    filesNotMatching(listOf("META-INF/services/**", "META-INF/*.kotlin_module")) {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
