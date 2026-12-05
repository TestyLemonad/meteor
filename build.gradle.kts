plugins {
    java
}

group = "testylemonad"

// A JSON string keeps version.json a valid, single-line JSON document.
val versionLine = file("version.json").readText().trim()
require(Regex("\"[0-9]+\\.[0-9]+\\.[0-9]+\"").matches(versionLine)) {
    "version.json must contain a JSON string in MAJOR.MINOR.PATCH format"
}
val pluginVersion = versionLine.removeSurrounding("\"")
version = pluginVersion

val paperVersion = providers.gradleProperty("paperVersion").orElse("1.21.1").get()
require(Regex("[0-9]+\\.[0-9]+(?:\\.[0-9]+)?").matches(paperVersion)) {
    "paperVersion must be a Minecraft version, e.g. 1.21.4"
}
val javaVersion = providers.gradleProperty("javaVersion").orElse("21").get().toInt()
require(javaVersion == 21 || javaVersion == 25) { "javaVersion must be 21 or 25" }
val apiVersion = if (paperVersion.startsWith("26.")) paperVersion else "1.21"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Paper 26.x uses numbered builds instead of the older R0.1-SNAPSHOT coordinates.
    val paperApiVersion = if (paperVersion.startsWith("26.")) "$paperVersion.build.+" else "$paperVersion-R0.1-SNAPSHOT"
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(javaVersion))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(javaVersion)
}

tasks.processResources {
    inputs.property("pluginVersion", pluginVersion)
    inputs.property("apiVersion", apiVersion)
    filesMatching("plugin.yml") {
        expand("version" to pluginVersion, "apiVersion" to apiVersion)
    }
}

tasks.jar {
    archiveBaseName.set("Meteor")
    archiveClassifier.set("mc$paperVersion")
}
