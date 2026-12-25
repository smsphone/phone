import java.util.Properties

// Ключ подписи релизов: keystore.properties в корне проекта (в git не попадает).
// Без него релиз не собирается; для пробной локальной сборки debug-ключом: -PallowDebugSigning=true.
val releaseKeys = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
val allowDebugSigning = providers.gradleProperty("allowDebugSigning").orNull == "true"

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.phoneapps.calls"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.phoneapps.calls"
        minSdk = 29
        targetSdk = 35
        versionCode = 44
        versionName = "0.16.0"
        // Откуда «Телефон» берёт свои обновления: GitHub-репозиторий «владелец/имя» (gradle.properties: updateRepo=...).
        buildConfigField("String", "UPDATE_REPO", "\"" + (project.findProperty("updateRepo")?.toString() ?: "") + "\"")
    }
    signingConfigs {
        if (releaseKeys != null) create("release") {
            storeFile = file(releaseKeys.getProperty("storeFile"))
            storePassword = releaseKeys.getProperty("storePassword")
            keyAlias = releaseKeys.getProperty("keyAlias")
            keyPassword = releaseKeys.getProperty("keyPassword")
        }
    }


    buildTypes {
        debug {
            buildConfigField("boolean", "DEMO", "false")
        }
        release {
            buildConfigField("boolean", "DEMO", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Оба приложения подписаны одним ключом: их связь (сведения о номерах, звонки для ПК) — по разрешению уровня signature.
            signingConfig = when {
                releaseKeys != null -> signingConfigs.getByName("release")
                allowDebugSigning -> signingConfigs.getByName("debug")
                else -> null
            }
        }
        // Демо для снимков экрана в README: вымышленные контакты, звонки и SMS вместо настоящих (BuildConfig.DEMO),
        // свой applicationId — ставится рядом с настоящим приложением и его не трогает. Манифест: src/demo/AndroidManifest.xml.
        create("demo") {
            initWith(getByName("release"))
            applicationIdSuffix = ".demo"
            versionNameSuffix = "-demo"
            buildConfigField("boolean", "DEMO", "true")
            // Демо не обновляется и не связывается с «Сообщениями»: без ключа релизов подписывается debug-ключом.
            signingConfig = if (releaseKeys != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    // Отдельный APK на процессор: arm64-v8a (почти все телефоны) и armeabi-v7a (старые 32-битные). versionCode у них один,
    // нужный файл обновлялка выбирает по manifest.json (scripts/release.py, update/Updater.kt).
    // TDLib (имена из Telegram) весит 15–22 МБ на процессор, поэтому общего APK нет. Для эмулятора добавить "x86_64".
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a"); isUniversalApk = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // BuildConfig.DEBUG нужен для StrictMode (только в debug-сборке).
    // aidl: IVolteService — служба Shizuku для VoLTE (volte/).
    buildFeatures { compose = true; buildConfig = true; aidl = true }
    // libtdjni.so хранится в APK сжатой (APK меньше примерно на 12 МБ), при установке распаковывается.
    packaging { jniLibs { useLegacyPackaging = true } }
    // Слои офлайн-базы читаются напрямую из APK (memory-map), поэтому не сжимаются.
    androidResources { noCompress += listOf("bin") }
    // Старые замечания lint записаны в lint-baseline.xml; новые ошибки останавливают сборку (в т.ч. lintVital при assembleRelease).
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkReleaseBuilds = true
    }
}

// Релиз без ключа подписи — ошибка, а не неподписанный или debug-APK.
gradle.taskGraph.whenReady {
    if (releaseKeys == null && !allowDebugSigning && allTasks.any { it.project == project && Regex("^(package|sign)Release").containsMatchIn(it.name) })
        throw GradleException("Нет keystore.properties в корне проекта: релиз не подписать. Для пробной сборки debug-ключом добавьте -PallowDebugSigning=true")
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // TDLib 1.8.56 — официальная библиотека Telegram (BSL-1.0), сборка tdlibx/td с JitPack: libtdjni.so + TdApi/Client.
    // https://github.com/tdlibx/td, тег 1.8.56 (коммит 77439c09d3), SHA-256 AAR 0ad84491ddc56aa8d7055371fdbae992e83a552a58738e26ab8d779a3676090a
    implementation("com.github.tdlibx:td:1.8.56")
    // VoLTE без root (volte/): Shizuku API (Apache-2.0) и HiddenApiBypass (Apache-2.0) — для системного overrideConfig.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
