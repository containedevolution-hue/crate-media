plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "org.cratemedia.app"
    compileSdk = 36
    defaultConfig { applicationId="org.cratemedia.app"; minSdk=26; targetSdk=36; versionCode=6; versionName="0.3.2" }
    compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget="17" }
    buildFeatures { compose=true }
    signingConfigs {
        create("release") {
            val path=System.getenv("CRATE_KEYSTORE")
            if(path!=null){storeFile=file(path);storePassword=System.getenv("CRATE_KEY_PASSWORD");keyAlias="crate-media";keyPassword=System.getenv("CRATE_KEY_PASSWORD")}
        }
    }
    buildTypes { getByName("release") { isMinifyEnabled=false; if(System.getenv("CRATE_KEYSTORE")!=null)signingConfig=signingConfigs.getByName("release") } }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
}

tasks.register("exportRuntimeNotices") {
    doLast {
        val output=rootProject.file("../dist/android-artifacts.tsv")
        output.parentFile.mkdirs()
        output.writeText(configurations.getByName("releaseRuntimeClasspath").resolvedConfiguration.resolvedArtifacts.joinToString("\n") {
            listOf(it.moduleVersion.id.group,it.name,it.moduleVersion.id.version,it.file.absolutePath).joinToString("\t")
        })
    }
}
