// The web server: serves each studio at <studio>.pointehq.com using the same rules as the desktop app.
plugins {
    application
    // part of JTE (approved): compiles the page templates at build time, so the server needs no compiler at run time
    id("gg.jte.gradle") version "3.2.5"
}

jte {
    generate() // templates become ordinary Java sources, compiled and packaged with the server
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(26) }
}

dependencies {
    implementation(project(":"))
    implementation("com.github.librepdf:openpdf:2.0.3") // the same version as the app: printing calls it directly
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.2") // the same version as the app: the kiosk API reads and writes JSON
    implementation("io.javalin:javalin:7.3.0")
    implementation("org.postgresql:postgresql:42.7.15")
    implementation("com.zaxxer:HikariCP:7.1.0")
    implementation("org.flywaydb:flyway-core:13.14.0")
    implementation("org.flywaydb:flyway-database-postgresql:13.13.0")
    implementation("gg.jte:jte:3.2.5")
    implementation("io.nayuki:qrcodegen:1.8.0") // MIT; draws the QR codes on tickets
    // approved: sends Javalin's and Jetty's own messages (through SLF4J) to the same java.util.logging log as ours
    runtimeOnly("org.slf4j:slf4j-jdk14:2.0.20")
}

application {
    mainClass = "server.ServerMain"
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

// The server security check: starts a real server with two studios and tries what an attacker would (see the check's
// header). Runs with `gradle check`.
sourceSets {
    create("securityCheck") {
        java.setSrcDirs(listOf("src/check/java"))
        compileClasspath += sourceSets.main.get().output + configurations.runtimeClasspath.get()
        runtimeClasspath += output + compileClasspath
    }
}

val securityCheck = tasks.register<JavaExec>("securityCheck") {
    group = "verification"
    classpath = sourceSets["securityCheck"].runtimeClasspath
    mainClass = "server.ServerSecurityCheck"
    args(rootProject.file("compat/data-v1").path)
    jvmArgs("-Djdk.httpclient.allowRestrictedHeaders=host", "-Dpointehq.server=true", "-Djava.awt.headless=true")
}
tasks.named("check") { dependsOn(securityCheck) }

// The database check: needs TEST_DATABASE_URL, TEST_DATABASE_USER and TEST_DATABASE_PASSWORD (a throwaway schema is
// created and dropped); without them it says it was skipped. Runs with `gradle check`.
val databaseCheck = tasks.register<JavaExec>("databaseCheck") {
    group = "verification"
    classpath = sourceSets["securityCheck"].runtimeClasspath
    mainClass = "server.DatabaseCheck"
    args(rootProject.file("compat/data-v1").path)
    jvmArgs("-Dpointehq.server=true", "-Djava.awt.headless=true")
}
tasks.named("check") { dependsOn(databaseCheck) }
