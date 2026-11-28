package eu.kanade.tachiyomi.extension.vi.pokemonspecial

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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import java.text.Normalizer
import java.time.OffsetDateTime

/**
 * Pokemon Dac Biet (pokemonspecial.com) — DANG MOT BO (Blogger): Pokemon Special (Pokemon Adventures)
 * gom nhieu "arc" = nhan Blogger (rgb, yel, gsc, rs, ...).
 * Do 2026-11-25: 17 arc x 3 chuong = 51/51 doc duoc (anh blogger.googleusercontent.com / wordpress, png/jpg),
 * khong can VPN.
 *
 * Do tu feed JSON: tong bai = tong cac nhan (754 = 754, khong bai nao co 2 nhan) nen MOI bai la mot chuong.
 * Lay theo tung nhan arc (feed chung bo sot 111 bai). Chuong cuoi nhieu bai la trang CREDIT.png (nhom dich) - giu nguyen.
 *
 * Thu tu chuong: DOM cua feed theo ngay dang khong khop thu tu doc, nen sap theo (thu tu arc, so chuong trong arc).
 */
@Source
abstract class PokemonSpecial : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(3)
    }

    private val theManga: SManga
        get() = SManga.create().apply {
            url = MANGA_URL
            title = MANGA_TITLE
            author = "Kusaka Hidenori, Mato"
            status = SManga.ONGOING
            genre = "Phiêu lưu, Hành động, Pokémon"
            thumbnail_url = COVER
            description = "Pokémon Đặc Biệt (Pokémon Special / Pokémon Adventures) — bản tiếng Việt đầy đủ qua các " +
                "arc từ Red/Green/Blue tới Scarlet/Violet.\n\nNguồn: pokemonspecial.com."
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
        if (url.host.removePrefix("www.") != baseUrl.toHttpUrl().host.removePrefix("www.")) return null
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
        // Feed chung /feeds/posts/summary BO SOT bai (do 2026-11-25: chi tra 643/754), feed theo nhan thi du,
        // nen lay tung arc rieng. Hang arc = vi tri nhan trong ARC_ORDER.
        val keyed = mutableListOf<Pair<Pair<Int, Float>, SChapter>>()
        ARC_ORDER.forEachIndexed { arcRank, label ->
            var start = 1
            while (true) {
                val url = "$baseUrl/feeds/posts/summary/-/$label".toHttpUrl().newBuilder()
                    .addQueryParameter("alt", "json")
                    .addQueryParameter("max-results", PAGE_SIZE.toString())
                    .addQueryParameter("start-index", start.toString())
                    .build()
                val feed = client.get(url, Fetch.XHR).use { it.parseAs<FeedRoot>() }.feed
                feed.entry.mapNotNullTo(keyed) { it.toChapterWithKey(arcRank) }
                start += PAGE_SIZE
                if (feed.entry.isEmpty() || start > feed.total) break
            }
        }
        val chapters = keyed
            .sortedWith(compareByDescending<Pair<Pair<Int, Float>, SChapter>> { it.first.first }.thenByDescending { it.first.second })
            .map { it.second }
            .distinctBy { it.url }
        if (chapters.isEmpty()) error("Khong doc duoc chuong nao tu feed")
        return chapters
    }

    /** Tra ve ((hang arc, so trong arc), chuong). */
    private fun Entry.toChapterWithKey(arcRank: Int): Pair<Pair<Int, Float>, SChapter>? {
        val alternate = link.firstOrNull { it.rel == "alternate" }?.href ?: return null
        val number = NUMBER.find(title.value)?.groupValues?.get(1)?.toFloatOrNull()
        val chapter = SChapter.create().apply {
            setUrlWithoutDomain(alternate)
            name = title.value.trim()
            // So chuong toan cuc chi dung cho arc cu ("Chuong NNN"); arc CORO2 danh so lai tu 001.
            chapter_number = if (title.value.contains("Chương")) number ?: -1f else -1f
            date_upload = runCatching { OffsetDateTime.parse(published.value).toInstant().toEpochMilli() }.getOrDefault(0L)
        }
        return (arcRank to (number ?: 0f)) to chapter
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/"

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    // =============================== Pages ================================

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val url = "$baseUrl/feeds/posts/default".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "json")
            .addQueryParameter("path", chapter.url)
            .build()
        val feed = client.get(url, Fetch.XHR).use { it.parseAs<FeedRoot>() }.feed
        val content = feed.entry.firstOrNull()?.content?.value ?: error("Khong thay bai viet ${chapter.url}")
        val images = Jsoup.parse(content).select("img[src]").map { it.attr("src") }
        if (images.isEmpty()) error("Chuong khong co anh (${chapter.url})")
        return images.mapIndexed { index, src -> Page(index, imageUrl = src) }
    }

    private companion object {
        const val MANGA_URL = "/"
        const val MANGA_TITLE = "Pokémon Đặc Biệt"
        const val PAGE_SIZE = 150
        const val MIN_PARTIAL_LEN = 3
        const val COVER = "https://blogger.googleusercontent.com/img/b/R29vZ2xl/AVvXsEi4KF2_qBF9ST1f78iysKGiE5EKMc8r6K9aUGEDIX0INOpN6rDz1MAuRTxpXnZ0GWe5vhYY7uJN1aSiAyVXnaaCoN6M6oubnYR9069YzpLfiRpapUZIHBeyW6uqm22Kj4SFHNEmwo0OKnkbfiykT67e60QhFfMro_gn7bsIx2AFH3lXkUSHbSxVsKpmgd6O/w1200-h630-p-k-no-nu/000.jpg"

        // Thu tu doc cua cac arc (nhan Blogger); "champ" (Festival of Champions) la ngoai truyen, xep cuoi.
        val ARC_ORDER = listOf(
            "rgb", "yel", "gsc", "rs", "frlg", "rald", "dp", "pla", "hgss", "bw", "b2w2", "xy", "oras", "sm", "swsh", "sv", "champ",
        )
        val NUMBER = Regex("""(?:Chương|Chapter)\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)

        // Da chuan hoa: chu thuong, bo dau.
        val ALIASES = listOf("pokemon dac biet", "pokemon special", "pokemon adventures", "pokemon")
    }
}

@Serializable
private class FeedRoot(val feed: Feed)

@Serializable
private class Feed(
    val entry: List<Entry> = emptyList(),
    @SerialName("openSearch\$totalResults") private val totalResults: Text? = null,
) {
    val total: Int get() = totalResults?.value?.toIntOrNull() ?: entry.size
}

@Serializable
private class Entry(
    val title: Text,
    val published: Text,
    val content: Text? = null,
    val category: List<Category> = emptyList(),
    val link: List<Link> = emptyList(),
)

@Serializable
private class Text(@SerialName("\$t") val value: String)

@Serializable
private class Category(val term: String)

@Serializable
private class Link(val rel: String, val href: String)

private fun String.normalizeForSearch(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .replace('đ', 'd').replace('Đ', 'D')
    .lowercase()
    .replace(Regex("\\s+"), " ")
    .trim()
