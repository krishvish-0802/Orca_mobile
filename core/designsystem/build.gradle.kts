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
    // Liquid glass: the backdrop seen through glass, blurred and bent at its edges like a lens.
    implementation(libs.backdrop)
}
