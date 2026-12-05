buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("com.gradleup.shadow:shadow-gradle-plugin:8.3.0")
    }
}

plugins {
    java
}

apply(plugin = "com.gradleup.shadow")

group = "testylemonad"
version = "1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.1-R0.1-SNAPSHOT")
}

tasks {
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release.set(21)
    }

    build {
        dependsOn(named("shadowJar"))
    }

    named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
        archiveClassifier.set("") 
    }
}

tasks.register<Copy>("copyToServer") {
    dependsOn(tasks.named("shadowJar"))
    from(tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar").get().archiveFile)
    into("C:/Plugins/plugins") 
}

tasks.build {
    finalizedBy("copyToServer")
}