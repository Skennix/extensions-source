package eu.kanade.tachiyomi.extension.vi.vivicomic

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
import keiyoushi.utils.tryParseDate
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * ViviComic (vivicomic.com) — HTML thuan.
 * Do 2026-11-25: 6 bo x 3 chuong doc duoc, anh o imgx.online / cdn.vivicomic.com (jpg/png/webp),
 * khong can Referer, thieu User-Agent thi 403.
 *
 * Bo cuc:
 *  - bo:    /truyen-tranh/<slug>
 *  - chuong: /<slug>-chap-<n>   (nam o goc, KHONG nam duoi /truyen-tranh/)
 *  - danh sach: /danh-sach-truyen?sort=<views|newest|name>&page=N (mac dinh = moi cap nhat)
 *  - tim kiem:  /tim-kiem?q=<tu khoa>&page=N
 * Trang danh sach co them widget bang xep hang (div.rank-item) ⇒ chi doc `.comic-grid .comic-card`.
 */
@Source
abstract class ViviComic : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
    }

    // ============================== Popular ===============================

    override suspend fun getPopularManga(page: Int): MangasPage = fetchList("$baseUrl/danh-sach-truyen", page, sort = "views")

    // =============================== Latest ===============================

    override suspend fun getLatestUpdates(page: Int): MangasPage = fetchList("$baseUrl/danh-sach-truyen", page)

    // =============================== Search ===============================

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        if (query.isBlank()) return getLatestUpdates(page)
        return fetchList("$baseUrl/tim-kiem", page, query = query.trim(), allowEmpty = true)
    }

    private suspend fun fetchList(
        base: String,
        page: Int,
        sort: String = "",
        query: String = "",
        allowEmpty: Boolean = false,
    ): MangasPage {
        val url = base.toHttpUrl().newBuilder().apply {
            if (query.isNotEmpty()) addQueryParameter("q", query)
            if (sort.isNotEmpty()) addQueryParameter("sort", sort)
            addQueryParameter("page", page.toString())
        }.build()
        val document = client.get(url, Fetch.DOCUMENT).use { it.asJsoup() }
        val mangas = document.select(".comic-grid .comic-card").mapNotNull { card ->
            val link = card.selectFirst("h3.comic-card-title a") ?: card.selectFirst("a[href*=/truyen-tranh/]")
                ?: return@mapNotNull null
            SManga.create().apply {
                setUrlWithoutDomain(link.attr("abs:href"))
                title = link.text().trim().ifEmpty { card.selectFirst("img")?.attr("alt").orEmpty() }
                thumbnail_url = card.selectFirst("img")?.attr("abs:src")
            }
        }
        if (mangas.isEmpty() && !allowEmpty) error("Khong doc duoc danh sach truyen tu $url")
        // Nut ">" cuoi thanh phan trang chi co khi con trang sau.
        val hasNext = document.selectFirst(".pagination a.page-link i.fa-chevron-right") != null
        return MangasPage(mangas, hasNext)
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
        title = document.selectFirst("h1.comic-title")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: manga.title
        thumbnail_url = document.selectFirst(".comic-detail-cover img")?.attr("abs:src")
        status = when (metaValue(document, "Trạng thái")) {
            "Đang tiến hành" -> SManga.ONGOING
            "Hoàn thành" -> SManga.COMPLETED
            else -> SManga.UNKNOWN
        }
        // Site khong co mo ta / the loai rieng cho tung bo (do tren 4 bo); chi co o "Loai".
        genre = metaValue(document, "Loại")
    }

    private fun metaValue(document: Document, label: String): String? = document.select(".meta-item")
        .firstOrNull { it.selectFirst(".meta-label")?.text()?.trim() == label }
        ?.selectFirst(".meta-value")?.text()?.trim()?.ifEmpty { null }

    // Trang liet ke san thu tu moi nhat truoc; giu nguyen thu tu DOM, khong sort theo so.
    private fun parseChapters(document: Document): List<SChapter> = document.select("#chapterList a.chapter-item")
        .map { row ->
            SChapter.create().apply {
                setUrlWithoutDomain(row.attr("abs:href"))
                name = row.selectFirst(".chap-name")?.text()?.trim().orEmpty()
                chapter_number = CHAPTER_NUMBER.find(row.attr("href"))?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
                date_upload = dateFormat.tryParseDate(row.selectFirst(".chap-date")?.text()?.trim())
            }
        }
        .distinctBy { it.url }

    override fun getMangaUrl(manga: SManga): String = baseUrl + manga.url

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Pages ================================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(baseUrl + chapter.url, Fetch.DOCUMENT).use { it.asJsoup() }
        // Logo header/footer nam ngoai `.reader-content`.
        val images = document.select(".reader-content .reader-page img")
            .mapNotNull { (it.attr("abs:data-src").ifEmpty { it.attr("abs:src") }).takeIf(String::isNotBlank) }
        if (images.isEmpty()) error("Chuong khong co anh (${chapter.url})")
        return images.mapIndexed { index, url -> Page(index, imageUrl = url) }
    }

    private companion object {
        val CHAPTER_NUMBER = Regex("""-chap-(\d+(?:\.\d+)?)/?$""")
        val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
    }
}
