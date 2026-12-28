import java.io.File
import java.nio.file.Files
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
// Confirmed current certificate across Harw 0.3.15 (18) and 0.3.19 (22).
// Explicit override must be independently reviewed; empty disables owner binding.
val harwOwnerCertSha256 = providers.gradleProperty("harwOwnerCertSha256")
    .orElse("454a7b9288007b6a4aa01a6b16807b9d2490f3d6358fc6fcf8ad74f8818aa745").get()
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
// Only the common Harwness SDK supplies native provider management.
// The generated ABI and Android shared sources are exact verified build inputs.
val sharedSdk = providers.gradleProperty("harwCommonAppSdk").orNull?.let(::file)
if (sharedSdk != null) {
    check(inputs == null) { "Use one Harwness Android SDK, not two overlapping native ABIs" }
    val expected = mapOf(
        "jni/arm64-v8a/libharw_mobile_ffi.so" to "9fbe0e695d80c8d75a287e764284666e7f473fbd658baf4e21edd1e7a99c800b",
        "uniffi/uniffi/harw_mobile_ffi/harw_mobile_ffi.kt" to "74687dcba66fa86e852a391b896381fd9bf6002603133f42dbf98f7f202fd005",
        "jna-5.17.0.aar" to "4dbeffffa665d97ad5aa7eee297531d3c841a86716ab7f774fd6956422b3cf38",
        "source/dev/harw/mobile/AppProviderSettings.kt" to "d64b6f0b42b1b987c63c08b9a3bac9847547e2c31c77fabd5d6bb097d1dc03d2",
        "source/dev/harw/mobile/AtomicFileStatus.kt" to "7acb80567fc28f14a10832bc9ac4c0c942dc9aacb8226148c9b5c3ee38583c1d",
        "source/dev/harw/mobile/ProviderKeystore.kt" to "17b712d82cf70ee26ac32afb88c9db30a87d893f22a79627f866263d84b5ba27",
        "source/dev/harw/mobile/WrappedKeyDomain.kt" to "6542391c5aac9365363393baba5606c326154851c165ce3619041551249b7420",
        "source/dev/harw/mobile/HarwLocalTranslation.kt" to "42952111822082a61125b9a179997abeeb6386d9c7c765e990d3a89d5b749225",
    )
    require(!Files.isSymbolicLink(sharedSdk.toPath())) { "Linked SDK root is not allowed" }
    val revisionFile=sharedSdk.resolve("HARW_SOURCE_REVISION")
    require(revisionFile.isFile && !Files.isSymbolicLink(revisionFile.toPath()) &&
        revisionFile.readText().trim()=="8d18f3bcb29883c14c863a9ee6cb4685dd9cfa14"){"Unexpected common Harwness SDK source revision"}
    val actual = listOf("source", "uniffi", "jni").flatMap { root ->
        val directory = sharedSdk.resolve(root)
        require(directory.isDirectory && !Files.isSymbolicLink(directory.toPath()))
        directory.walkTopDown().onEnter {
            require(!Files.isSymbolicLink(it.toPath())) { "Linked SDK directory: $root" }
            true
        }.filter { !it.isDirectory }.map {
            require(it.isFile && !Files.isSymbolicLink(it.toPath())) { "Linked SDK input: $root" }
            it.relativeTo(sharedSdk).invariantSeparatorsPath
        }.toList()
    }.toSet()
    require(actual == expected.keys - "jna-5.17.0.aar") {
        "Unexpected or missing common Harwness SDK source/native input"
    }
    expected.forEach { (name, digest) ->
        val input = sharedSdk.resolve(name)
        require(input.isFile && !Files.isSymbolicLink(input.toPath()))
        val hash = MessageDigest.getInstance("SHA-256")
        input.inputStream().buffered().use { stream ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(bytes)
                if (n < 0) break
                hash.update(bytes, 0, n)
            }
        }
        check(hash.digest().joinToString("") { "%02x".format(it) } == digest) {
            "Unverified common Harwness SDK input: $name"
        }
    }
}
// This source target only selects an adapter after all export pins above
// pass. The separate UI gate stays closed during binding verification.
val analysisSourceRevision = "8d18f3bcb29883c14c863a9ee6cb4685dd9cfa14"
val analysisBindings = sharedSdk != null &&
    sharedSdk.resolve("HARW_SOURCE_REVISION").readText().trim() == analysisSourceRevision
android {
    sourceSets.getByName("main").java.srcDir(
        if (analysisBindings) "src/withPageAnalysisSdk/java" else "src/noPageAnalysisSdk/java"
    )
    if (sharedSdk != null) {
        defaultConfig.ndk.abiFilters.add("arm64-v8a")
        sourceSets.getByName("main").java.srcDirs(sharedSdk.resolve("source"), sharedSdk.resolve("uniffi"), "src/withSharedProviderSdk/java")
        sourceSets.getByName("main").jniLibs.srcDir(sharedSdk.resolve("jni"))
    } else {
        sourceSets.getByName("main").java.srcDir("src/noSharedProviderSdk/java")
    }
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
        versionCode = 34
        versionName = "0.1-beta.24"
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
    if (sharedSdk != null) implementation(files(sharedSdk.resolve("jna-5.17.0.aar")))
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
