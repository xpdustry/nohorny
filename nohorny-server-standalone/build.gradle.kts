plugins {
    id("nohorny.java")
    application
    alias(libs.plugins.shadow)
}

dependencies {
    implementation(project(":nohorny-server"))
    implementation(libs.jackson.yaml)
    implementation(libs.slf4j.api)
    runtimeOnly(libs.slf4j.simple)
    runtimeOnly(libs.sqlite.jdbc)
}

application {
    mainClass = "com.xpdustry.nohorny.server.standalone.NoHornyStandalone"
    // SQLite loads its native library
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

tasks.shadowJar {
    archiveFileName = "${project.name}.jar"
    from(rootProject.file("LICENSE.md")) { into("META-INF") }
    // The server factory is found through its service file
    mergeServiceFiles()
    // The launcher reads the native access from the manifest
    manifest.attributes("Enable-Native-Access" to "ALL-UNNAMED")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

tasks.named<JavaExec>("run") {
    workingDir = temporaryDir
}
