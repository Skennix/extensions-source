package eu.kanade.tachiyomi.extension.vi.truyenvn

import eu.kanade.tachiyomi.multisrc.madara.Madara
import keiyoushi.annotation.Source
import java.time.format.DateTimeFormatter
import java.util.Locale

// Cu (libVersion 1.4): useNewChapterEndpoint = true, useLoadMoreRequest = Never. Khuon Madara moi bo hai co do:
// chuong lay bang ChapterMode.MangaAjax (POST <bo>/ajax/chapters/), danh sach dung duong mac dinh cua khuon.
@Source
abstract class TruyenVN : Madara() {
    override val chapterDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
    override val chapterMode = ChapterMode.MangaAjax
    override val mangaSubString = "truyen-tranh"
}
