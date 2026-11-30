// The desktop app and the shared rules (registries, reports, migrations), compiled from src/ as before.
plugins {
    java
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(26) }
}

allprojects {
    repositories { mavenCentral() }
    // exact versions are recorded in gradle.lockfile, so builds are repeatable and Dependabot can check them
    dependencyLocking { lockAllConfigurations() }
}

sourceSets {
    main { java.setSrcDirs(listOf("src")) }
    // the backwards-compatibility and studio-isolation checks
    create("compat") {
        java.setSrcDirs(listOf("compat"))
        compileClasspath += sourceSets.main.get().output + configurations.runtimeClasspath.get()
        runtimeClasspath += output + compileClasspath
    }
}

dependencies {
    // same versions as the jars in lib/, so moving the build changes nothing about the app
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.2")
    implementation("com.github.librepdf:openpdf:2.0.3")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

// Old saved data must still open, and studios must stay apart: both run as part of `gradle check`.
listOf("CompatCheck", "StudioIsolationCheck").forEach { check ->
    val task = tasks.register<JavaExec>(check.replaceFirstChar { it.lowercase() }) {
        group = "verification"
        classpath = sourceSets["compat"].runtimeClasspath
        mainClass = check
        args("compat/data-v1")
    }
    tasks.named("check") { dependsOn(task) }
}
