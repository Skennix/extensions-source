# Fixture — haccbl.xyz ("Hắc Ám Chi Các")

**Chụp 2026-11-19** bằng UA trình duyệt (curl), 7 chương / 6 bộ. Fixture cũ đi thì test là test dối — chụp lại khi site đổi.
Chỉ lưu HTML, **không lưu ảnh**.

| File | Vai |
|---|---|
| `trang-chuong-ai-thua-c1.html` | `/manga/ai-thua-phai-nam-duoi-galbi-taek-i/chapter-1/` RÚT GỌN: chỉ giữ NGUYÊN VĂN thẻ `<script src="data:…base64,dmFyIElua…">` mang `var InitMangaEncryptedChapter` (5376 ký tự ciphertext) |
| `giai-ma-ai-thua-c1.html` | nội dung chương SAU giải mã: 5 ảnh thật `11099/1/*-1…-5.jpg` + banner QC + `bia3.webp` + ảnh kết thúc `7069/1/0002.jpg` |
| `giai-ma-bj-alex-c1.html` | 16 ảnh thật `2042/1/` + banner + ảnh mở đầu `2034/1/0001.jpg` (src thật) + ảnh kết thúc `2034/1/0031.jpg` (LƯỜI, bộ khác) |
| `giai-ma-chua-lanh-c1.html` | 5 ảnh thật `11077/1/*-mo1…-mo5` + mở đầu/kết thúc `7069/1/000{1,2}.jpg` |
| `giai-ma-anteros-c1.html` | 9 ảnh thật `11056/1/` |
| `giai-ma-con-mua-c1.html` | 4 ảnh thật `10712/1/` |

Cách sinh `giai-ma-*`: lấy khoá `decryption_key` ở `script#init-main-js-extra` (base64 → passphrase), PBKDF2-SHA512 999 vòng
(salt hex trong gói), AES-256-CBC (iv hex trong gói) — đúng thuật toán `AesDecrypt.decryptLayered` của khuôn.

## 🔴 Vì sao đáng ghi

Giả thuyết ban đầu (BACKLOG/V-G28) là "giải mã trả rỗng rồi rơi về quét `<img>`". **Đo cho kết quả khác**: giải mã chạy được
7/7 chương. Cái hỏng là bước chọn ảnh sau giải mã (ảnh lười `data-original-src`, SVG giữ chỗ ở `src`, banner QC, ảnh mở đầu/kết
thúc của bộ khác) — xem docstring `HacTrang.kt`.
