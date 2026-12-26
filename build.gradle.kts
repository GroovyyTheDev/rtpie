plugins {
    java
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

group = "dev.rtpie"
version = property("pluginVersion") as String

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.helpch.at/releases/")
    maven("https://maven.enginehub.org/repo/")
    maven("https://repo.william278.net/releases")
    maven("https://repo.glaremasters.me/repository/towny/")
    maven("https://repo.glaremasters.me/repository/bloodshot/")
    maven("https://jitpack.io")
}

dependencies {
    // the oldest supported version, so nothing newer can be used by accident
    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")

    // plugins that RTPie uses when they are installed
    compileOnly("me.clip:placeholderapi:2.12.3") { isTransitive = false }
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.9") { isTransitive = false }
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.9") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.3.9") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.3.9") { isTransitive = false }
    compileOnly("com.github.TechFortress:GriefPrevention:16.18.4") { isTransitive = false }
    compileOnly("net.william278.huskclaims:huskclaims-bukkit:1.5.10") { isTransitive = false }
    compileOnly("net.william278.husktowns:husktowns-bukkit:3.0") { isTransitive = false }
    compileOnly("com.palmergames.bukkit.towny:towny:0.103.3.1") { isTransitive = false }
    compileOnly("com.github.angeschossen:LandsAPI:7.25.4") { isTransitive = false }
    compileOnly("com.github.Zrips:Residence:6.0.0.1") { isTransitive = false }
    compileOnly("com.griefdefender:api:2.1.1-SNAPSHOT") { isTransitive = false }

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.116.3")
    testImplementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

tasks {
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release = 21
    }

    compileJava {
        // -classfile: HuskClaims' jar carries annotations javac cannot resolve, 115 warnings about someone else's code
        options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-classfile", "-Werror"))
    }

    processResources {
        val properties = mapOf("version" to project.version)
        inputs.properties(properties)
        filesMatching("plugin.yml") { expand(properties) }
    }

    test {
        useJUnitPlatform()
        // MockBukkit skips a test that needs something it does not have, which would go unnoticed
        afterTest(KotlinClosure2({ test: TestDescriptor, result: TestResult ->
            if (result.resultType == TestResult.ResultType.SKIPPED) throw GradleException("$test was skipped")
        }))
    }

    jar {
        from("LICENSE")
        // what it uses of the server has Mojang's names already, so Paper has nothing to remap when it starts
        manifest { attributes("paperweight-mappings-namespace" to "mojang") }
    }

    runServer {
        minecraftVersion("1.21.11")
    }
}
