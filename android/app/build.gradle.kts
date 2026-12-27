import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}
// Browser release identity: public digest of the explicitly rotated Beta 6 certificate.
// Separate from the paired Harw owner identity below.
val browserBetaSignerSha256 = "8941650b5ecc53c7febd73ae2813e34b186f4aa191551acdf115a20c1b2c56ed"
// The companion's separate release certificate is provisioned in reviewed source.
val harwOwnerCertSha256 = ""
require(harwOwnerCertSha256.isEmpty() ||
    (harwOwnerCertSha256.matches(Regex("[0-9a-f]{64}")) && harwOwnerCertSha256.any { it != '0' }))
val sdkPath = providers.gradleProperty("harwInputs").orNull
val inputs = sdkPath?.let { file(it) }
if (inputs != null) {
    fun verify(path:String,expected:String) {
        val data=inputs.resolve(path).readBytes()
        val actual=MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        check(actual==expected) { "Unverified Harw input: $path" }
    }
    verify("sdk-kotlin.jar","e8055a2de282a8d7fc22faca3fdd83e5c476673a9c6af2815df6fe22b22f93a2")
    verify("java/harw_app_adapter_ffi.kt","1d1483cdbe39d2fc0fcb381e416d0da8888f38ce4b735031aa34040cb5a162e1")
    verify("jni/arm64-v8a/libharw_app_adapter_ffi.so","9e2c0a3a765c823fc9dd989556ff5b26abd4fcb777282b9f251f9a762e3d6e77")
    verify("jna-5.17.0.aar","4dbeffffa665d97ad5aa7eee297531d3c841a86716ab7f774fd6956422b3cf38")
}
android {
    // The local HTML/JS example belongs only to the debug test application.
    sourceSets.getByName("main").assets.setSrcDirs(emptyList<String>())
    // The Binder client requires Android APIs, not a local UniFFI owner.
    sourceSets.getByName("main").java.srcDir("../paired-binder")
    sourceSets.getByName("debug").assets.srcDir("src/main/assets")
    if (inputs!=null) {
        defaultConfig.ndk.abiFilters.add("arm64-v8a")
        sourceSets.getByName("debug").java.srcDir("../optional-adapter")
        sourceSets.getByName("main").apply {
            jniLibs.srcDir(inputs.resolve("jni"))
            assets.srcDir(inputs.resolve("assets"))
        }
        packaging.jniLibs.keepDebugSymbols.add("**/*.so")
    } else {
        sourceSets.getByName("main").java.srcDir("src/noSdk/java")
    }
    if (providers.environmentVariable("HARWBROWSE_CAPTURE_REVISION").isPresent) {
        sourceSets.getByName("test").java.srcDir("../private-capture")
        tasks.withType<Test>().configureEach {
            inputs.property("captureRevision", providers.environmentVariable("HARWBROWSE_CAPTURE_REVISION"))
        }
    }
    namespace = "dev.harwbrowse"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.harwbrowse"
        buildConfigField("String", "HARW_OWNER_CERT_SHA256", "\"$harwOwnerCertSha256\"")
        minSdk = 28
        targetSdk = 35
        versionCode = 16
        versionName = "0.1-beta.6"
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    val privateBeta = providers.gradleProperty("harwPrivateBeta").orNull == "true"
    val releaseSigner = if (privateBeta) {
        val existing = File(requireNotNull(System.getenv("HARWBROWSE_RELEASE_KEYSTORE")) {
            "Set HARWBROWSE_RELEASE_KEYSTORE to the existing release PKCS12 store"
        })
        val passwordFile = File(requireNotNull(System.getenv("HARWBROWSE_RELEASE_PASSWORD_FILE")) {
            "Set HARWBROWSE_RELEASE_PASSWORD_FILE to the local password file"
        })
        check(existing.isFile && existing.length() > 0 && passwordFile.isFile &&
            passwordFile.length() in 1..1024) { "Existing release signing inputs unavailable" }
        val alias = "harwbrowse-release"
        val password = passwordFile.readText().trimEnd('\r', '\n')
        check(password.isNotBlank() && password.none(Char::isISOControl))
        val chars = password.toCharArray()
        val certDigest = try {
            val store = KeyStore.getInstance(existing, chars)
            check(store.isKeyEntry(alias)) { "Browser release key unavailable" }
            val cert = requireNotNull(store.getCertificate(alias))
            MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                .joinToString("") { "%02x".format(it) }
        } finally {
            chars.fill('\u0000')
        }
        check(certDigest == browserBetaSignerSha256) {
            "Browser release signer does not match pinned certificate"
        }
        signingConfigs.create("privateRelease") {
            storeFile = existing
            storeType = "PKCS12"
            storePassword = password
            keyAlias = alias
            keyPassword = password
        }
    } else null
    buildTypes.getByName("release") {
        isDebuggable = false
        isJniDebuggable = false
        if (releaseSigner != null) signingConfig = releaseSigner
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    if(inputs!=null) implementation(files(inputs.resolve("jna-5.17.0.aar"),inputs.resolve("sdk-kotlin.jar")))
    implementation("androidx.webkit:webkit:1.16.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
}

tasks.withType<Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    listOf("https.proxyHost", "https.proxyPort", "javax.net.ssl.trustStore").forEach { key ->
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
}
