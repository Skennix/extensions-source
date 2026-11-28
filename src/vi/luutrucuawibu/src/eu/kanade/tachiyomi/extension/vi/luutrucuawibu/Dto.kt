package eu.kanade.tachiyomi.extension.vi.luutrucuawibu

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Blogger JSON feed: moi gia tri chuoi nam trong {"$t": "..."}.

@Serializable
class FeedRoot(val feed: Feed)

@Serializable
class Feed(
    val entry: List<Entry> = emptyList(),
    @SerialName("openSearch\$totalResults") private val totalResults: Text? = null,
) {
    val total: Int get() = totalResults?.value?.toIntOrNull() ?: entry.size
}

@Serializable
class Entry(
    val title: Text,
    val published: Text,
    val content: Text? = null,
    val category: List<Category> = emptyList(),
    val link: List<Link> = emptyList(),
)

@Serializable
class Text(@SerialName("\$t") val value: String)

@Serializable
class Category(val term: String)

@Serializable
class Link(val rel: String, val href: String)
