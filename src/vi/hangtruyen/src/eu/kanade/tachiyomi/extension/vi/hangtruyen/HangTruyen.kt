package eu.kanade.tachiyomi.extension.vi.hangtruyen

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
import org.jsoup.nodes.Document
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * HangTruyen (hangtruyen.online) — HTML thuan.
 * Bo cuc do 2026-11-25:
 *  - bo:     /truyen-tranh/<slug>      chuong: /truyen-tranh/<slug>/chapter-<n>
 *  - moi cap nhat: /new?page=N (36 bo/trang);  pho bien: /tim-kiem?sort=view_desc&page=N (10 bo/trang)
 *  - tim kiem: /tim-kiem?keyword=<tu khoa>&page=N  (tham so `q`/`search` bi bo qua — chi `keyword` loc that)
 *  - phan trang: ul.pagination, trang sau co a[rel=next]; vuot trang cuoi cua /new tra HTTP 404.
 * Anh chuong nam o `img.reading-img` (thuoc tinh data-original). Phan tich o ghi chu `isJunk`.
 */
@Source
abstract class HangTruyen : KeiSource() {

    // Trang bo rat nang (do 2026-11-25: 1-3 MB, 17-20 s voi bo dai ky) -> nang timeout doc len 90 s,
    // mac dinh 30 s lam fetchManga timeout o cac bo nhieu chuong.
    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
        readTimeout(90, TimeUnit.SECONDS)
        callTimeout(2, TimeUnit.MINUTES)
    }

    // ============================== Popular ===============================

    override suspend fun getPopularManga(page: Int): MangasPage = fetchList("$baseUrl/tim-kiem", page, sort = "view_desc")

    // =============================== Latest ===============================

    override suspend fun getLatestUpdates(page: Int): MangasPage = fetchList("$baseUrl/new", page)

    // =============================== Search ===============================

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        if (query.isBlank()) return getLatestUpdates(page)
        return fetchList("$baseUrl/tim-kiem", page, keyword = query.trim(), sort = "updated_at_desc", allowEmpty = true)
    }

    private suspend fun fetchList(
        base: String,
        page: Int,
        keyword: String = "",
        sort: String = "",
        allowEmpty: Boolean = false,
    ): MangasPage {
        val url = base.toHttpUrl().newBuilder().apply {
            if (keyword.isNotEmpty()) addQueryParameter("keyword", keyword)
            if (sort.isNotEmpty()) addQueryParameter("sort", sort)
            addQueryParameter("page", page.toString())
        }.build()
        val document = client.get(url, Fetch.DOCUMENT).use { it.asJsoup() }
        val mangas = document.select(".m-post").mapNotNull { card ->
            val link = card.selectFirst("h3.m-name a") ?: return@mapNotNull null
            SManga.create().apply {
                setUrlWithoutDomain(link.attr("abs:href"))
                title = link.text().trim()
                thumbnail_url = card.selectFirst("img")?.let { it.attr("abs:data-original").ifEmpty { it.attr("abs:data-src") } }
            }
        }
        if (mangas.isEmpty() && !allowEmpty) error("Khong doc duoc danh sach truyen tu $url")
        return MangasPage(mangas, document.selectFirst("ul.pagination a[rel=next]") != null)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        if (url.pathSegments.firstOrNull() != "truyen-tranh" || url.pathSegments.size < 2) return null
        val manga = SManga.create().apply { this.url = "/truyen-tranh/${url.pathSegments[1]}" }
        return getMangaUpdate(manga, emptyList(), fetchDetails = true, fetchChapters = false).manga
    }

    // =========================== Manga Details ============================

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val document = client.get(baseUrl + manga.url, Fetch.DOCUMENT).use { it.asJsoup() }
        val details = if (fetchDetails) parseDetails(document, manga) else manga
        val chapterList = if (fetchChapters) parseChapters(document) else chapters
        return SMangaUpdate(details, chapterList)
    }

    private fun parseDetails(document: Document, manga: SManga): SManga = SManga.create().apply {
        url = manga.url
        title = document.selectFirst("h1.title-detail")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: manga.title
        thumbnail_url = document.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
        author = document.selectFirst(".list-info .author p")?.text()?.trim()
            ?.takeUnless { it.isEmpty() || it.equals("Đang cập nhật", true) }
        status = when (document.selectFirst(".list-info .status p")?.text()?.trim()) {
            "Đang tiến hành" -> SManga.ONGOING
            "Hoàn thành" -> SManga.COMPLETED
            else -> SManga.UNKNOWN
        }
        genre = (document.select(".col-main-info .kind a").map { it.text() } + document.select(".m-tags a").map { it.text() })
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString().ifEmpty { null }
        description = document.selectFirst(".sort-des .line-clamp")?.text()?.trim()?.ifEmpty { null }
    }

    // Trang liet ke san thu tu moi nhat truoc; giu nguyen thu tu DOM, khong sort theo so.
    private fun parseChapters(document: Document): List<SChapter> = document.select(".list-chapters .l-chapter")
        .mapNotNull { row ->
            val link = row.selectFirst("a.ll-chap") ?: return@mapNotNull null
            SChapter.create().apply {
                setUrlWithoutDomain(link.attr("abs:href"))
                name = link.text().trim()
                chapter_number = CHAPTER_NUMBER.find(link.attr("href"))?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
                date_upload = parseRelativeDate(row.selectFirst(".ll-update")?.text())
            }
        }
        .distinctBy { it.url }

    // "3 giờ trước", "5 ngày trước", "1 năm trước"...
    private fun parseRelativeDate(text: String?): Long {
        val match = RELATIVE_DATE.find(text.orEmpty()) ?: return 0L
        val amount = match.groupValues[1].toIntOrNull() ?: return 0L
        val field = when (match.groupValues[2]) {
            "giây" -> Calendar.SECOND
            "phút" -> Calendar.MINUTE
            "giờ" -> Calendar.HOUR_OF_DAY
            "ngày" -> Calendar.DAY_OF_MONTH
            "tuần" -> Calendar.WEEK_OF_YEAR
            "tháng" -> Calendar.MONTH
            "năm" -> Calendar.YEAR
            else -> return 0L
        }
        return Calendar.getInstance().apply { add(field, -amount) }.timeInMillis
    }

    override fun getMangaUrl(manga: SManga): String = baseUrl + manga.url

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Pages ================================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(baseUrl + chapter.url, Fetch.DOCUMENT).use { it.asJsoup() }
        val images = document.select("img.reading-img")
            .map { it.attr("abs:data-original").ifEmpty { it.attr("abs:data-src") }.ifEmpty { it.attr("abs:src") } }
            .filter { it.isNotBlank() && !isJunk(it) }
        if (images.isEmpty()) error("Chuong khong co anh (${chapter.url})")
        return images.mapIndexed { index, url -> Page(index, imageUrl = url) }
    }

    /** Anh dau chuong `nettruyenviet.webp` (watermark, tra 404 tren 8/8 bo do duoc) — khong phai trang truyen. */
    private fun isJunk(url: String): Boolean = url.endsWith("/nettruyenviet.webp")

    private companion object {
        val CHAPTER_NUMBER = Regex("""chapter-(\d+(?:\.\d+)?)/?$""")
        val RELATIVE_DATE = Regex("""(\d+)\s*(giây|phút|giờ|ngày|tuần|tháng|năm)""")
    }
}
