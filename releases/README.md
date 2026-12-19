# TermuxTube v2.1.0 (debug APK)

Konektor GitHub yang dipakai Muse hanya bisa menulis berkas teks UTF-8
maksimal 16 MiB per kiriman, dan tidak punya alat untuk membuat Release
atau mengunggah lampiran biner. Karena itu APK 21.302.851 byte ini
disimpan sebagai enam belas potongan base64, bukan sebagai .apk langsung.

Gabungkan lagi (Termux/Linux):

    cat TermuxTube-v2.1.0-debug.apk.b64.part* | base64 -d > TermuxTube-v2.1.0-debug.apk
    sha256sum TermuxTube-v2.1.0-debug.apk

SHA-256 yang benar:
f3514fbc074fd36233cc74f3407468a4fd57d74a0bc19ca348b30173bdfd0ba0

Paket com.aistudio.termuxtube.kvrxnp, versionName 2.1.0, versionCode 3.
Tanda tangannya sama dengan v2.0.0, jadi bisa menimpa v2.0.0. Aplikasi
lama sebelum v2 bertanda tangan beda dan harus di-uninstall dulu.

Kalau mau rapi, unggah .apk hasil gabungan ini sebagai lampiran GitHub
Release lewat situs GitHub, lalu potongan base64 ini boleh dihapus.
