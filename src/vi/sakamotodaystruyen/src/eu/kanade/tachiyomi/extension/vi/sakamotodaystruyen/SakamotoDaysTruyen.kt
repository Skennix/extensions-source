package eu.kanade.tachiyomi.extension.vi.sakamotodaystruyen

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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Normalizer

/**
 * Sakamoto Days Truyen (sakamotodaystruyen.com) — DANG MOT BO (WordPress): chi dang Sakamoto Days.
 * Do 2026-11-25: 5/5 chuong mau (dau/giua/cuoi) doc duoc, anh jpeg, khong can Referer,
 * thieu User-Agent thi 403.
 *
 * Hop dong "khong goi mang": popular/latest/search/details tra HANG SO; chi danh sach chuong va
 * trang anh goi mang.
 *
 * Danh sach chuong: luoi `div.chapter-grid` tren TRANG CHU (284 link, moi nhat truoc).
 * KHONG dung hai nut "Doc tu dau"/"Chapter moi nhat" o dau trang (nut "moi nhat" tro toi chuong 251, sai).
 * Trang chuong: /doc-truyen-tranh-sakamoto-days-chapter-<n>/, anh lazy-load: `src` la SVG gia,
 * anh that o `data-src` trong `div.entry-content`.
 */
@Source
abstract class SakamotoDaysTruyen : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
    }

    private val theManga: SManga
        get() = SManga.create().apply {
            url = MANGA_URL
            title = MANGA_TITLE
            author = "Suzuki Yuto"
            artist = "Suzuki Yuto"
            status = SManga.ONGOING
            genre = "Hành động, Hài hước, Sát thủ"
            thumbnail_url = "$baseUrl/wp-content/uploads/2026/01/Sakamoto_Days_vol_1.png"
            description = "Tarou Sakamoto — sát thủ huyền thoại đã giải nghệ để sống cuộc đời bình thường " +
                "bên gia đình. Nhưng quá khứ không buông tha anh và những trận chiến điên rồ bắt đầu quay trở lại.\n\n" +
                "Nguồn: sakamotodaystruyen.com."
            initialized = true
        }

    // ============================ Duyet (khong goi mang) ============================

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(listOf(theManga), false)

    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(listOf(theManga), false)

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val hit = matchesQuery(query)
        return MangasPage(if (hit) listOf(theManga) else emptyList(), false)
    }

    private fun matchesQuery(query: String): Boolean {
        val q = query.normalizeForSearch()
        if (q.isEmpty()) return true
        return ALIASES.any { alias -> (q.length >= MIN_PARTIAL_LEN && alias.contains(q)) || q.contains(alias) }
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        return theManga
    }

    // ======================= Chi tiet + danh sach chuong =======================

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val chapterList = if (fetchChapters) fetchChapterList() else chapters
        return SMangaUpdate(theManga, chapterList)
    }

    private suspend fun fetchChapterList(): List<SChapter> {
        val document = client.get("$baseUrl/", Fetch.DOCUMENT).use { it.asJsoup() }
        // Giu thu tu DOM (moi nhat truoc), khong sort theo so.
        val chapters = document.select("div.chapter-grid a[href*=$CHAPTER_SLUG]")
            .map { link ->
                SChapter.create().apply {
                    setUrlWithoutDomain(link.attr("abs:href"))
                    name = link.text().trim().ifEmpty { "Chap " + url.trim('/').substringAfterLast('-') }
                    chapter_number = CHAPTER_NUMBER.find(url)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
                }
            }
            .distinctBy { it.url }
        if (chapters.isEmpty()) error("Khong doc duoc danh sach chuong tu trang chu")
        return chapters
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/"

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Pages ================================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(baseUrl + chapter.url, Fetch.DOCUMENT).use { it.asJsoup() }
        val images = document.select("div.entry-content img")
            .map { it.attr("abs:data-src").ifEmpty { it.attr("abs:src") } }
            .filter { it.isNotBlank() && !it.startsWith("data:") }
        if (images.isEmpty()) error("Chuong khong co anh (${chapter.url})")
        return images.mapIndexed { index, url -> Page(index, imageUrl = url) }
    }

    private companion object {
        const val MANGA_URL = "/"
        const val MANGA_TITLE = "Sakamoto Days"
        const val CHAPTER_SLUG = "/doc-truyen-tranh-sakamoto-days-chapter-"
        const val MIN_PARTIAL_LEN = 3
        val CHAPTER_NUMBER = Regex("""chapter-(\d+(?:\.\d+)?)/?$""")

        // Da chuan hoa: chu thuong, bo dau.
        val ALIASES = listOf("sakamoto days", "sakamoto", "sat thu ve vuon")
    }
}

private fun String.normalizeForSearch(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .replace('đ', 'd').replace('Đ', 'D')
    .lowercase()
    .replace(Regex("\\s+"), " ")
    .trim()
