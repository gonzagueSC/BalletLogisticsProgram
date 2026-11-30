// The web server: serves each studio at <studio>.pointehq.com using the same rules as the desktop app.
plugins {
    application
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(26) }
}

dependencies {
    implementation(project(":"))
    implementation("io.javalin:javalin:7.3.0")
    implementation("org.postgresql:postgresql:42.7.15")
    implementation("com.zaxxer:HikariCP:7.1.0")
    implementation("org.flywaydb:flyway-core:13.13.0")
    implementation("org.flywaydb:flyway-database-postgresql:13.13.0")
    implementation("gg.jte:jte:3.2.5")
}

application {
    mainClass = "server.ServerMain"
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}
