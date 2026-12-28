# Strategi Rendering Simbol Matematika Xiao Ai

**Status:** dokumen perencanaan saja — belum mengubah implementasi aplikasi  
**Basis audit:** branch `main`, commit `69f0a136b44f6d9aa28d24fa43b46244b1025942`  
**Tujuan:** semua notasi matematika dari respons AI tampil sebagai rumus/simbol yang dirender, bukan sebagai karakter pembatas LaTeX (`$`, `\\(`, `\\[`) yang terlihat oleh pengguna.

> Angka akurasi di bawah adalah estimasi keyakinan teknis berdasarkan source yang diperiksa, bukan hasil benchmark atau jaminan keberhasilan. Angka harus diperbarui setelah implementasi, build, dan uji perangkat.

## 1. Temuan source code yang menjadi dasar

| Area | Kondisi aktual di `main` | Dampak terhadap strategi |
|---|---|---|
| `MessageBubble.kt` | Fungsi `MarkdownText()` memakai `AndroidView` + Android `TextView`, lalu `Markwon.setMarkdown()`. | Renderer berjalan di dalam bubble Compose yang sudah ada; UI luar tidak perlu diganti. |
| Renderer matematika | `JLatexMathPlugin.create(textSizePx)` dipasang dengan `builder.inlinesEnabled(true)`. | Mesin LaTeX sudah tersedia. Fokus awal seharusnya kompatibilitas delimiter dan parsing, bukan mengganti library. |
| Parser Markdown | `MarkwonInlineParserPlugin.create()` sudah dipasang. | Ada parser inline Markwon yang dapat menjadi titik integrasi; custom parser perlu diuji kompatibilitasnya. |
| Normalizer | `MarkdownMathSyntax.normalizeInlineLatex()` mengubah `\\(...\\)` menjadi `$$...$$`; `\\[...\\]` juga menjadi `$$...$$`; single-dollar math dipasangkan menjadi `$$...$$`. | Rumus inline berisiko diperlakukan sebagai display/block. Pencarian pasangan `$` juga dapat salah membaca harga atau teks biasa. |
| Code span | Normalizer mencoba melindungi backtick code span. | Perlindungan perlu diperluas dan diuji untuk jumlah backtick berbeda, fenced code, delimiter escape, serta delimiter yang tidak lengkap. |
| Tes | File tes saat ini berisi empat skenario utama. | Cakupan belum memadai untuk menyatakan seluruh simbol dan kasus streaming aman. |
| Dependensi | `markwon.core`, `markwon.inline.parser`, dan `markwon.ext.latex` sudah terdaftar; versi Markwon adalah `4.6.2`. | Tidak ada alasan awal untuk menambah dependency hanya demi memperbaiki jalur yang sudah terpasang. |

File sumber yang diperiksa:
- `app/src/main/java/com/multiai/feature/chat/ui/MessageBubble.kt`
- `app/src/main/java/com/multiai/feature/chat/ui/MarkdownMathSyntax.kt`
- `app/src/test/java/com/multiai/feature/chat/ui/MarkdownMathSyntaxTest.kt`
- `app/build.gradle.kts`
- `gradle/libs.versions.toml`

## 2. Strategi implementasi

### Strategi A — Perbaikan minimal pada jalur Markwon + JLatexMath yang sudah ada

**Gagasan**
- Pertahankan `MessageBubble`, `AndroidView`, `TextView`, Markwon, dan JLatexMath.
- Perbaiki normalizer agar membedakan inline math dan display math.
- Pasangan `\\(...\\)` harus menjadi node/format inline; pasangan `\\[...\\]` harus menjadi display math.
- Jangan pernah menampilkan delimiter pembuka/penutup sebagai teks. Bila implementasi memakai delimiter internal yang dikenali plugin, delimiter itu hanya menjadi sintaks input renderer dan harus dikonsumsi renderer — bukan muncul di layar.
- Jangan menganggap setiap pasangan tanda dollar sebagai rumus. Pertahankan harga, mata uang, teks biasa, escaped dollar, code span, dan fenced code.
- Untuk input LaTeX yang tidak lengkap saat streaming, tahan sementara sebagai teks/provisional content sampai pasangan penutup datang; jangan mengirim rumus setengah jadi ke renderer bila dapat menyebabkan error.

**Perubahan yang direncanakan saat nanti disetujui**
- File kode yang mungkin disentuh: `MarkdownMathSyntax.kt`, tes normalizer, dan bagian sangat terbatas dari `MarkdownText()` bila diperlukan.
- Tidak mengganti struktur `MessageBubble` atau layout UI.
- Tidak menambah dependency sebelum ada bukti teknis bahwa dependency sekarang tidak mampu.

**Risiko**
- Normalizer tetap harus memahami pasangan delimiter, escape, code span, dan streaming secara benar.
- Jika implementasi hanya mengganti satu delimiter dengan delimiter lain tanpa parser yang benar, kesalahan lama dapat muncul dalam bentuk berbeda.
- Perlu verifikasi perilaku inline/block dari versi Markwon/JLatexMath yang benar-benar terpasang.

**Estimasi keyakinan teknis: 88/100 — paling direkomendasikan untuk tahap pertama.**  
Alasan: jalur renderer dan dependensi sudah ada pada source aktif. Perubahan dapat dipusatkan di parser/normalizer dan tes. Angka ini bukan klaim bahwa 88% rumus pasti berhasil; hasil aktual baru diketahui setelah uji.

### Strategi B — Parser delimiter khusus, mempertahankan notasi asli sampai tahap render

**Gagasan**
- Buat parser/extension Markwon khusus untuk mengenali `\\(...\\)` dan `\\[...\\]` secara langsung.
- Parser membangun node matematika inline atau block tanpa mengubah isi pesan menjadi rangkaian tanda dollar.
- Node tersebut dirender memakai kemampuan JLatexMath yang sudah terpasang, atau adapter renderer yang diuji terhadap versi dependency saat ini.
- Parser harus melewati code span, fenced code, escaped delimiter, dan teks harga.
- Isi LaTeX dikirim ke renderer sebagai konten rumus; karakter pembatas tidak menjadi bagian tampilan.

**Kelebihan**
- Paling sesuai dengan permintaan agar notasi sumber tidak dinormalisasi menjadi tanda dollar.
- Perbedaan inline dan display dapat dibuat eksplisit.
- Aturan parsing dapat diuji terpisah dari tampilan bubble.

**Risiko**
- Perlu memahami API extension/node/render Markwon 4.6.2 dan integrasinya dengan JLatexMath.
- Lebih banyak kode baru dibanding Strategi A.
- Risiko kompatibilitas meningkat bila API extension yang digunakan tidak sesuai versi dependency.

**Estimasi keyakinan teknis: 76/100 — pilihan terbaik bila syarat “jangan ubah delimiter sumber” bersifat mutlak.**  
Alasan: arsitektur Markwon sudah ada, tetapi source saat ini belum menunjukkan custom math node/parser seperti ini. API dan integrasinya harus dibuktikan melalui prototipe kecil sebelum menyentuh bubble utama.

### Strategi C — Renderer matematika terpisah (misalnya KaTeX/MathJax di WebView)

**Gagasan**
- Render matematika melalui mesin HTML/JavaScript khusus, lalu tampilkan hasilnya di komponen Android.
- Markdown dan teks biasa tetap ditangani sesuai rancangan integrasi yang dipilih; jangan sampai satu pesan dirender dua kali atau kehilangan format.
- Aset renderer harus tersedia lokal/offline bila aplikasi harus tetap berfungsi tanpa jaringan.

**Kelebihan**
- Ekosistem matematika web luas dan dukungan banyak notasi.
- Dapat menjadi opsi jika JLatexMath terbukti tidak mendukung kebutuhan rumus tertentu.

**Risiko**
- Menambah WebView, aset JavaScript, jembatan lifecycle, ukuran aplikasi, serta kompleksitas scroll/seleksi teks.
- Berpotensi menambah latensi, konsumsi memori, dan masalah tinggi tampilan saat streaming.
- Tidak sejalan dengan pendekatan native yang sudah berjalan kecuali ada bukti bahwa renderer sekarang tidak memadai.

**Estimasi keyakinan teknis: 61/100 — tidak direkomendasikan sebagai langkah pertama.**  
Alasan: secara umum pendekatan ini layak, tetapi source aktif tidak menunjukkan kebutuhan WebView untuk matematika. Biaya integrasi dan risiko performanya lebih tinggi.

## 3. Rekomendasi

**Urutan yang direkomendasikan: A → B bila A tidak memenuhi persyaratan → C hanya jika dua pendekatan pertama gagal secara terukur.**

1. Mulai dari Strategi A karena renderer yang diperlukan sudah terpasang.
2. Buat prototipe terisolasi dan tes terlebih dahulu. Jangan mengubah seluruh `MessageBubble.kt`.
3. Jika pengguna mensyaratkan delimiter asli tidak boleh diubah bahkan pada tahap internal parsing, evaluasi Strategi B sebelum patch produksi.
4. Jangan pindah ke WebView hanya karena beberapa simbol gagal; identifikasi dulu apakah masalahnya parsing delimiter, dukungan perintah LaTeX, ukuran font, atau keterbatasan JLatexMath.
5. Semua perubahan implementasi kelak harus berada di branch fitur terpisah. `main` tidak disentuh sampai ada persetujuan merge.

## 4. Matriks pengujian wajib

Tes harus memeriksa **hasil render yang terlihat**, bukan hanya string keluaran normalizer.

| Kelompok | Contoh masukan | Hasil yang wajib terlihat |
|---|---|---|
| Inline | `\\(x^2 + y^2 = z^2\\)` | Rumus sebaris, tanpa delimiter terlihat |
| Display | `\\[x^2 + y^2 = z^2\\]` | Rumus terpisah dari paragraf |
| Pecahan | `\\(\\frac{a}{b}\\)` | Pembilang/penyebut tersusun |
| Akar | `\\(\\sqrt{x} + \\sqrt[3]{y}\\)` | Tanda akar dan indeks tampil benar |
| Pangkat/indeks | `\\(x_i^2\\)` | Superskrip dan subskrip benar |
| Yunani | `\\(\\alpha + \\beta + \\Omega\\)` | Simbol Yunani, bukan teks perintah |
| Operator | `\\(\\leq, \\geq, \\neq, \\times, \\div\\)` | Simbol operator yang tepat |
| Kalkulus | `\\(\\int_0^1 x^2\\,dx\\)` | Integral beserta batas |
| Penjumlahan | `\\(\\sum_{i=1}^{n} i\\)` | Sigma dan batas |
| Matriks | `\\(\\begin{matrix}a&b\\\\c&d\\end{matrix}\\)` | Susunan matriks tetap utuh |
| Harga | `Harga $100 dan $200` | Harga tidak dianggap rumus |
| Kode | `Kode: `$x$`` | Isi code span tetap literal |
| Escape | `\\$5 dan \\(bukan rumus` | Teks escape tidak berubah menjadi rumus |
| Streaming | delimiter pembuka datang lebih dulu dari penutup | Tidak ada rumus rusak/flicker; render benar setelah lengkap |
| Campuran | paragraf + inline + display + code fence | Urutan, format, dan isi tidak hilang |

**Syarat lulus**
- Tidak ada delimiter LaTeX yang terlihat pada rumus yang valid.
- Tidak ada perintah LaTeX mentah seperti `\\frac`, `\\sqrt`, atau `\\alpha` pada rumus yang seharusnya dirender.
- Inline tidak berubah menjadi block dan block tidak menyatu dengan paragraf.
- Harga, teks biasa, code span, dan code fence tidak berubah menjadi rumus.
- Tidak ada crash pada input rumus malformed atau streaming parsial.
- Uji visual dilakukan pada perangkat Android nyata, termasuk tema terang/gelap, ukuran teks, pesan panjang, dan scroll.
- Build debug dan seluruh unit test terkait lulus.

## 5. Batas perubahan untuk menjaga file lama

Dokumen ini **tidak mengubah kode aplikasi**. Saat implementasi disetujui, batas awal yang disarankan:

1. Buat atau perbaiki tes terpisah terlebih dahulu.
2. Implementasikan parser/normalizer di file khusus.
3. Ubah integrasi di `MessageBubble.kt` hanya bila tes membuktikan perlu.
4. Jangan mengubah warna, bentuk bubble, spacing, tombol copy/pin/fork, badge model, SecretRedactor, atau alur streaming yang tidak berkaitan.
5. Jangan mengubah dependency catalog kecuali prototipe membuktikan dependency baru benar-benar diperlukan.
6. Bandingkan diff dan jalankan build/test sebelum meminta persetujuan langkah berikutnya.

## 6. Keputusan yang perlu disetujui sebelum implementasi

Rekomendasi awal adalah **Strategi A dengan batas perubahan minimal**. Satu hal yang perlu dipastikan sebelum coding: apakah yang dimaksud “tidak diubah ke simbol dollar” adalah delimiter dollar tidak boleh terlihat di layar (dapat dipenuhi oleh renderer), atau isi sumber juga tidak boleh dinormalisasi ke delimiter dollar secara internal (lebih tepat memakai Strategi B).

Tidak ada perubahan pada file Kotlin, Gradle, workflow, atau UI yang dilakukan sebagai bagian dari dokumen strategi ini.
