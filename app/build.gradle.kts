buildscript {
    configurations.named("classpath") {
        resolutionStrategy.activateDependencyLocking()
    }
}

plugins {
    id("com.android.application") version "9.5.3"
}

android {
    namespace = "org.pmusic.local"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "io.github.jnesew.pmusic"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        debug { signingConfig = null }
    }
}

dependencyLocking {
    lockAllConfigurations()
    lockMode.set(LockMode.STRICT)
}
configurations.configureEach {
    exclude(group = "androidx.profileinstaller", module = "profileinstaller")
    resolutionStrategy.eachDependency {
        val version = requested.version.orEmpty()
        check(!version.contains('+') && !version.startsWith("latest.") &&
            version.firstOrNull() !in listOf('[', '(') && !version.endsWith("-SNAPSHOT", ignoreCase = true)) {
            "Unpinned dependency: ${requested.group}:${requested.name}:$version"
        }
    }
}
dependencies {
    constraints {
        implementation("com.google.guava:guava:33.7.2-android") {
            because("Fixes GHSA-xxph-c9ww-hj94 in the Android runtime variant")
        }
    }
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    testImplementation("junit:junit:4.13.2")
}
