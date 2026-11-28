package eu.kanade.tachiyomi.extension.vi.baotangtruyen

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.source.SMangaUpdate
import keiyoushi.utils.asJsoup
import keiyoushi.utils.parseAs
import keiyoushi.utils.tryParseDate
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Bao Tang Truyen (baotangtruyen.net) — site Laravel.
 * Do 2026-11-25: 6 bo x 3 chuong = 18/18 doc duoc (jpg/png/webp), anh o net.imgchapter.store,
 * khong can Referer, thieu User-Agent thi 403.
 *
 * Anh chuong KHONG nam trong HTML: trang chuong chi co `input#chapter_id`, anh lay bang
 * POST /api/comics/changeServer (id=<chapter_id>). Do duoc: khong can cookie, khong can CSRF.
 */
@Source
abstract class BaoTangTruyen : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
    }

    // ============================== Popular ===============================

    override suspend fun getPopularManga(page: Int): MangasPage = fetchCatalog("danh-sach/truyen-pho-bien", page)

    // =============================== Latest ===============================

    override suspend fun getLatestUpdates(page: Int): MangasPage = fetchCatalog("danh-sach/truyen-moi-cap-nhat", page)

    private suspend fun fetchCatalog(path: String, page: Int): MangasPage {
        val url = "$baseUrl/$path".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .build()
        val document = client.get(url, Fetch.DOCUMENT).use { it.asJsoup() }
        val mangas = document.select(".comic-grid .comic-card").mapNotNull { card ->
            val link = card.selectFirst("a.c-title") ?: return@mapNotNull null
            SManga.create().apply {
                setUrlWithoutDomain(link.attr("abs:href"))
                title = link.text().trim()
                thumbnail_url = card.selectFirst("img")?.attr("abs:src")
            }
        }
        if (mangas.isEmpty()) error("Khong doc duoc danh sach truyen tu $url")
        return MangasPage(mangas, document.selectFirst("a[rel=next]") != null)
    }

    // =============================== Search ===============================

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/tim-kiem-nang-cao".toHttpUrl().newBuilder()
            .addQueryParameter("keyword", query.trim())
            .addQueryParameter("page", page.toString())
            .build()
        val document = client.get(url, Fetch.DOCUMENT).use { it.asJsoup() }
        val mangas = document.select(".adv-result-grid a.story-card").map { card ->
            SManga.create().apply {
                setUrlWithoutDomain(card.attr("abs:href"))
                title = card.selectFirst(".story-name")?.text()?.trim().orEmpty()
                thumbnail_url = card.selectFirst("img")?.attr("abs:src")
            }
        }
        // Tim co tu khoa: 0 ket qua la hop le.
        return MangasPage(mangas, document.selectFirst("a[rel=next]") != null)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        val slug = url.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        if (slug in RESERVED_PATHS || url.pathSegments.size != 1) return null
        val manga = SManga.create().apply { this.url = "/$slug" }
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
        title = document.selectFirst("h1.info-title")?.attr("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: document.selectFirst("h1.info-title")?.text()?.removeSuffix(" - Bảo tàng truyện")
                ?.removePrefix("Truyện ")?.trim()
            ?: manga.title
        thumbnail_url = document.selectFirst("img[itemprop=image]")?.attr("abs:src")
        author = rowValue(document, "Tác giả")?.takeUnless { it.equals("Đang cập nhật", true) }
        genre = document.select(".genre-val a.genre-link").joinToString { it.text().trim() }.ifEmpty { null }
        status = when (rowValue(document, "Trạng thái")) {
            "Đang tiến hành" -> SManga.ONGOING
            "Hoàn thành" -> SManga.COMPLETED
            "Tạm ngưng" -> SManga.ON_HIATUS
            else -> SManga.UNKNOWN
        }
        // Trang bo khong co o mo ta rieng (do tren 3 bo); khong bia noi dung.
        description = document.selectFirst(".info-desc, .info-content, [itemprop=description]")?.text()?.trim()
    }

    private fun rowValue(document: Document, label: String): String? = document.select(".meta-row")
        .firstOrNull { it.selectFirst(".lbl")?.text()?.trim()?.startsWith(label) == true }
        ?.selectFirst(".val")?.text()?.trim()?.ifEmpty { null }

    // Trang liet ke san thu tu moi nhat truoc; giu nguyen thu tu DOM.
    private fun parseChapters(document: Document): List<SChapter> {
        val chapters = document.select("li.chapter-item").mapNotNull { row ->
            val link = row.selectFirst("a.chap-name") ?: return@mapNotNull null
            SChapter.create().apply {
                setUrlWithoutDomain(link.attr("abs:href"))
                name = link.text().trim()
                chapter_number = CHAPTER_NUMBER.find(name)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
                date_upload = dateFormat.tryParseDate(row.selectFirst(".chap-time")?.text()?.trim())
            }
        }
        return chapters.distinctBy { it.url }
    }

    override fun getMangaUrl(manga: SManga): String = baseUrl + manga.url

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Pages ================================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(baseUrl + chapter.url, Fetch.DOCUMENT).use { it.asJsoup() }
        val chapterId = document.selectFirst("input#chapter_id")?.attr("value")?.takeIf { it.isNotBlank() }
            ?: error("Khong thay chapter_id trong trang chuong ${chapter.url}")
        val body = FormBody.Builder().add("id", chapterId).build()
        val apiHeaders = headers.newBuilder()
            .add("X-Requested-With", "XMLHttpRequest")
            .add("Referer", baseUrl + chapter.url)
            .build()
        val result = client.post("$baseUrl/api/comics/changeServer", apiHeaders, Fetch.XHR, body).use {
            it.parseAs<ChangeServerDto>()
        }
        val images = result.chapter.images
        if (images.isEmpty()) error("Chuong khong co anh (chapter_id=$chapterId)")
        return images.mapIndexed { index, image -> Page(index, imageUrl = image.src) }
    }

    private companion object {
        val CHAPTER_NUMBER = Regex("""(\d+(?:\.\d+)?)""")
        val RESERVED_PATHS = setOf("danh-sach", "the-loai", "tim-kiem-nang-cao", "tac-gia", "login", "register")
        val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
    }
}

@Serializable
private class ChangeServerDto(val chapter: ChapterImagesDto)

@Serializable
private class ChapterImagesDto(val images: List<ImageDto> = emptyList())

@Serializable
private class ImageDto(val src: String)
