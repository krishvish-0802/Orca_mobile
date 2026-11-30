plugins {
    alias(libs.plugins.orca.android.library)
    alias(libs.plugins.orca.hilt)
}

android {
    namespace = "com.orcamobile.core.background"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:domain"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlinx.coroutines.test)
}
