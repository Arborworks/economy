// medieval-economy: a coin purse and a coin item for arbor, built on its public API only. Same compiler rules as
// arbor: --release 21, -Xlint:all -Werror, reproducible jar. No third-party dependencies.
plugins { java }

sourceSets {
    main {
        java.setSrcDirs(listOf("src"))
        resources.setSrcDirs(listOf("resources"))
    }
    test {
        java.setSrcDirs(emptyList<String>())
        resources.setSrcDirs(emptyList<String>())
    }
}

// Substituted by the included arbor build (settings.gradle.kts).
dependencies { compileOnly("dev.danielstephenson.arbor:api") }

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.jar {
    archiveFileName.set("medieval-economy.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
