# TermuxTube

TermuxTube mengubah film Arab dari YouTube menjadi film dengan subtitle Bahasa
Indonesia, seluruhnya di tablet Android. Aplikasinya sendiri tidak mengunduh
atau menerjemahkan apa pun: ia mengatur enam skripnya sendiri plus modul bersama keluarga Ter di Termux, lalu
menampilkan kabar yang dikirim skrip itu kembali.

Hasil bawaannya softsub MKV, karena itu selesai dalam hitungan detik setelah
unduhan dan kualitas gambarnya utuh. Hardsub yang dibakar tetap ada untuk TV
atau tempat berbagi yang tidak bisa membaca subtitle MKV, tetapi seluruh film
harus di-encode ulang di tablet, jadi itu urusan lama dan panas.

## Cara kerjanya

Urutan mode utamanya sengaja dibalik dari cara yang paling gampang ditulis:

1. Transkrip Arab diambil lebih dulu. Kalau YouTube tidak punya transkripnya
   atau membalas 429, job berhenti di sini. Kamu kehilangan beberapa detik,
   bukan ratusan MB unduhan yang ternyata tidak bisa diberi subtitle.
2. Transkrip otomatis dibersihkan, karena auto-caption Arab biasanya bergulir
   dan menumpuk. Baris berulang dibuang, potongan pendek digabung, dan
   tumpang tindih dirapikan sebelum model AI melihatnya.
3. Terjemahan jalan per batch dengan checkpoint. Promptnya memang khusus film
   Arab: ia membedakan Fusha dan dialek Mesir, Syam, Teluk, serta Maghribi,
   dan meminta dialog Indonesia yang natural. Timestamp tidak pernah
   meninggalkan tablet, jadi model tidak bisa menggesernya.
4. Video diunduh paling akhir, pada 720p atau 1080p, lalu subtitle Indonesia
   digabungkan ke MKV atau dibakar jadi hardsub.

Tiap job punya folder sendiri di `~/.yt_automation_tmp/`, diberi nama dari ID
videonya. Karena itu job yang gagal di tengah bisa dilanjutkan: tahap yang
hasilnya sudah valid dilewati, dan batch terjemahan yang sudah selesai tidak
dibayar ulang.

## Setup pertama kali

Kamu butuh Termux versi F-Droid (`com.termux`), bukan versi Play Store, plus
aplikasi Termux:API kalau ingin notifikasi Termux. Setelah itu:

1. Di Termux, jalankan perintah `allow-external-apps = true` yang ditampilkan
   tab Pengaturan. Tanpa itu, Termux mengabaikan perintah dari aplikasi lain.
2. Berikan izin "Run commands in Termux environment" ke TermuxTube di Info
   Aplikasi.
3. Di tab Beranda, tekan **Setup & Cek**. Langkah ini memasang python, ffmpeg,
   termux-api, termux-am, dan yt-dlp, lalu mencoba runtime JavaScript untuk
   yt-dlp. `termux-am` itu wajib: lewat perintah `am` itulah skrip mengirim
   kabar progress ke aplikasi. Tidak ada SDK AI yang dipasang, karena skrip
   terjemahannya hanya memakai Python bawaan.
4. Tekan **Sebarkan Skrip**. Tujuh berkas dari aplikasi masuk ke `~/bin/`, modul bersama `ter_ai.py` ikut disebarkan ke `~/.ter-family/`, dan
   font Montserrat masuk ke `~/fonts/`. Termux memeriksa versi yang sudah ada
   lebih dulu, jadi skrip tablet yang lebih baru tidak akan ditimpa, dan
   berkas lama selalu dicadangkan ke `~/bin/backup-<stempel-waktu>/`.
5. Di tab Pengaturan, isi API key Gemini milikmu sendiri, lalu tekan
   **Sinkron ~/.bashrc**. Tombol **Cek model aktif** di tab yang sama bertanya
   langsung ke API Gemini memakai key itu, jadi kamu bisa melihat model mana
   yang benar-benar hidup untuk key-mu.

## Cara pakai

Bagikan filmnya dari aplikasi YouTube ke TermuxTube, atau tempel tautannya di
tab Beranda. Pilih hasilnya, lalu tekan tombol mulai.

| Mode | Hasil |
| --- | --- |
| 6 | Film Arab + subtitle Indonesia, softsub MKV atau hardsub |
| 4 | Subtitle Indonesia saja, tanpa mengunduh video |
| 5 | Nama lama mode 4; riwayat lama tetap bisa dijalankan, layar tidak menawarkannya lagi |
| 3 | Video plus transkrip Arab aslinya |
| 1 | Video saja |
| 2 | Audio MP3 dari sumber terbaik yang tersedia |

Kartu proses di Beranda menunjukkan tahap yang sedang jalan, batch ke berapa
dari berapa, dan persennya kalau skrip memang mengirim persen. Sebelum kabar
pertama datang, kartu itu bilang menunggu; ia tidak mengarang angka. Riwayat
di tab Output hanya menulis selesai atau gagal setelah Termux sendiri yang
mengabarkannya.

## Metadata: judul, deskripsi, dan hashtag

Sesudah subtitle Indonesia selesai, langkah pilihan ini membuat tiga judul
Indonesia yang berbeda sudut, deskripsi siap salin, dan hashtag yang relevan.
Hasilnya teks, bukan unggahan: aplikasi ini tidak punya OAuth YouTube, token
bot, atau kredensial unggahan, dan mengunggah tetap keputusan serta tindakanmu
sendiri.

Bahannya cuplikan subtitle Indonesia yang sudah jadi, awal, tengah, dan akhir,
paling banyak 9.000 karakter teks dialog. Film dua jam tidak dikirim utuh
hanya untuk tiga judul. Promptnya melarang mengarang tokoh atau kejadian di
luar cuplikan itu dan melarang clickbait yang menjanjikan adegan yang tidak
ada, lalu jawabannya diperiksa lagi di tablet: judul dipotong di bawah 70
karakter di batas kata, URL karangan model dibuang dan URL asli ditempelkan
sebagai kredit sumber, hashtag dinormalkan paling banyak delapan. `#shorts`
hanya muncul kalau berkasnya memang potret dan durasinya tidak lebih dari 180
detik menurut ffprobe, atau menurut info job kalau videonya tidak ada; model
tidak bisa menempelkannya sendiri.

Metadatanya tersimpan di samping hasil sebagai `<nama hasil>.metadata.json`
dan `<nama hasil>.metadata.txt`, dengan salinan JSON di folder job. Karena itu
metadata bisa dibuat ulang dari subtitle yang sudah ada tanpa mengunduh atau
menerjemahkan apa pun lagi, dan bisa dikirim ulang ke aplikasi tanpa memanggil
API, bahkan sesudah Downloads dibersihkan. Kalau langkah ini gagal di tengah
job biasa, misalnya kuota AI habis, film yang sudah selesai tetap selesai;
yang datang ke aplikasi adalah sebab kegagalan metadatanya, bukan job yang
ikut gagal. Mode yang tidak menghasilkan subtitle Indonesia melewati langkah
ini dengan catatan di log.

## Folder per video dan pindah manual ke kartu SD (v2.2.0)

Atas keputusan pengguna, **pemindahan ke kartu SD bersifat manual lewat
tombol**. TermuxTube tidak memindahkan hasil sendiri sesudah pekerjaan
selesai, dan unduhan tidak pernah digagalkan hanya karena SD tidak ada.

Hasil baru selesai di Downloads dalam satu folder per video,
`Downloads/<judul> [<id video>]/`, berisi video, subtitle ASS, SRT Indonesia,
SRT asli bila ada, dan metadatanya. Sampul belum diproduksi skrip ini, jadi
belum ada berkas sampulnya. Judul dibersihkan dari karakter terlarang
exFAT/FAT32, dibatasi 80 karakter, dan tidak berakhir titik atau spasi;
judul Arab atau Indonesia yang sah tetap dipertahankan. Folder yang sama
dipakai TerClipper dan TerUpload, dan bentuk ini membuat pemindahan manual
gampang karena tidak ada SRT yang tertinggal.

Tombol **Pindahkan ke kartu SD** ada pada kartu hasil yang selesai dan di
riwayat. Sekali saja di Termux, jalankan `termux-setup-storage` dan beri izin
penyimpanan supaya SD terlihat sebagai `~/storage/external-1`. Tombol itu
memeriksa SD ada dan benar-benar bisa ditulis, ruang bebasnya, dan batas 4 GB
FAT32, lalu menyalin foldernya utuh ke
`~/storage/external-1/TermuxTube/<judul> [<id>]/` dengan persen nyata dari
byte yang tertulis. Aslinya di Downloads baru dihapus sesudah ukuran tiap
berkas di SD terbukti cocok; kegagalan di tengah meninggalkan asli utuh dan
membuang salinan sebagian. Kalau SD tidak tersedia, sebabnya dan langkah
`termux-setup-storage` ditampilkan tanpa memindahkan apa pun. Sesudah pindah,
path yang disimpan aplikasi diperbarui, jadi tombol Buka di TerClipper tetap
menunjuk berkas yang benar. Hasil lama tidak dipindahkan atau dihapus
otomatis, dan folder kerja sementara tetap di memori internal.

## Buka di TerClipper (v2.2.0)

Sesudah satu job selesai dan skripnya mengabarkan path video serta subtitle
Indonesia persisnya, kartu selesai dan riwayat job itu menampilkan tombol
**Buka di TerClipper**. Tombol itu mengirim intent
`com.ulil.terclipper.OPEN_RESULT` dengan folder, video, subtitle, dan judul,
jadi TerClipper langsung terbuka di pengaturan klip dengan sumbernya terisi.
Video dan subtitle-nya tidak perlu dicari lagi, walaupun hasil TermuxTube
rata di folder Download bersama film lain.

Dua batasnya terus terang. Kalau TerClipper belum terpasang, tombolnya mati
dan keterangannya menyebut langkah memasangnya. Hasil dari sebelum v2.2.0
juga tidak mendapat tombol, karena aplikasi tidak pernah menyimpan path
berkas persisnya dan tidak akan menebaknya dari judul; untuk hasil lama,
buka TerClipper lalu tekan **Cari Hasil TermuxTube**.

APK v2.2.0 sampai v2.4.0 tidak ikut sebagai berkas biner di branch ini, karena jalur
unggahan yang tersedia hanya menerima berkas teks dan APK-nya melewati batas
ukuran langsung. Pemilik repo bisa mengunggah APK-nya ke `releases/` lewat
**Add file → Upload files**, atau melampirkannya ke GitHub Release.

## v2.3.0: kabar yang tidak hilang, pindah SD yang tidak menjatuhkan film, rupa keluarga Ter

**Pekerjaan pilihan punya identitasnya sendiri.** Memindahkan ke kartu SD,
meminta ulang path hasil, dan langkah metadata sekarang berjalan dengan ID
pekerjaan sendiri yang menunjuk film induknya. Aplikasi tidak pernah menulis
status film dari kabar pekerjaan pilihan itu, jadi SD yang dicabut di tengah
penyalinan meninggalkan filmnya tetap selesai, tombol TerClipper dan tombol
SD tetap ada, dan sebab kegagalannya tampil apa adanya. Sesudah pindah
berhasil, `done.json`, `status.json`, dan metadata ikut diperbarui ke folder
SD dengan urutan berkas yang sama, jadi tidak ada lagi catatan yang menunjuk
folder Downloads kosong.

**Kabar Termux bisa dipulihkan.** Broadcast dikirim dengan `-p <paket>`
supaya penerima di manifest benar-benar dibangunkan Android; penerima itu
menyimpan kabarnya lebih dulu, jadi aplikasi yang mati di tengah pekerjaan
memulihkan kabar terakhir saat dibuka lagi. Film selesai yang pathnya belum
diketahui aplikasi mendapat tombol **Minta ulang path hasil**: skrip membaca
`done.json` dan mengirim ulang path persisnya, tanpa unduhan dan tanpa API,
dan berkas yang sudah hilang disebut hilang, bukan ditebak lokasinya.

**Metadata mengikuti kontrak bersama keluarga Ter.** Skemanya tetap 1 dan
perubahannya aditif: penulis menulis `schema_version` dan `version` yang sama,
lalu `producer`, `video_file`, `subtitle_file`, dan `folder_name` hanya bila
datanya memang diketahui. Berkas lama tanpa kolom baru tetap terbaca. BOM
diterima, JSON rusak dan versi yang bentrok ditolak dengan sebab yang
terlihat, versi yang lebih baru dibaca kolom yang dikenalnya plus peringatan,
dan tipe yang salah menghasilkan peringatan di kartu metadata, bukan diam.

**Rupanya satu keluarga dengan TerClipper dan TerUpload.** Hijau gelap, kartu
kaca, gradasi limau ke toska, pil tersegmentasi untuk pilihan pendek, dan
ikon keluarga yang sama dengan tombol putar sebagai pembeda TermuxTube. Di
tablet, landscape memakai rel kiri dengan dua sampai tiga kolom, portrait
memakai navigasi bawah mengambang. Cincin keberhasilan di Beranda dan Hasil
hanya menghitung pekerjaan yang sudah berakhir dan selalu menampilkan
pecahannya; sebelum ada pekerjaan berakhir, tulisannya "belum ada data",
bukan 0%. Menghapus riwayat sekarang meminta konfirmasi lebih dulu dan
menjelaskan bahwa berkas filmnya tidak disentuh.

Tes penjaga baru membaca sisi lain sungguhan, jadi nilai yang terduplikat di
Kotlin dan Python tidak bisa lagi bergeser diam-diam: aksi broadcast, versi
aplikasi dan skrip, model bawaan dan cadangan, gaya subtitle, kualitas,
bentuk hasil, penyedia, mode, dan preset batch. Kenaikan versi ke 2.3.0 tidak
membatalkan checkpoint terjemahan, karena sidik jari checkpoint hanya isi
transkripnya; itu dibuktikan tes, bukan diasumsikan.

## v2.4.0: kabar langsung TerIntegrasi dan sakelar AI bersama

**Tiap pekerjaan mengabari TerIntegrasi saat itu juga.** `tt_status.py` adalah
pintu yang sama untuk dua kabar: `TT_PROGRESS` lama tidak berubah nama atau
artinya, lalu kabar kedua yang kecil (`FAMILY_EVENT`, payload v1, paling
banyak 6.000 byte, satu extra) diarahkan eksplisit ke paket TerIntegrasi.
Unduh, transkrip, terjemahan, burn, salinan hasil, dan kegagalan semuanya
keluar dari pintu itu. Kegagalan yang tidak meninggalkan satu berkas pun —
video tidak bisa diakses, key belum ada, job manual tanpa ID dari aplikasi —
tetap tercatat saat itu juga, bukan hilang sampai pemindaian berikutnya.
Metadata, pindah SD manual, dan minta ulang hasil memakai `job_kind`
sendiri, tidak ikut persen keberhasilan, dan menyebut `parent_job_id` filmnya.
Persen hanya ikut bila nyata; menunggu AI mengirim `null`, bukan angka lama
yang seolah masih bergerak.

**Penyedia AI bukan lagi pilihan TermuxTube.** Terjemahan dan metadata memakai
`AiClient` dari `ter_ai.py`, yang membaca `~/.ter-family/ai-providers.json`.
Gemini bawaannya, OpenRouter pilihan sadar lewat sakelar TerIntegrasi, satu
key per penyedia, tanpa rotasi dan tanpa pindah diam-diam. OpenAI dan Groq
sudah keluar dari jalur aktif; key lamanya tidak dihapus dari tablet, hanya
tidak dipakai lagi, dan mode 5 tinggal nama lama mode 4. Argumen lama
`--provider` dan `--model` masih diterima supaya pemanggilan manual lama tidak
patah, tetapi diabaikan dengan pesan yang jelas.

Layar Beranda dan Pengaturan menampilkan penyedia, model, sumber pilihan, dan
ada tidaknya key dari kabar `TT_AI_CONFIG` yang dikirim skrip sesudah membaca
sakelar sungguhan. Sebelum pernah terbaca, layarnya bilang belum terbaca,
bukan menebak. Tombolnya mengarahkan ke TerIntegrasi untuk mengganti penyedia.
**Cek model aktif** tetap ada, dan memilih model Gemini di sana menulis
`models.gemini` ke konfigurasi bersama tanpa menyentuh penyedia utama atau
kolom lain.

**Limitnya jujur.** HTTP 429 menghormati `Retry-After` sebagai lantai tunggu,
empat kali, lalu berhenti dengan pilihanmu: tunggu dan lanjutkan dari
checkpoint, atau pindah penyedia lewat sakelar. Error permanen berhenti
seketika. Key tinggal di Termux dan tidak muncul di log, payload kabar, URL,
pesan error, atau argumen proses; tesnya memeriksa semuanya dengan key tiruan
yang sengaja dibocorkan server tiruan.

Deploy membaca `TER_AI_VERSION` di `~/.ter-family/` sebelum mengubah apa pun.
Modul tablet yang lebih baru dilewati dengan pesan, bukan ditimpa dan bukan
menggagalkan deploy skrip TermuxTube; yang lebih tua atau sama dicadangkan ke
`~/.ter-family/backup-<stempel>/` lalu dipasang lewat berkas sementara.

**Belum terverifikasi di tablet sama sekali.** Yang terbukti di mesin
pengembangan: 129 tes Python lolos, termasuk shell deploy sungguhan dari
`TermuxRunner.kt`, argumen `am` tiruan, dan URL yang benar-benar dipakai
transport tiruan sesudah sakelar dipindah. Tes Kotlin-nya 21 dan terkompilasi,
tetapi Robolectric tidak bisa jalan di mesin ini karena android-all-nya tidak
ada di cache dan daemon Gradle tidak bisa bicara lewat loopback, jadi jangan
baca angka itu sebagai 21 tes yang lolos. APK v2.4.0 karena itu dirakit dari
komponen toolchain yang sama — compiler Kotlin 2.4.21 dengan plugin Compose,
`aapt2` dengan ID resource stabil build sebelumnya, `d8`, `zipalign`,
`apksigner` dengan keystore yang sama — dan resource-nya terbukti sama persis
berkas per berkas dengan v2.3.0. Build Gradle biasa tetap jalan yang benar
begitu mesinnya sehat.

Uji tablet terkecilnya: pindahkan sakelar di TerIntegrasi, jalankan satu video
pendek di TermuxTube dengan TerIntegrasi ditutup, lalu buka TerIntegrasi.
Lognya harus memuat pekerjaan itu sekali, bertanda kabar langsung, dan
pemindaian sesudahnya tidak boleh menambah catatan kedua.

## Batas yang perlu kamu tahu

- **Tanpa transkrip Arab, tidak ada subtitle.** Aplikasi ini tidak mengubah
  suara jadi teks. Film yang di YouTube tidak punya transkrip Arab, baik yang
  ditulis manusia maupun otomatis, akan berhenti di tahap pertama.
- **Kualitas terjemahan mengikuti transkripnya.** Auto-caption yang salah
  dengar akan menghasilkan terjemahan yang ikut salah, sebersih apa pun
  pembersihannya. Nama tokoh dan sapaan juga bisa bergeser di film panjang,
  walaupun konteks dan glosarium membantu menahannya.
- **Kabar progress tidak lagi butuh proses aplikasi yang hidup.** Sejak
  v2.3.0 broadcast Termux diterima penerima di manifest, yang menyimpannya
  lebih dulu baru meneruskannya ke layar. Kabar yang datang saat aplikasi
  mati dipulihkan saat aplikasi dibuka, lengkap dengan pengakuan kapan kabar
  itu diterima. Yang tetap tidak bisa dijanjikan adalah Android yang memaksa
  berhenti (force-stop) aplikasinya: penerima manifest pun tidak dibangunkan
  sesudah itu, dan jalan pulihnya adalah tombol minta ulang path hasil.
- **YouTube bisa membalas 429.** Itu batas dari sisi YouTube, bukan bug
  aplikasi. Skrip meminta sesedikit mungkin dan memberi jeda, tetapi kadang
  satu-satunya obatnya menunggu. Karena job bisa dilanjutkan, menunggu tidak
  berarti mengulang dari nol.
- **Kuota AI itu kuotamu.** Terjemahan memakai API key yang kamu isi sendiri.
  Error permanen seperti key salah atau model pensiun berhenti seketika,
  bukan di-retry sampai kuota habis, dan 429 menunggu sesuai petunjuk server.
- **API key di Termux berupa teks biasa.** Di dalam aplikasi key terenkripsi
  Android Keystore, tetapi `~/.bashrc` menyimpan teks biasa karena skrip
  shell memang harus membacanya. Base64 yang dipakai saat pengiriman hanya
  encoding. Jangan bagikan isi `~/.bashrc`, dan mengosongkan key di aplikasi
  lalu menekan Sinkron akan menghapusnya dari sana juga.
- **Hardsub berat.** Encode ulang film panjang di tablet memakan waktu lama,
  membuat tablet panas, dan butuh ruang kosong beberapa kali ukuran sumber.
  Pakai softsub kecuali kamu memang butuh subtitle yang menempel di gambar.
- **Metadata mengikuti cuplikannya.** Tiga judul dan ringkasannya ditulis dari
  awal, tengah, dan akhir subtitle, jadi tokoh sampingan atau belokan cerita di
  luar cuplikan itu bisa terlewat, dan auto-caption yang salah dengar bisa ikut
  mewarnainya. Baca dulu sebelum dipakai; itu memang alasan hasilnya teks yang
  bisa kamu sunting.
- **Belum semua terbukti di tablet.** CI menjalankan tes Python dan tes Kotlin
  lalu membangun APK debug, tetapi itu bukan bukti bahwa satu film selesai
  dari awal sampai bisa ditonton. Bukti itu hanya datang dari tabletmu.

## Pengembangan

Skrip backend tinggal sebagai berkas asli di `app/src/main/assets/scripts/`,
bukan string di dalam Kotlin, jadi Python-nya bisa diuji sungguhan:

```bash
python3 -m unittest discover -s tests -v
./gradlew testDebugUnitTest assembleDebug
```

Nama model AI bawaan hanya ada di satu tempat, `ter_ai.py`, modul bersama
keluarga Ter; tes penjaga menggagalkan salinan nama itu di Kotlin atau skrip
TermuxTube. Versi skrip ditandai `TT_SCRIPTS_VERSION` di dalam skripnya
sendiri; naikkan nomor itu bersama `versionCode` dan `versionName` setiap
rilis. Modul bersama punya `TER_AI_VERSION` sendiri dan salinannya harus sama
persis kata per kata dengan kanonis keluarga.

CI menyimpan satu keystore debug yang tetap lewat cache, supaya APK berikutnya
bisa menimpa instalasi sebelumnya tanpa menghapus pengaturan. Cache GitHub
bisa kedaluwarsa, jadi secret `DEBUG_KEYSTORE_B64` adalah jalur permanennya;
cara membuatnya dijelaskan di `.github/workflows/build-apk.yml`.
