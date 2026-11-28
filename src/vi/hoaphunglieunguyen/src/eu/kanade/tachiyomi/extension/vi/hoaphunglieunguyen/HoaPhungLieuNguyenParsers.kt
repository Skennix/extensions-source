package eu.kanade.tachiyomi.extension.vi.hoaphunglieunguyen

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.Locale

// Đo thật 2026-11-16 trên https://hoaphunglieunguyen.com (WordPress, theme "hpln-reader"):
//   - MỌI trang hồi chứa `select.hoi-select` liệt kê TOÀN BỘ chương: 82 `optgroup` "Tập N" + 640 `option`
//     (value = URL tuyệt đối /tap/tap-N/<slug>/, text = tên hồi) + 1 option rỗng "Chọn hồi…" ở đầu.
//     640 = 637 hồi (hoi-1..hoi-637, đánh số TOÀN CỤC, không reset mỗi tập) + 3 ngoại truyện
//     (ngoai-truyen-1/2 ở tập 33 đứng TRƯỚC hồi 264, ngoai-truyen-3 ở tập 73 trước hồi 566).
//   - Dự phòng khi select mất: trang chủ `a.tap-card` (82 tập) + mỗi trang tập `ul.chuong-list li a`.
//   - ⚠️ /tap/tap-41/hoi-320/ vẫn trả 200 dù hồi 320 thuộc tập 40 ⇒ luôn dùng URL lấy từ option/link
//     của site, KHÔNG tự ghép tập + hồi.
//   - Trang hồi: mọi ảnh truyện là `<img class="hpln-page" data-page="N">`; khi LiteSpeed lazy-load chạy
//     thì `src` là svg base64 còn URL thật ở `data-src`. Tên tệp ảnh KHÔNG đồng nhất (hậu tố -scaled,
//     `chuong-<postid>-NNN.webp`) ⇒ đọc URL từ HTML, không dựng.
//   - Ngày đăng: 627/640 bài mang ngày NHẬP HÀNG LOẠT (2026-09-02), chỉ vài hồi cuối có ngày thật ⇒
//     không có ngày đáng tin cho danh sách, `date_upload` để 0L.

private val HOI_URL_REGEX = Regex("""/tap/tap-(\d+)/(hoi|ngoai-truyen)-(\d+)/?(?:[?#].*)?$""")
private val TAP_URL_REGEX = Regex("""/tap/tap-(\d+)/?(?:[?#].*)?$""")

/** Khoảng cách số chương giữa các ngoại truyện liền nhau (Ngoại truyện 1 = hồi-trước + 0.1...). */
private const val EXTRA_STEP = 0.1f

/** Một chương đã bóc: đủ khoá để sắp theo thứ tự ĐỌC (tập, ngoại truyện trước hồi, số). */
internal data class HoiEntry(
    val tap: Int,
    val isExtra: Boolean,
    val number: Int,
    val title: String,
)

/** Ghép (URL do site cấp, tên hiển thị) thành [HoiEntry]; dạng lạ thì bỏ. */
private fun toEntry(link: String, text: String): HoiEntry? {
    val (tap, kind, number) = HOI_URL_REGEX.find(link)?.destructured ?: return null
    return HoiEntry(tap.toInt(), kind == "ngoai-truyen", number.toInt(), text.trim())
}

/**
 * Hàm thuần: bóc danh sách chương từ `select.hoi-select` của MỘT trang hồi bất kỳ. Bỏ option rỗng.
 * Rỗng ⇒ ném lỗi kèm tên hàm + URL (người gọi bắt để chuyển sang [parseTapPageEntries]).
 */
internal fun parseHoiSelect(html: String, functionName: String, url: String): List<HoiEntry> {
    val entries = Jsoup.parse(html)
        .select("select.hoi-select option[value]")
        .filter { it.attr("value").isNotBlank() }
        .mapNotNull { toEntry(it.attr("value"), it.text()) }
    return requireEntries(entries, functionName, url)
}

/** Hàm thuần: bóc chương từ MỘT trang tập (dự phòng) — `ul.chuong-list li a` + `span.chuong-list-title`. */
internal fun parseTapPageEntries(html: String): List<HoiEntry> = Jsoup.parse(html)
    .select("ul.chuong-list li a[href]")
    .mapNotNull { a ->
        val title = a.selectFirst("span.chuong-list-title")?.text() ?: a.text()
        toEntry(a.attr("href"), title)
    }

/** Rỗng ⇒ ném lỗi; phòng trang lặp option: khoá (tập, loại, số) là duy nhất. */
internal fun requireEntries(entries: List<HoiEntry>, functionName: String, url: String): List<HoiEntry> {
    if (entries.isEmpty()) throw Exception("$functionName: no chapter parsed from $url")
    return entries.distinctBy { Triple(it.tap, it.isExtra, it.number) }
}

/** Hàm thuần: đường dẫn các trang tập (thứ tự DOM) từ `a.tap-card` của trang chủ. */
internal fun parseTapLinks(homeHtml: String, functionName: String, url: String): List<String> {
    val links = Jsoup.parse(homeHtml).select("a.tap-card[href]")
        .map { it.attr("href") }
        .filter { TAP_URL_REGEX.containsMatchIn(it) }
        .distinct()
    if (links.isEmpty()) throw Exception("$functionName: no tap link found at $url")
    return links
}

/** Hàm thuần: bìa từng tập (số tập → URL tuyệt đối) từ `a.tap-card img` của trang chủ. */
internal fun parseTapCovers(homeHtml: String, baseUrl: String): Map<Int, String> {
    val covers = linkedMapOf<Int, String>()
    for (card in Jsoup.parse(homeHtml, baseUrl).select("a.tap-card[href]")) {
        val tap = TAP_URL_REGEX.find(card.attr("href"))?.groupValues?.get(1)?.toIntOrNull() ?: continue
        val img = card.selectFirst("img") ?: continue
        // src có thể là svg base64 của lazy-load ⇒ ưu tiên data-src, bỏ mọi giá trị không phải http.
        val cover = realImageUrl(img)
        if (cover != null) covers.putIfAbsent(tap, cover)
    }
    return covers
}

/**
 * Bảng "Tập N: hồi a–b · <bìa>" (một dòng mỗi tập) để gắn cuối mô tả — SChapter không mang ảnh nên bìa
 * từng tập chỉ đi được qua mô tả. Thiếu bìa thì chỉ ghi khoảng hồi; tập chỉ có ngoại truyện ghi nhãn.
 */
internal fun buildTapTable(entries: List<HoiEntry>, covers: Map<Int, String>): String = entries
    .groupBy { it.tap }
    .toSortedMap()
    .map { (tap, items) ->
        val hoi = items.filterNot { it.isExtra }.map { it.number }
        val range = when {
            hoi.isEmpty() -> "ngoại truyện"
            hoi.min() == hoi.max() -> "hồi ${hoi.min()}"
            else -> "hồi ${hoi.min()}–${hoi.max()}"
        }
        "Tập $tap: $range" + (covers[tap]?.let { " · $it" } ?: "")
    }
    .joinToString("\n")

/**
 * ================================ MÔ HÌNH TẬP (một chỗ để đổi) ================================
 * Phương án A (đang dùng): MỘT SManga duy nhất; mỗi hồi / ngoại truyện là một SChapter,
 * `scanlator` = "Tập N" để nhóm theo tập. Muốn đổi sang mô hình khác (vd mỗi tập một SManga) thì
 * chỉ sửa hàm này + phần hằng số bộ trong HoaPhungLieuNguyen.kt; việc bóc danh sách/ảnh không đổi.
 * ===============================================================================================
 *
 * Trả chương MỚI NHẤT TRƯỚC (đúng thứ tự Suwayomi muốn).
 */
internal fun buildChapters(entries: List<HoiEntry>, chapterFactory: () -> SChapter = SChapter::create): List<SChapter> {
    // Thứ tự ĐỌC suy từ khoá tường minh trong URL (tập, ngoại truyện trước hồi, số), không dựa thứ tự DOM.
    val ordered = entries.sortedWith(compareBy({ it.tap }, { !it.isExtra }, { it.number }))

    var lastHoi = 0
    var extraCount = 0
    return ordered
        .map { entry ->
            val label = if (entry.isExtra) "Ngoại truyện ${entry.number}" else "Hồi ${entry.number}"
            val number: Float
            if (entry.isExtra) {
                // Ngoại truyện không có số hồi: đặt ngay SAU hồi liền trước (263.1, 263.2...).
                extraCount++
                number = lastHoi + extraCount * EXTRA_STEP
            } else {
                lastHoi = entry.number
                extraCount = 0
                number = entry.number.toFloat()
            }
            chapterFactory().apply {
                // Khoá (tập, loại, số) bóc từ chính URL site cấp, nên đúng cả ca hồi 320 nằm ở tập 40.
                this.url = "/tap/tap-${entry.tap}/${if (entry.isExtra) "ngoai-truyen" else "hoi"}-${entry.number}/"
                name = chapterName(entry.tap, label, entry.title, if (entry.isExtra) formatExtra(number) else null)
                scanlator = "Tập ${entry.tap}"
                chapter_number = number
                date_upload = 0L
            }
        }
        .asReversed()
}

/**
 * Tên chương = "Tập N - <tên> - Hồi M" (hoặc "Tập N - Hồi M" khi site không có tên phụ).
 *
 * Số chương PHẢI nằm CUỐI tên: tên chương thành tên thư mục tải về, và app suy số chương từ SỐ CUỐI CÙNG
 * trong tên thư mục (CleanPipeline.SoSuyTuTenThuMuc). Dạng cũ "Hồi 598: Đệ Tử Thứ 8" bị suy thành 8, và
 * "Ngoại truyện 1/2/3" thành 1/2/3 (4/640 chương, đo 2026-11-16). Ngoại truyện mang số chương thật trong
 * ngoặc, vd "Ngoại truyện 1 (263.1)", để số cuối = chapter_number.
 */
private fun chapterName(tap: Int, label: String, title: String, extraNumber: String?): String {
    val rest = if (title.startsWith(label, ignoreCase = true)) title.substring(label.length) else title
    val name = rest.trim(':', ' ', '-', '–')
    val tail = if (extraNumber != null) "$label ($extraNumber)" else label
    return if (name.isEmpty()) "Tập $tap - $tail" else "Tập $tap - $name - $tail"
}

private fun formatExtra(number: Float): String = String.format(Locale.ROOT, "%.1f", number)

/**
 * Hàm thuần: bóc ảnh truyện từ HTML trang hồi.
 *
 * Chỉ nhận `img.hpln-page`, giữ thứ tự DOM (đã đo trùng thứ tự `data-page`). URL thật lấy theo
 * `data-src` → `data-lazy-src` → `src`, BỎ qua `src` dạng `data:` (placeholder svg của LiteSpeed lazy).
 * Rỗng sau lọc ⇒ ném lỗi kèm tên hàm + URL.
 */
internal fun parsePageList(html: String, baseUrl: String, functionName: String, url: String): List<Page> {
    val pages = Jsoup.parse(html, baseUrl)
        .select("img.hpln-page")
        .mapNotNull(::realImageUrl)

    if (pages.isEmpty()) {
        throw Exception("$functionName: no page image found at $url")
    }
    return pages.mapIndexed { index, imageUrl -> Page(index, imageUrl = imageUrl) }
}

private fun realImageUrl(img: Element): String? = listOf("data-src", "data-lazy-src", "src")
    .map { img.absUrl(it) }
    .firstOrNull { it.startsWith("http") }
