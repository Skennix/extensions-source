package eu.kanade.tachiyomi.extension.vi.haccbl

import eu.kanade.tachiyomi.multisrc.initmanga.InitManga
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import keiyoushi.annotation.Source
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * haccbl.xyz ("Hắc Ám Chi Các") — module MỎNG trên khuôn [InitManga] (đã port sang core mới, libVersion 1.6).
 *
 * Số đo cấu trúc, đo 2026-09-08 trên `/manga/` (vẫn giữ nguyên làm cơ sở các override dưới):
 *  - đường danh sách là `manga` (mặc định khuôn là `seri`): `/manga/` 200 với 33 link bộ;
 *  - tab "Mới cập nhật" là `moi-cap-nhat` (200, 24 ô); `son-guncellemeler` mặc định 404; `danh-sach-a-z` 200 nhưng 0 ô.
 *
 * Khác bản cũ (1.4): khuôn mới đã tự giải mã chương (PBKDF2 + AES-CBC, khoá trong script) và đọc ngày chương theo [siteZone]
 * thay vì `dateFormatStr`. Phần còn thuộc module này là CHỌN TRANG: khuôn lấy `src` của mọi `img` nên lẫn banner quảng cáo
 * và ảnh kết thúc của bộ khác (đo V-G28, 2026-11-19, 7 chương / 6 bộ) ⇒ lọc bằng [HacTrang.locTheoBo] (giữ nhóm id bộ đông nhất).
 * Nhóm lọc ra rỗng ⇒ NÉM lỗi (chương hiện lỗi, không hiện ảnh bừa).
 */
@Source
abstract class HacAmChiCac : InitManga() {

    // `get() =` (không `= ...`): khuôn khởi tạo `popularUrlSlug = mangaUrlDirectory` trong hàm dựng CỦA CHA, lúc field của con chưa gán ⇒ null.
    override val mangaUrlDirectory get() = "manga"

    override val latestUrlSlug get() = "moi-cap-nhat"

    override val authorLabel get() = "Tác giả"

    override val artistLabel get() = "Họa sĩ minh họa"

    override val chapterPrefix get() = "Chương"

    override val altTitleLabel get() = "Tên khác"

    override val siteZone: ZoneId get() = ZoneOffset.ofHours(7)

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val pages = super.getPageList(chapter)
        if (pages.isEmpty()) return pages
        val urls = pages.mapNotNull { it.imageUrl }
        val giu = HacTrang.locTheoBo(urls)
        if (giu.isEmpty()) {
            throw Exception("Không nhận ra ảnh trang nào của chương (site đổi cấu trúc?)")
        }
        return giu.mapIndexed { i, url -> Page(i, imageUrl = url) }
    }
}
