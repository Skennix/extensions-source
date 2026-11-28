import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "Hắc Ám Chi Các"
    versionCode = 2
    contentWarning = ContentWarning.MIXED
    libVersion = "1.4"
    theme = "initmanga"

    source {
        lang = "vi"
        baseUrl {
            custom("https://haccbl.xyz")
        }
    }
}

android {
    sourceSets {
        named("test") {
            // ExtensionPlugin gán trọn thư mục "src" làm sourceSet MAIN nên "src/test" không bao giờ tồn tại;
            // trỏ thẳng ra "test/kotlin". Thiếu dòng này Gradle KHÔNG báo lỗi, chỉ im lặng NO-SOURCE ⇒ test XANH giả.
            kotlin.setSrcDirs(listOf("test/kotlin"))
            // Fixture nạp qua classpath resource (getResourceAsStream), không đọc theo đường dẫn hệ thống.
            resources.setSrcDirs(listOf("test/fixtures"))
        }
    }
}

// KSP đòi đúng 1 lớp @Source mỗi compilation unit; unit test biên dịch lại module theo variant riêng không có lớp @Source.
tasks.matching { it.name == "kspDebugUnitTestKotlin" }.configureEach { enabled = false }

// Spotless mặc định chỉ quét "src/**/*.kt"; "test/kotlin" nằm ngoài "src" nên mở rộng RIÊNG ở module này.
spotless {
    kotlin {
        target("src/**/*.kt", "test/kotlin/**/*.kt", "*.kts")
    }
}

dependencies {
    testImplementation(libs.bundles.common)
    testImplementation(libs.junit)
    // ExtensionPlugin khai extensions-lib là "compileOnly" cho variant main; unit-test variant không kế thừa nên khai lại,
    // chọn phiên bản theo keiyoushi.libVersion như ExtensionPlugin (haccbl dùng "1.4").
    testImplementation(keiyoushi.libVersion.flatMap { if (it == "1.6") libs.tachiyomi.lib.v16 else libs.tachiyomi.lib.v14 })
}
