package eu.kanade.tachiyomi.extension.vi.luutrucuawibu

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
import keiyoushi.utils.parseAs
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import java.text.Normalizer
import java.time.OffsetDateTime

/**
 * Luu tru cua mot wibu (luutrucuawibu.blogspot.com) — blog Blogger dang truyen dich.
 * Do 2026-11-25: 7 bo x 3 chuong = 21/21 doc duoc (anh la thumbnail Google Drive, jpg/png), khong can VPN.
 *
 * Mo hinh du lieu (do tu feed JSON, khong doan):
 *  - Moi BO = mot nhan (label) chuong, vd `onepunchman`, `BugEgo`. Moi chuong = mot bai viet mang nhan do.
 *  - Moi bo co mot BAI GIOI THIEU mang nhan `info<nhan>` va nhan chung `infotruyendich` hoac `infotruyen`.
 *    Danh muc cac bo = hop hai nhan chung do (do duoc 7 + 3 = 10 bo).
 *  - Danh sach chuong: /feeds/posts/default/-/<nhan>?alt=json phan trang max-results=150.
 *  - Trang anh: noi dung bai viet, cac <img> la thumbnail Drive (sz=w1200).
 *  - Anh cuoi cua nhieu bo la quang cao chung (id 1hq0GpEa1ScVtNVLrjMEkAmYC5TJ_YLpH) -> bo.
 *    KHONG loc theo `sz=s3000`: bai cu dung sz=s3000 cho TAT CA trang truyen (do tren OPM chuong 1, 139).
 */
@Source
abstract class LuuTruCuaWibu : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
    }

    // ============================== Danh muc ===============================

    private suspend fun fetchSeries(): List<SManga> {
        val result = linkedMapOf<String, SManga>()
        for (metaLabel in META_LABELS) {
            val feed = fetchFeed("/feeds/posts/default/-/$metaLabel", max = 50)
            for (entry in feed.entry) {
                val seriesLabel = entry.category.map { it.term }
                    .firstOrNull { it.startsWith("info") && it !in META_LABELS }
                    ?.removePrefix("info") ?: continue
                result.getOrPut(seriesLabel) { parseInfo(seriesLabel, entry) }
            }
        }
        if (result.isEmpty()) error("Khong doc duoc danh muc bo truyen tu feed")
        return result.values.toList()
    }

    private fun parseInfo(label: String, entry: Entry): SManga = SManga.create().apply {
        url = label
        title = entry.title.value.trim()
        val doc = Jsoup.parse(entry.content?.value.orEmpty())
        doc.select("style, script").remove()
        thumbnail_url = doc.selectFirst(".wibu-cover")?.let { it.attr("src").ifEmpty { it.selectFirst("img")?.attr("src") } }
            ?: doc.selectFirst("img")?.attr("src")
        val rows = doc.select(".wibu-meta-row").associate {
            it.selectFirst(".wibu-label")?.text()?.trim()?.removeSuffix(":")?.trim().orEmpty() to
                it.selectFirst(".wibu-value")?.text()?.trim().orEmpty()
        }
        author = rows["Tác giả"]?.ifEmpty { null }
        genre = rows["Thể loại"]?.ifEmpty { null }
        status = when (rows["Tình trạng"]) {
            "Đang tiến hành" -> SManga.ONGOING
            "Hoàn thành", "Hoàn Thành" -> SManga.COMPLETED
            else -> SManga.UNKNOWN
        }
        description = doc.selectFirst(".wibu-summary")?.text()?.trim()?.ifEmpty { null }
    }

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(fetchSeries(), false)

    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(fetchSeries(), false)

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val q = query.normalizeForSearch()
        val all = fetchSeries()
        // Tim co tu khoa: 0 ket qua la hop le.
        return MangasPage(if (q.isEmpty()) all else all.filter { it.title.normalizeForSearch().contains(q) }, false)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? = null

    // =========================== Chi tiet + chuong ===========================

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val details = if (fetchDetails) {
            val feed = fetchFeed("/feeds/posts/default/-/info${manga.url}", max = 1)
            feed.entry.firstOrNull()?.let { parseInfo(manga.url, it) } ?: manga
        } else {
            manga
        }
        val chapterList = if (fetchChapters) fetchChapters(manga.url) else chapters
        return SMangaUpdate(details, chapterList)
    }

    // Blogger gioi han 150 bai moi lan; lap theo start-index cho den khi du `total`.
    private suspend fun fetchChapters(label: String): List<SChapter> {
        val result = mutableListOf<SChapter>()
        var start = 1
        while (true) {
            val feed = fetchFeed("/feeds/posts/default/-/$label", max = PAGE_SIZE, start = start)
            result += feed.entry.mapNotNull { it.toSChapter() }
            start += PAGE_SIZE
            if (feed.entry.isEmpty() || start > feed.total) break
        }
        if (result.isEmpty()) error("Bo '$label' khong co chuong nao")
        return result // feed da sap moi nhat truoc; giu nguyen thu tu.
    }

    private fun Entry.toSChapter(): SChapter? {
        val alternate = link.firstOrNull { it.rel == "alternate" }?.href ?: return null
        return SChapter.create().apply {
            setUrlWithoutDomain(alternate)
            name = title.value.trim()
            chapter_number = CHAPTER_NUMBER.find(title.value)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
            date_upload = runCatching { OffsetDateTime.parse(published.value).toInstant().toEpochMilli() }.getOrDefault(0L)
        }
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/search/label/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Trang anh ===============================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val url = "$baseUrl/feeds/posts/default".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "json")
            .addQueryParameter("path", chapter.url)
            .build()
        val feed = client.get(url, Fetch.XHR).use { it.parseAs<FeedRoot>() }.feed
        val content = feed.entry.firstOrNull()?.content?.value ?: error("Khong thay bai viet ${chapter.url}")
        val images = Jsoup.parse(content).select("img[src]")
            .map { it.attr("src") }
            .filterNot { it.contains(PROMO_IMAGE_ID) } // anh quang cao chung cuoi chuong (do 2026-11-25)
        if (images.isEmpty()) error("Chuong khong co anh (${chapter.url})")
        return images.mapIndexed { index, src -> Page(index, imageUrl = src) }
    }

    private suspend fun fetchFeed(path: String, max: Int, start: Int = 1): Feed {
        val url = "$baseUrl$path".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "json")
            .addQueryParameter("max-results", max.toString())
            .addQueryParameter("start-index", start.toString())
            .build()
        return client.get(url, Fetch.XHR).use { it.parseAs<FeedRoot>() }.feed
    }

    private companion object {
        const val PAGE_SIZE = 150
        const val PROMO_IMAGE_ID = "1hq0GpEa1ScVtNVLrjMEkAmYC5TJ_YLpH"
        val META_LABELS = listOf("infotruyendich", "infotruyen")
        val CHAPTER_NUMBER = Regex("""Chương\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    }
}

private fun String.normalizeForSearch(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .replace('đ', 'd').replace('Đ', 'D')
    .lowercase()
    .replace(Regex("\\s+"), " ")
    .trim()
