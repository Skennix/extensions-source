package eu.kanade.tachiyomi.extension.vi.hoaphunglieunguyen

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.source.SMangaUpdate
import keiyoushi.utils.asJsoup
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/**
 * Nguồn DẠNG MỘT BỘ: site chỉ đăng đúng một tác phẩm (Hỏa Phụng Liêu Nguyên, 82 tập).
 *
 * 🔴 Hợp đồng "không gọi mạng": getPopularManga / getLatestUpdates / getSearchMangaList và phần
 * details của fetchMangaUpdate trả HẰNG SỐ, không phát request nào (app "Tìm mọi nguồn" bắn tìm kiếm
 * tới mọi nguồn đang cài). Chỉ fetchMangaUpdate (trang hồi mẫu + trang chủ) và getPageList (HTML) mới đụng tới mạng.
 */
@Source
abstract class HoaPhungLieuNguyen : KeiSource() {

    private val baseUrlHost by lazy { baseUrl.toHttpUrl().host }

    // 2 nhịp tách theo ĐƯỜNG DẪN (HTML và ảnh CÙNG host): ảnh nằm dưới /wp-content/uploads/ nên rule ảnh
    // khai TRƯỚC (rateLimit áp rule đầu tiên khớp), phần còn lại của host (trang hồi + trang chủ) chậm hơn.
    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(IMAGE_RATE_PERMITS, IMAGE_RATE_PERIOD) {
        it.host == baseUrlHost && it.encodedPath.startsWith(UPLOADS_PATH)
    }
        .rateLimit(HTML_RATE_PERMITS, HTML_RATE_PERIOD) { it.host == baseUrlHost }

    // ---------------------------------------------------------------- Hằng số của bộ truyện

    private fun theManga(): SManga = SManga.create().apply {
        url = MANGA_URL
        title = MANGA_TITLE
        author = "Chan Mou"
        artist = "Chan Mou"
        status = SManga.ONGOING
        genre = "Action, Manhua, Historical"
        // Đo 2026-11-16: trang chủ KHÔNG có og:image ⇒ lấy ảnh hero `img.skip-lazy` của trang chủ làm bìa bộ
        // (tải được không cần Referer). Trạng thái "Đang ra" ⇒ ONGOING (chip trạng thái trang chủ).
        thumbnail_url = baseUrl + THUMBNAIL_PATH
        description = MANGA_DESCRIPTION
        initialized = true
    }

    // ---------------------------------------------------------------- Duyệt (KHÔNG gọi mạng)

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(listOf(theManga()), false)

    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(listOf(theManga()), false)

    /** Khớp từ khoá thì trả bộ truyện, không khớp thì RỖNG (hợp lệ với một nguồn một bộ). */
    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = MangasPage(if (matchesQuery(query)) listOf(theManga()) else emptyList(), false)

    private fun matchesQuery(query: String): Boolean {
        if (query.isBlank()) return true
        val raw = query.trim().lowercase(Locale.ROOT)
        if (RAW_ALIASES.any { raw.contains(it) }) return true

        val q = query.normalizeForSearch()
        // Từ khoá toàn ký tự ngoài a-z0-9 (vd chữ Hán lạ) chuẩn hoá ra rỗng ⇒ KHÔNG khớp bừa.
        if (q.isEmpty()) return false
        return ALIASES.any { alias ->
            // từ khoá đủ dài thì cho khớp một phần trong tên bộ
            (q.length >= MIN_PARTIAL_LEN && alias.contains(q)) || q.contains(alias)
        }
    }

    // ---------------------------------------------------------------- Chi tiết + chương

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        // Trang chủ tải TỐI ĐA một lần/lượt, chỉ khi cần (bìa các tập cho mô tả, hoặc đường dự phòng).
        var homeHtml: String? = null
        val home: suspend () -> String = { homeHtml ?: fetchHtml("$baseUrl/").also { homeHtml = it } }

        val entries = if (fetchDetails || fetchChapters) loadEntries(home) else emptyList()
        val updated = if (fetchDetails) {
            val covers = try {
                parseTapCovers(home(), baseUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Bìa tập chỉ là phần thêm của mô tả: lỗi thì vẫn ghi bảng khoảng hồi, không làm hỏng details.
                emptyMap()
            }
            theManga().apply { description = MANGA_DESCRIPTION + "\n\n" + buildTapTable(entries, covers) }
        } else {
            manga
        }
        return SMangaUpdate(
            manga = updated,
            chapters = if (fetchChapters) buildChapters(entries) else chapters,
        )
    }

    /**
     * Danh sách chương: MỘT request tới trang hồi mẫu ([ENTRY_PATH]) lấy `select.hoi-select` (đủ 640 mục).
     * Select mất/đổi ⇒ lùi về đường dự phòng: trang chủ → 82 trang tập (83 request, chậm nhưng đúng).
     * Không theo `rel=next` ở trang tập (đo: trỏ sang trang 404).
     */
    private suspend fun loadEntries(home: suspend () -> String): List<HoiEntry> {
        val entryUrl = baseUrl + ENTRY_PATH
        try {
            return parseHoiSelect(fetchHtml(entryUrl), "fetchMangaUpdate", entryUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // rơi xuống đường dự phòng bên dưới
        }

        val homeUrl = "$baseUrl/"
        val entries = parseTapLinks(home(), "fetchMangaUpdate", homeUrl).flatMap { tapLink ->
            val tapUrl = if (tapLink.startsWith("http")) tapLink else baseUrl + tapLink
            parseTapPageEntries(fetchHtml(tapUrl))
        }
        return requireEntries(entries, "fetchMangaUpdate", homeUrl)
    }

    private suspend fun fetchHtml(url: String): String = client.get(url, Fetch.DOCUMENT).asJsoup().html()

    // ---------------------------------------------------------------- Trang ảnh

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val url = baseUrl + chapter.url
        return parsePageList(fetchHtml(url), baseUrl, "getPageList", url)
    }

    companion object {
        private const val MANGA_URL = "/"
        private const val MANGA_TITLE = "Hỏa Phụng Liêu Nguyên"
        private const val THUMBNAIL_PATH = "/wp-content/uploads/2026/09/hoa-phung-lieu-nguyen-bia-hero.webp"
        private const val UPLOADS_PATH = "/wp-content/"

        /** Trang hồi mẫu để lấy `select.hoi-select` (mọi trang hồi đều chứa đủ danh sách). */
        private const val ENTRY_PATH = "/tap/tap-1/hoi-1/"

        // HTML 1 request / 2 giây; ảnh (hàng chục ảnh mỗi hồi) nhanh hơn.
        private const val HTML_RATE_PERMITS = 1
        private val HTML_RATE_PERIOD = 2.seconds
        private const val IMAGE_RATE_PERMITS = 4
        private val IMAGE_RATE_PERIOD = 1.seconds

        /** Từ khoá ngắn hơn mức này chỉ được khớp trọn vẹn, tránh khớp bừa khi "Tìm mọi nguồn". */
        private const val MIN_PARTIAL_LEN = 3

        // Mô tả: lấy từ `#hp-desc` trang chủ (đo 2026-11-16). Bảng bìa/khoảng hồi từng tập nối thêm lúc chạy.
        private const val MANGA_DESCRIPTION =
            "Hỏa Phụng Liêu Nguyên (火鳳燎原 - The Ravages of Time) là bộ truyện tranh dã sử Tam Quốc " +
                "kinh điển của tác giả Chan Mou, tái hiện thời loạn Đông Hán - Tam Quốc qua góc nhìn " +
                "đầy mưu lược của Tư Mã Ý thời trẻ. Chia theo Tập và Hồi (82 tập, 637 hồi + 3 ngoại " +
                "truyện tính tới 2026-11-16).\n\nNguồn: hoaphunglieunguyen.com."

        /** Đã chuẩn hoá sẵn: chữ thường, bỏ dấu, một dấu cách. */
        private val ALIASES = listOf(
            "hoa phung lieu nguyen",
            "hoa phung",
            "hpln",
            "chan mou",
            "tran muu",
        )

        /** Khớp thẳng trên chuỗi gõ (không chuẩn hoá): tên gốc chữ Hán, phồn thể + giản thể. */
        private val RAW_ALIASES = listOf("火鳳燎原", "火凤燎原")
    }
}

/** Bỏ dấu tiếng Việt, hạ chữ thường, gom khoảng trắng — để so từ khoá không phụ thuộc dấu. */
private fun String.normalizeForSearch(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(Regex("""\p{Mn}+"""), "")
    .replace('đ', 'd')
    .replace('Đ', 'D')
    .lowercase(Locale.ROOT)
    .replace(Regex("""[^a-z0-9]+"""), " ")
    .trim()
