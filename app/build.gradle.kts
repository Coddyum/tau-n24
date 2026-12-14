plugins {
    id("com.android.application")
}

android {
    namespace = "app.sleepcal"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.sleepcal"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
