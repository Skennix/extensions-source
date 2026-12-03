import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "NetTruyenViet (unoriginal)"
    versionCode = 5
    contentWarning = ContentWarning.SAFE
    libVersion = "1.6"
    theme = "wpcomics"

    source {
        lang = "vi"
        baseUrl {
            // Do 2026-12-03: nettruyenviet10.com redirect sang nettruyen.gg (ISP chan), nettruyen.gg redirect sang
            // hinettruyen.com (vao truc tiep duoc) nen dung hinettruyen.com lam goc.
            custom("https://hinettruyen.com")
        }
    }

    deeplink {
        host("nettruyenviet10.com")
        host("www.nettruyenviet10.com")
        host("nettruyenviet11.com")
        host("www.nettruyenviet11.com")
        host("hinettruyen.com")
        host("www.hinettruyen.com")
        path("/truyen-tranh/..*")
    }
}
