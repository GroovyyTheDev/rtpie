// A plugin that measures RTPie on a real server. It is a development tool and never part of the release.
plugins {
    java
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.helpch.at/releases/")
}

dependencies {
    compileOnly(project(":"))
    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:2.12.3") { isTransitive = false }
}

java.toolchain.languageVersion = JavaLanguageVersion.of(21)

tasks.compileJava {
    options.encoding = "UTF-8"
    options.release = 21
}

tasks.jar {
    archiveFileName = "RTPieBench.jar"
}
