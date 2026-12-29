import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

group = "com.aurora.proxy"
version = "1.0.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.named<ProcessResources>("processResources") {
    val isWindowsHost = System.getProperty("os.name").orEmpty().lowercase().contains("win")
    if (isWindowsHost) {
        exclude("native/libaurora_jni.so", "native/sing-box")
    } else {
        exclude("native/aurora_jni.dll", "native/sing-box.exe")
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.json:json:20240303")
}

compose.desktop {
    application {
        mainClass = "com.aurora.proxy.MainKt"

        jvmArgs(
            "-XX:+UseG1GC",
            "-XX:MaxGCPauseMillis=5",
            "-Xms64m",
            "-Xmx320m",
            "-XX:MaxMetaspaceSize=128m",
            "-XX:ReservedCodeCacheSize=64m",
            "-Xss512k",
            "-Dskiko.vsync.enabled=true"
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "Aurora Proxy"
            packageVersion = "1.0.0"
            description = "Aurora Proxy — VPN & Proxy Client"
            vendor = "Aurora"

            windows {
                menuGroup = "Aurora Proxy"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "b8e3e6f2-4a91-4d7f-9c12-8a5e3f10b4d1"
                iconFile.set(project.file("src/main/resources/aurora-proxy.ico"))
            }

            linux {
                packageName = "aurora-proxy"
                debPackageVersion = "1.0.0"
                rpmPackageVersion = "1.0.0"
                debMaintainer = "rwwiqo@gmail.com"
                menuGroup = "Network"
                appCategory = "Network"
                shortcut = true
                iconFile.set(project.file("src/main/resources/aurora-proxy.png"))
            }
        }
    }
}
