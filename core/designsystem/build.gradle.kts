plugins {
    alias(libs.plugins.orca.android.library)
    alias(libs.plugins.orca.android.compose)
}

android {
    namespace = "com.orcamobile.core.designsystem"
}

dependencies {
    implementation(libs.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.haze)
}
