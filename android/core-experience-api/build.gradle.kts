plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:resources"))
    api(project(":inference:api"))
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}
