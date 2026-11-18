plugins {
    id("nohorny.java")
}

dependencies {
    api(project(":nohorny-common"))
    implementation(libs.jackson.databind)
    // Provided by the app, the standalone bundles them and the plugin gets them from slf4md and sql4md
    compileOnly(libs.slf4j.api)
    compileOnly(libs.sqlite.jdbc)
    compileOnly(libs.jetbrains.annotations)
}

tasks.processResources {
    val version = version.toString()
    inputs.property("version", version)
    filesMatching("**/version.txt") { expand("version" to version) }
}
