plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
}

// Tests check the category mapping against the class map shipped with the app's YAMNet model.
tasks.test {
    val yamnetDir = rootProject.layout.projectDirectory.dir("app/src/main/assets/yamnet")
    inputs.dir(yamnetDir)
    systemProperty("lunora.yamnetDir", yamnetDir.asFile.absolutePath)
}
