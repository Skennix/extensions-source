package eu.kanade.tachiyomi.extension.vi.kingdomhoiquan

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
import keiyoushi.utils.parseAs
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Normalizer
import java.util.Locale

/**
 * Kingdom Hoi Quan (kingdomhoiquan.com) — DANG MOT BO: site chi dang dung Kingdom.
 * Do 2026-11-25: 12/12 chuong mau (dau/giua/cuoi + chuong le 52.5, 250.5) doc duoc, anh webp/jpg,
 * khong can Referer, thieu User-Agent thi 403.
 *
 * Hop dong "khong goi mang": popular/latest/search/details tra HANG SO trong ma (app co chuc nang
 * "Tim moi nguon" ban search toi moi nguon dang cai). Chi danh sach chuong va trang anh moi goi mang.
 *
 * Danh sach chuong: tep JSON tinh /wp-content/uploads/khq/list.json = {"c":[[id,thoi_gian_giay],...]}
 * moi nhat truoc; id = so chuong x 10 (8930 -> chuong 893, 525 -> chuong 52.5).
 * Trang chuong: /chap/<so>/ (so le bo ".0"), anh lazy-load o thuoc tinh data-src.
 */
@Source
abstract class KingdomHoiQuan : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
    }

    private val theManga: SManga
        get() = SManga.create().apply {
            url = MANGA_URL
            title = MANGA_TITLE
            author = "Hara Yasuhisa"
            status = SManga.ONGOING
            genre = "Hành động, Lịch sử, Manga"
            thumbnail_url = "$baseUrl/wp-content/uploads/2026/10/kingdom-cover.webp"
            description = "Kingdom (キングダム) — Vương Giả Thiên Hạ, manga về thời Chiến Quốc Trung Hoa " +
                "và con đường thống nhất thiên hạ của Tần Thủy Hoàng.\n\nNguồn: kingdomhoiquan.com."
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
        val list = client.get("$baseUrl/wp-content/uploads/khq/list.json", Fetch.XHR).use { it.parseAs<ChapterListDto>() }
        if (list.c.isEmpty()) error("list.json khong co chuong nao")
        // list.json da sap moi nhat truoc; giu nguyen thu tu.
        return list.c.map { entry ->
            val id = entry[0].toInt()
            val seconds = entry[1]
            val label = chapterLabel(id)
            SChapter.create().apply {
                url = "/chap/$label/"
                name = "Chap $label"
                chapter_number = id / 10f
                date_upload = seconds * 1000L
            }
        }
    }

    private fun chapterLabel(id: Int): String = if (id % 10 == 0) (id / 10).toString() else "%.1f".format(Locale.ROOT, id / 10f)

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/"

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Pages ================================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(baseUrl + chapter.url, Fetch.DOCUMENT).use { it.asJsoup() }
        // Chi lay anh trang truyen (duong dan /wp-content/uploads/kq/...), bo logo/icon.
        val images = document.select("img[data-src]")
            .map { it.attr("abs:data-src") }
            .filter { it.contains("/wp-content/uploads/kq/") }
        if (images.isEmpty()) error("Chuong khong co anh (${chapter.url})")
        return images.mapIndexed { index, url -> Page(index, imageUrl = url) }
    }

    private companion object {
        const val MANGA_URL = "/"
        const val MANGA_TITLE = "Kingdom"
        const val MIN_PARTIAL_LEN = 3

        // Da chuan hoa: chu thuong, bo dau.
        val ALIASES = listOf("kingdom", "vuong gia thien ha", "kingdom hoi quan")
    }
}

@Serializable
private class ChapterListDto(val c: List<List<Long>>)

private fun String.normalizeForSearch(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .replace('đ', 'd').replace('Đ', 'D')
    .lowercase()
    .replace(Regex("\\s+"), " ")
    .trim()
