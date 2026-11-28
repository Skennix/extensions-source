package eu.kanade.tachiyomi.extension.vi.haccbl

import org.jsoup.Jsoup

/**
 * Phần THUẦN (không mạng, không Android) của việc lấy trang chương haccbl.xyz — tách ra để test bằng fixture.
 *
 * 🔴 Đo 2026-11-19 trên 7 chương / 6 bộ: giải mã của khuôn [eu.kanade.tachiyomi.multisrc.initmanga.InitManga] CHẠY ĐƯỢC
 * (khoá nằm ở `script#init-main-js-extra`, PBKDF2-SHA512 999 vòng + AES-256-CBC, nội dung ra bắt đầu bằng `<div`).
 * Cái hỏng là bước SAU giải mã — khuôn lấy `data-src` rồi `src` của MỌI thẻ `img`, nhưng ở site này:
 *
 *  1. Ảnh truyện thật là ảnh LƯỜI: `src` là một SVG `data:image/svg+xml,…` giữ chỗ, URL thật nằm ở
 *     **`data-original-src`** (đường dẫn `/wp-content/uploads/init-manga/<idBộ>/<số chương>/<hash>-N.jpg`, dải dọc 900×~30000).
 *  2. Trộn lẫn ảnh KHÔNG thuộc chương: banner quảng cáo trong `div.init-manga-chapter-ad`, một ảnh mở đầu có `src` thật
 *     (`bia3.webp` hoặc `…/7069/1/0001.jpg`, `…/2034/1/0001.jpg`) và một ảnh kết thúc mang `data-original-src` của
 *     bộ KHÁC (`…/7069/1/0002.jpg`, `…/2034/1/00NN.jpg`).
 *
 * ⇒ Trang trả về của khuôn là [banner QC, ảnh mở đầu, các SVG giữ chỗ…] — ảnh SAI hoặc không tải được, im lặng.
 *
 * Luật chọn trang: lấy các `img[data-original-src]`, gom theo id bộ trong đường dẫn `/init-manga/<id>/`, giữ nhóm ĐÔNG NHẤT
 * (hoà ⇒ nhóm xuất hiện trước, vì ảnh kết thúc luôn nằm SAU ảnh thật). Chương dán ảnh trực tiếp (không lười) thì lấy `src`
 * không phải `data:` và nằm ngoài khối quảng cáo.
 */
internal object HacTrang {

    private val REGEX_THU_MUC_BO = Regex("""/init-manga/(\d+)/""")

    /** URL các trang thật, theo thứ tự trong tài liệu. Rỗng ⇒ không nhận ra trang nào (người gọi phải coi là LỖI, không trả bừa). */
    fun locTrang(noiDungGiaiMa: String, baseUrl: String): List<String> {
        val anh = Jsoup.parseBodyFragment(noiDungGiaiMa, baseUrl).select("img")

        val anhLuoi = anh.mapNotNull { img ->
            img.absUrl("data-original-src").takeIf { it.isNotBlank() }
        }
        if (anhLuoi.isNotEmpty()) {
            return locTheoBo(anhLuoi)
        }

        // Không có ảnh lười: ảnh dán trực tiếp, bỏ SVG giữ chỗ và khối quảng cáo.
        val anhTruc = anh.filter { img -> img.closest("div.init-manga-chapter-ad") == null }
            .map { it.absUrl("src") }
            .filter { it.isNotBlank() && !it.startsWith("data:") }
        return locTheoBo(anhTruc)
    }

    /**
     * Giữ các URL thuộc id bộ xuất hiện NHIỀU NHẤT trong đường dẫn; hoà ⇒ id xuất hiện trước.
     * Dùng trực tiếp trên danh sách trang khuôn [eu.kanade.tachiyomi.multisrc.initmanga.InitManga] trả về (khuôn mới giải mã nội bộ,
     * không lộ nội dung giải mã) — banner/ảnh kết thúc của bộ khác không có đúng id nên bị loại.
     */
    fun locTheoBo(urls: List<String>): List<String> {
        if (urls.isEmpty()) return urls
        val idCuaUrl = urls.map { REGEX_THU_MUC_BO.find(it)?.groupValues?.get(1).orEmpty() }
        val dem = LinkedHashMap<String, Int>()
        idCuaUrl.forEach { dem[it] = (dem[it] ?: 0) + 1 }
        val idChon = dem.entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { -idCuaUrl.indexOf(it.key) })!!.key
        return urls.filterIndexed { i, _ -> idCuaUrl[i] == idChon }
    }
}
