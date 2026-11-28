package eu.kanade.tachiyomi.extension.vi.haccbl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GOC = "https://haccbl.xyz"

/**
 * Fixture chụp 2026-11-19 — xem `test/fixtures/README.md`. `giai-ma-*.html` là nội dung chương SAU giải mã (đo bằng chính
 * thuật toán của khuôn: PBKDF2-SHA512 999 vòng + AES-256-CBC, khoá ở `script#init-main-js-extra`), không phải HTML trang.
 *
 * Mỗi ca gắn với đúng một luật; cột "phép phá" ghi trong docstring.
 */
class HacTrangTest {

    private fun fixture(ten: String): String {
        val stream = javaClass.getResourceAsStream("/$ten")
        requireNotNull(stream) { "Không nạp được fixture $ten qua classpath resource" }
        return stream.bufferedReader().readText()
    }

    private fun trang(ten: String) = HacTrang.locTrang(fixture(ten), GOC)

    private fun ids(urls: List<String>) = urls.map { Regex("""/init-manga/(\d+/\d+)/""").find(it)?.groupValues?.get(1) }.toSet()

    // ── Ca DƯƠNG: số trang thật theo từng chương (đo 2026-11-19) ───────────────

    /**
     * 5 ảnh thật, đúng thứ tự `-1 … -5`. Không banner QC (`hacc2.webp`), không ảnh mở đầu (`bia3.webp`), không ảnh kết thúc
     * của bộ khác (`/7069/1/0002.jpg`), không SVG giữ chỗ.
     *
     * Phép phá: lấy `src` thay `data-original-src` ⇒ trả banner + SVG `data:` (đúng ca lỗi gốc) ⇒ đỏ.
     */
    @Test
    fun `chuong ai-thua 1 ra dung 5 anh that theo thu tu`() {
        val urls = trang("giai-ma-ai-thua-c1.html")

        assertEquals(5, urls.size)
        assertTrue("Mọi trang phải là URL https thật", urls.all { it.startsWith("https://haccbl.xyz/wp-content/uploads/init-manga/11099/1/") })
        assertEquals((1..5).map { "-$it.jpg" }, urls.map { u -> u.takeLast(6) })
        assertFalse("Không được lọt SVG giữ chỗ", urls.any { it.startsWith("data:") })
    }

    /**
     * 🔴 Guard LOẠI ẢNH CỦA BỘ KHÁC. bj-alex có 16 ảnh thật (`/2042/1/`) + 1 ảnh kết thúc `/2034/1/0031.jpg` mang
     * `data-original-src` và cũng là ảnh lười — chỉ lọc "có data-original-src" là CHƯA ĐỦ, vẫn lọt ảnh này.
     *
     * Phép phá: bỏ bước `nhomDongNhat` (trả thẳng danh sách ảnh lười) ⇒ 17 trang, lẫn `2034` ⇒ đỏ.
     */
    @Test
    fun `chuong bj-alex 1 ra 16 anh va khong lot anh ket thuc cua bo khac`() {
        val urls = trang("giai-ma-bj-alex-c1.html")

        assertEquals(16, urls.size)
        assertEquals(setOf<String?>("2042/1"), ids(urls))
    }

    /** Ảnh kết thúc `/7069/1/0002.jpg` (dùng chung nhiều bộ) bị loại; 5 ảnh `-mo1…-mo5` của bộ 11077 ở lại. */
    @Test
    fun `chuong chua-lanh 1 loai anh ket thuc chung 7069 va giu 5 anh bo 11077`() {
        val urls = trang("giai-ma-chua-lanh-c1.html")

        assertEquals(5, urls.size)
        assertEquals(setOf<String?>("11077/1"), ids(urls))
        assertTrue(urls.none { "/7069/" in it })
    }

    @Test
    fun `chuong anteros 1 ra 9 anh va chuong con-mua 1 ra 4 anh`() {
        assertEquals(9, trang("giai-ma-anteros-c1.html").size)
        assertEquals(4, trang("giai-ma-con-mua-c1.html").size)
    }

    // ── Ca cho đường mới: lọc thẳng danh sách URL trang mà khuôn InitManga trả về ─

    /**
     * Khuôn mới giải mã nội bộ rồi trả URL mọi `img`: banner (không có id bộ) và ảnh kết thúc của bộ khác lẫn vào. `locTheoBo` giữ nhóm
     * id bộ ĐÔNG NHẤT.
     *
     * Phép phá: trả nguyên `urls` (bỏ lọc) ⇒ còn banner + ảnh bộ khác ⇒ đỏ.
     */
    @Test
    fun `loc theo bo giu nhom dong nhat va bo banner`() {
        val urls = listOf(
            "https://haccbl.xyz/wp-content/uploads/bia3.webp",
            "https://haccbl.xyz/wp-content/uploads/init-manga/11077/1/a-1.jpg",
            "https://haccbl.xyz/wp-content/uploads/init-manga/11077/1/a-2.jpg",
            "https://haccbl.xyz/wp-content/uploads/init-manga/11077/1/a-3.jpg",
            "https://haccbl.xyz/wp-content/uploads/init-manga/7069/1/0002.jpg",
        )

        val kept = HacTrang.locTheoBo(urls)

        assertEquals(3, kept.size)
        assertTrue(kept.all { "/11077/" in it })
    }

    // ── Ca biên của luật chọn trang (không có trong 5 chương đo được, dựng tay) ─

    /**
     * Một ảnh thật + một ảnh kết thúc của bộ khác (hoà 1–1) ⇒ giữ ảnh ĐỨNG TRƯỚC (ảnh kết thúc luôn nằm SAU ảnh thật).
     *
     * Phép phá: đổi `thenBy { -idCuaUrl.indexOf(it.key) }` thành `thenBy { idCuaUrl.indexOf(it.key) }` ⇒ giữ ảnh kết thúc ⇒ đỏ.
     */
    @Test
    fun `hoa 1-1 giu anh dung truoc`() {
        val html = """
            <img data-original-src="$GOC/wp-content/uploads/init-manga/100/1/aaa-1.jpg" src="data:image/svg+xml,x">
            <img data-original-src="$GOC/wp-content/uploads/init-manga/7069/1/0002.jpg" src="data:image/svg+xml,x">
        """.trimIndent()

        val urls = HacTrang.locTrang(html, GOC)

        assertEquals(listOf("$GOC/wp-content/uploads/init-manga/100/1/aaa-1.jpg"), urls)
    }

    /**
     * Chương dán ảnh TRỰC TIẾP (không lười): lấy `src` thật, bỏ SVG giữ chỗ và bỏ ảnh trong khối quảng cáo.
     *
     * Phép phá: bỏ `closest("div.init-manga-chapter-ad")` ⇒ hai banner QC (không có id bộ) lọt vào, hoà 2–2 với nhóm ảnh thật và đứng TRƯỚC nên thắng ⇒ đỏ.
     */
    @Test
    fun `anh dan truc tiep bo qua khoi quang cao va svg giu cho`() {
        val html = """
            <div class="init-manga-chapter-ad"><img src="https://i0.wp.com/haccbl.xyz/wp-content/uploads/2026/10/hacc2.webp"><img src="https://i0.wp.com/haccbl.xyz/wp-content/uploads/2026/10/hacc3.webp"></div>
            <img src="data:image/svg+xml,x">
            <img src="$GOC/wp-content/uploads/init-manga/55/3/0001.jpg">
            <img src="$GOC/wp-content/uploads/init-manga/55/3/0002.jpg">
        """.trimIndent()

        val urls = HacTrang.locTrang(html, GOC)

        assertEquals(
            listOf(
                "$GOC/wp-content/uploads/init-manga/55/3/0001.jpg",
                "$GOC/wp-content/uploads/init-manga/55/3/0002.jpg",
            ),
            urls,
        )
    }

    /** Nội dung không có ảnh nào dùng được ⇒ rỗng (người gọi phải NÉM lỗi, không trả bừa). */
    @Test
    fun `khong co anh nao dung duoc thi tra rong`() {
        assertTrue(HacTrang.locTrang("<p>hết</p><img src=\"data:image/svg+xml,x\">", GOC).isEmpty())
    }
}
