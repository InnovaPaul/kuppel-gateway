plugins {
    java
    application
    alias(libs.plugins.shadow)
}

group = "at.innovametall.orbyx"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // OPC UA Client (Eclipse Milo, EPL 2.0)
    implementation(libs.milo.client)
    // REST-Server für die Alpaca-API
    implementation(libs.javalin)
    // MQTT
    implementation(libs.paho.mqtt)
    // Konfiguration (YAML) und JSON
    implementation(platform(libs.jackson.bom))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.yaml)
    // Logging (SLF4J-API kommt transitiv mit)
    implementation(libs.logback.classic)

    // Tests laufen gegen den SPS-Simulator im selben Prozess (Regel 5: nie gegen die echte SPS)
    testImplementation(project(":sim"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

application {
    mainClass = "at.innovametall.orbyx.GatewayMain"
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-parameters"))
}

tasks.test {
    useJUnitPlatform()
}

// Version im Manifest: das Gateway zeigt sie in Log und Weboberfläche an
tasks.jar {
    manifest {
        attributes("Implementation-Title" to "Orbyx Kuppel-Gateway", "Implementation-Version" to project.version)
    }
}

// Ein einzelnes ausführbares JAR für den systemd-Dienst: build/libs/kuppel-gateway-<version>-all.jar
tasks.shadowJar {
    archiveClassifier = "all"
    // Service-Dateien (Jetty, Milo, Security-Provider) aller JARs zusammenführen statt verwerfen;
    // alle übrigen Duplikate wie gewohnt ausschließen.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    filesNotMatching(listOf("META-INF/services/**", "META-INF/*.kotlin_module")) {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
