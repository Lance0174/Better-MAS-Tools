import java.util.Properties
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

// 本地读忽略的 keystore.properties，CI 从 Secrets 注入。发布任务绝不回退调试签名。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun keystoreValue(key: String): String? = System.getenv(mapOf(
    "storeFile" to "ANDROID_KEYSTORE_PATH", "storePassword" to "ANDROID_KEYSTORE_PASSWORD",
    "keyAlias" to "ANDROID_KEY_ALIAS", "keyPassword" to "ANDROID_KEY_PASSWORD"
)[key])?.takeIf { it.isNotBlank() } ?: keystoreProperties.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStoreFile = keystoreValue("storeFile")?.let { rootProject.file(it) }
val hasReleaseSigning = releaseStoreFile?.isFile == true &&
    keystoreValue("storePassword") != null &&
    keystoreValue("keyAlias") != null && keystoreValue("keyPassword") != null

val releaseCertificateSha256 = rootProject.file("signing-certificate.sha256").readText().trim()
val verifyReleaseIdentity = tasks.register("verifyReleaseIdentity") {
    doLast {
        check(hasReleaseSigning) { "发布签名缺失：请提供固定密钥与完整配置，禁止使用临时调试签名" }
        val store = KeyStore.getInstance(releaseStoreFile!!, keystoreValue("storePassword")!!.toCharArray())
        val alias = keystoreValue("keyAlias")!!
        check(store.isKeyEntry(alias)) { "发布密钥别名无效" }
        val certificate = store.getCertificate(alias)
        val actual = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        check(actual == releaseCertificateSha256) { "发布证书与仓库固定指纹不一致，拒绝换签名" }
        logger.lifecycle("Release certificate SHA-256: $actual")
    }
}
tasks.configureEach {
    if (name == "preReleaseBuild") dependsOn(verifyReleaseIdentity)
}

android {
    namespace = "io.github.lance0174.bmat"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.lance0174.bmat"
        minSdk = 29
        targetSdk = 35
        versionCode = 3000
        versionName = "0.3.0-beta.1"
        buildConfigField("String", "RELEASE_CERTIFICATE_SHA256", "\"$releaseCertificateSha256\"")
        ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile!!
                storePassword = keystoreValue("storePassword")
                keyAlias = keystoreValue("keyAlias")
                keyPassword = keystoreValue("keyPassword")
            }
        }
    }

    buildTypes {
        create("e2e") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".e2e"
            matchingFallbacks += "debug"
        }
        getByName("release") {
            isDebuggable = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources { noCompress += listOf("wasm", "whl", "zip") }
    sourceSets.getByName("main").assets.setSrcDirs(listOf(layout.buildDirectory.dir("native-prepared/assets")))
    lint { abortOnError = true }
}

kotlin { jvmToolchain(17) }

chaquopy {
    defaultConfig {
        version = "3.12"
        System.getenv("BMT_BUILD_PYTHON")?.takeIf { it.isNotBlank() }?.let { buildPython(it) }
        pip {
            options("--find-links", layout.buildDirectory.dir("native-prepared/wheels").get().asFile.absolutePath)
            install("-r", rootProject.file("requirements-python.txt").absolutePath)
        }
    }
    sourceSets.getByName("main").setSrcDirs(listOf(layout.buildDirectory.dir("native-prepared/python").get().asFile.path))
}

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    implementation("top.yukonga.miuix.kmp:miuix:0.5.1")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
}
