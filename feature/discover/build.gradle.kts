plugins {
    alias(libs.plugins.orca.android.feature)
}

android {
    namespace = "com.orcamobile.feature.discover"
}

dependencies {
    // Reading MakerWorld's print-profile answers.
    implementation(libs.kotlinx.serialization.json)
}
