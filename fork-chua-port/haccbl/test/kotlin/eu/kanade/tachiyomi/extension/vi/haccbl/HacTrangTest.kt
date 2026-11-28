package eu.kanade.tachiyomi.extension.vi.haccbl

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    // ── Ca DƯƠNG cho bước lấy gói mã hoá ────────────────────────────────────────

    /**
     * Lấy được gói `{ciphertext, iv, salt}` từ script `data:…base64,` của trang thật. `ciphertext` mang escape `\/` của JSON
     * nên phải giải JSON thật (regex thô sẽ để lại dấu `\`): đo 5376 ký tự base64, iv 32 hex.
     *
     * Phép phá: bỏ vòng `for … script[src*=dmFyIElua]` (chỉ đọc `document.html()`) ⇒ `null` ⇒ đỏ.
     */
    @Test
    fun `lay duoc goi ma hoa tu script data base64 cua trang that`() {
        val doc = Jsoup.parse(fixture("trang-chuong-ai-thua-c1.html"), GOC)

        val g = HacTrang.layDuLieuMaHoa(doc)

        assertNotNull("Trang có script mã hoá phải ra gói mã hoá", g)
        assertEquals(5376, g!!.ciphertext.length)
        assertEquals("52bcbf6128161a65e5942a45dab800ce", g.iv)
        assertTrue("salt hex 256 byte", g.salt.length == 512 && g.salt.all { it in "0123456789abcdef" })
        assertFalse("Escape \\/ của JSON phải được giải", g.ciphertext.contains("\\"))
    }

    /** Chương KHÔNG mã hoá ⇒ `null` (người gọi giao lại cho khuôn), không ném. */
    @Test
    fun `trang khong co goi ma hoa thi tra null`() {
        val doc = Jsoup.parse("<html><body><div id=\"chapter-content\"><img src=\"https://haccbl.xyz/a.jpg\"></div></body></html>", GOC)

        assertNull(HacTrang.layDuLieuMaHoa(doc))
    }

    /** Dạng thứ hai của họ site: object nằm thẳng trong `<script>` inline (không qua `data:`). */
    @Test
    fun `lay duoc goi ma hoa khi nam thang trong script inline`() {
        val doc = Jsoup.parse(
            "<html><body><script>var InitMangaEncryptedChapter = {\"ciphertext\":\"QUJD\",\"iv\":\"00ff\",\"salt\":\"aa11\"};</script></body></html>",
            GOC,
        )

        val g = HacTrang.layDuLieuMaHoa(doc)

        assertNotNull(g)
        assertEquals("QUJD", g!!.ciphertext)
        assertEquals("00ff", g.iv)
        assertEquals("aa11", g.salt)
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
