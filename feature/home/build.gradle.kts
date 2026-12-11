plugins {
    alias(libs.plugins.orca.android.feature)
}

android {
    namespace = "com.orcamobile.feature.home"
}

dependencies {
    // The plate drawn behind the home screen.
    implementation(project(":core:viewport"))
}
