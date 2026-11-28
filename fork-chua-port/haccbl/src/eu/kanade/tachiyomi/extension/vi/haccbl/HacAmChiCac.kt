package eu.kanade.tachiyomi.extension.vi.haccbl

import eu.kanade.tachiyomi.multisrc.initmanga.AesDecrypt
import eu.kanade.tachiyomi.multisrc.initmanga.InitManga
import eu.kanade.tachiyomi.source.model.Page
import keiyoushi.annotation.Source
import org.jsoup.nodes.Document

/**
 * haccbl.xyz ("Hắc Ám Chi Các") — module MỎNG trên khuôn [InitManga] có sẵn của repo.
 *
 * 🔴 Khuôn được chọn bằng ĐO CẤU TRÚC, không bằng tên. Site khai `wp-content/themes/init-manga`,
 * nhưng trùng tên là chưa đủ — repo đã trả giá bốn lần vì khớp theo tên. Bằng chứng thật là markup
 * khớp đúng selector mặc định của lib (đo 2026-09-08 trên `/manga/`):
 *
 *   | thứ lib trông chờ            | đo được |
 *   | `div.manga-item-grid`        | **24**  |
 *   | `div.uk-panel`               | **34**  |
 *   | `head link[rel=next]`        | có (`/manga/page/2/`) |
 *   | `div.chapter-item` (trang bộ)| **có**, link `/manga/<slug>/chapter-N/` |
 *
 * ── Ba thứ LỆCH so với mặc định của lib (lib sinh ra cho các site Thổ Nhĩ Kỳ) ─────────────────
 *
 * 🔴 **`mangaUrlDirectory = "manga"`**, mặc định là `seri`. Đo: `/manga/` trả **200** với 33 link
 *    bộ; đường `/seri/` không tồn tại ở site này.
 *
 * 🔴 **`latestUrlSlug = "moi-cap-nhat"`**, mặc định là `son-guncellemeler` (tiếng Thổ). Đo cả sáu
 *    ứng viên thay vì đoán một cái:
 *
 *      | slug                  | HTTP | ô kết quả |
 *      | `moi-cap-nhat`        | **200** | **24** |
 *      | `truyen-moi-cap-nhat` | 404 | 0 |
 *      | `cap-nhat-moi`        | 404 | 0 |
 *      | `son-guncellemeler`   | 404 | 0 |
 *      | `moi-nhat`            | 404 | 0 |
 *      | `danh-sach-a-z`       | 200 | **0** ← trang 200 mà KHÔNG có ô nào: mã 200 một mình không đủ |
 *
 *    ⚠️ Dòng cuối là lý do phải đếm ô chứ không chỉ đọc mã HTTP. Để nguyên slug Thổ thì tab "Mới
 *    cập nhật" trả rỗng, và 404 của WordPress vẫn là một trang hợp lệ — không có gì báo lỗi.
 *
 * 🔴 **`dateFormatStr` mang MÚI GIỜ**: site in `2026-09-07T15:39:26+07:00` (đọc từ thẻ `<time
 *    datetime>`), còn mặc định của lib là `yyyy-MM-dd'T'HH:mm:ss` — không có phần `+07:00` nên
 *    `SimpleDateFormat` trả về mốc `0` cho MỌI chương, im lặng.

 * ── Phần TRANG ẢNH (V-G28, đo 2026-11-19 trên 7 chương / 6 bộ) ────────────────────────────────
 *
 * 🔴 Khuôn [InitManga.pageListParse] giải mã ĐƯỢC chương của site này, nhưng rồi lấy `src` của mọi thẻ `img`:
 * ảnh thật là ảnh LƯỜI (`src` = SVG `data:` giữ chỗ, URL thật ở `data-original-src`), lại trộn banner quảng cáo + ảnh
 * mở đầu/kết thúc của bộ khác ⇒ trả về ảnh SAI/không tải được IM LẶNG (ca "tải về 400" của nguồn này). Xem [HacTrang].
 *
 * Giải mã vẫn dùng [AesDecrypt] của khuôn (không viết lại); chỉ phần CHỌN TRANG là của module này. Giải mã được mà không nhận
 * ra trang nào ⇒ NÉM lỗi (chương hiện lỗi, không hiện ảnh bừa).
 */
@Source
abstract class HacAmChiCac : InitManga() {

    // 🔴 CẢ BA dùng `get() =`, KHÔNG dùng `= "..."`. Đây là bẫy THỨ TỰ KHỞI TẠO của Kotlin, và nó
    // đã nổ thật khi cài bản đầu vào Suwayomi 2026-09-08:
    //
    //   java.lang.NullPointerException
    //     at java.text.SimpleDateFormat.<init>
    //     at ...InitManga.<init>
    //
    // Lớp cha có `private val fallbackDateFormatter = SimpleDateFormat(dateFormatStr, Locale.ROOT)`
    // chạy TRONG hàm dựng của CHA. Override bằng thuộc tính có backing field thì field của CON chưa
    // được gán lúc đó ⇒ cha đọc ra `null`. Dùng getter thì nó trả hằng ngay, không phụ thuộc thứ tự.
    //
    // ⚠️ Lỗi này KHÔNG lộ lúc biên dịch, KHÔNG lộ lúc build jar — jar ra bình thường, chỉ nổ lúc
    // Suwayomi dựng lớp. Cùng lý do skill bắt phải CÀI THẬT sau mỗi giai đoạn có logic mới.
    // `popularUrlSlug` của lib cũng khởi tạo từ `mangaUrlDirectory` nên cùng một bẫy.

    override val mangaUrlDirectory get() = "manga"

    override val latestUrlSlug get() = "moi-cap-nhat"

    override val dateFormatStr get() = "yyyy-MM-dd'T'HH:mm:ssXXX"

    override fun pageListParse(document: Document): List<Page> {
        // Chương không mã hoá: để khuôn tự xử (đường quét `div#chapter-content`).
        val maHoa = HacTrang.layDuLieuMaHoa(document) ?: return super.pageListParse(document)

        val noiDung = AesDecrypt.decryptLayered(document.html(), maHoa.ciphertext, maHoa.iv, maHoa.salt)
            ?: throw Exception("Không giải mã được nội dung chương (site đổi khoá hoặc thuật toán?)")

        val trang = HacTrang.locTrang(noiDung, baseUrl)
        if (trang.isEmpty()) {
            throw Exception("Giải mã được chương nhưng không nhận ra ảnh trang nào (site đổi cấu trúc?)")
        }

        return trang.mapIndexed { i, url -> Page(i, imageUrl = url) }
    }
}
