package com.example.termux

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.core.content.ContextCompat
import com.example.R
import com.example.model.AutomationRequest
import com.example.model.DEFAULT_SUBTITLE_FONT
import com.example.model.DEFAULT_TRANSCRIPT_LANG
import com.example.model.TermuxLaunchResult
import com.example.model.TermuxStatus
import com.example.model.UserSettings
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/**
 * Semua perintah yang dikirim aplikasi ke Termux lewat RUN_COMMAND resmi.
 *
 * Catatan untuk yang membaca skrip shell di bawah: tanda § adalah tanda dolar
 * milik shell, diganti oleh [shell] sebelum dikirim. Tanda dolar biasa tetap
 * milik Kotlin, jadi interpolasi Kotlin dan variabel shell tidak tertukar dan
 * tidak ada escape manual yang gampang terlewat.
 */
object TermuxRunner {
  const val TERMUX_PACKAGE = "com.termux"
  const val TERMUX_API_PACKAGE = "com.termux.api"
  const val FDROID_TERMUX_URL = "https://f-droid.org/packages/com.termux/"
  const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
  const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
  const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"

  const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
  const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
  const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
  const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
  const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
  const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

  const val TERMUX_HOME = "/data/data/com.termux/files/home"
  const val TERMUX_BIN = "$TERMUX_HOME/bin"
  const val TERMUX_SHELL = "/data/data/com.termux/files/usr/bin/bash"
  const val TERMUX_OPENER = "$TERMUX_BIN/termux-url-opener"

  const val ALLOW_EXTERNAL_CMD =
    "mkdir -p ~/.termux && (grep -q '^allow-external-apps' ~/.termux/termux.properties 2>/dev/null && sed -i 's/^allow-external-apps.*/allow-external-apps = true/' ~/.termux/termux.properties || echo 'allow-external-apps = true' >> ~/.termux/termux.properties) && termux-reload-settings"

  private val YOUTUBE_URL_REGEX =
    Regex("""https?://(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be)/\S+""", RegexOption.IGNORE_CASE)

  private fun shell(raw: String): String = raw.trimIndent().replace('§', '$')

  fun extractYouTubeUrl(rawText: String): String {
    val trimmed = rawText.trim()
    val match = YOUTUBE_URL_REGEX.find(trimmed)
    return match?.value?.trimEnd('.', ',', ';', ')', ']') ?: trimmed
  }

  fun isValidYouTubeUrl(url: String): Boolean = YOUTUBE_URL_REGEX.matches(url.trim())

  fun checkTermuxStatus(context: Context): TermuxStatus {
    val pm = context.packageManager
    val termuxInfo =
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(TERMUX_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
          @Suppress("DEPRECATION") pm.getPackageInfo(TERMUX_PACKAGE, 0)
        }
      } catch (_: Exception) {
        null
      }

    val termuxApiInstalled =
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(TERMUX_API_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
          @Suppress("DEPRECATION") pm.getPackageInfo(TERMUX_API_PACKAGE, 0)
        }
        true
      } catch (_: Exception) {
        false
      }

    val permissionGranted =
      ContextCompat.checkSelfPermission(context, PERMISSION_RUN_COMMAND) ==
        PackageManager.PERMISSION_GRANTED

    return TermuxStatus(
      isTermuxInstalled = termuxInfo != null,
      isTermuxApiInstalled = termuxApiInstalled,
      hasRunCommandPermission = permissionGranted,
      termuxVersion = termuxInfo?.versionName,
    )
  }

  fun openAppSettings(context: Context) {
    try {
      val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
          data = Uri.fromParts("package", context.packageName, null)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
    } catch (_: Exception) {
      // Tidak ada handler pengaturan; abaikan dengan aman.
    }
  }

  fun openFDroidTermux(context: Context): Boolean =
    try {
      val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_TERMUX_URL)).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
      true
    } catch (_: Exception) {
      false
    }

  fun openTermuxApp(context: Context): Boolean =
    try {
      val intent = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE) ?: return false
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
      true
    } catch (_: Exception) {
      false
    }

  private fun safeMaxHeight(value: Int): Int = if (value == 1080) 1080 else 720

  private fun automationArguments(
    request: AutomationRequest,
    settings: UserSettings,
    appPackage: String,
  ): List<String> =
    buildList {
      addAll(
        listOf(
          request.url.trim(),
          "--mode", request.mode.code.toString(),
          // Tanpa --provider/--model: skrip membaca sakelar bersama.
          "--lang", request.subLang.trim().ifEmpty { DEFAULT_TRANSCRIPT_LANG },
          "--style", request.subtitleStyle.id,
          "--batch-size", settings.batchSize.coerceIn(10, 200).toString(),
          "--font", settings.subtitleFont.trim().ifEmpty { DEFAULT_SUBTITLE_FONT },
          "--output", request.outputMode.id,
          "--max-height", safeMaxHeight(request.maxHeight).toString(),
          "--app-package", appPackage,
          "--job-id", request.jobId,
        )
      )
      // Hanya mode yang menghasilkan subtitle Indonesia yang boleh memintanya.
      // Pemanggil sudah menyaring, tetapi saringan kedua di sini murah dan
      // membuat pratinjau perintah tidak pernah menjanjikan langkah yang
      // akan dilewati skripnya.
      if (request.wantMetadata && request.mode.producesIndonesianSubtitles) {
        add("--metadata")
      }
    }


  /**
   * Pindah SD adalah pekerjaan pilihan dengan ID-nya sendiri. [jobId] ID
   * pemindahan ini, [parentJobId] filmnya: kartu SD yang tidak terpasang
   * karena itu tidak bisa lagi menandai film selesai sebagai gagal, baik
   * lewat broadcast maupun lewat pending intent hasil akhirnya.
   */
  fun runMoveToSd(context: Context, folder: String, jobId: String, parentJobId: String,
                  title: String?, runInBackground: Boolean): TermuxLaunchResult {
    val args = buildList {
      addAll(listOf("--move-to-sd", folder, "--app-package", context.packageName,
                    "--job-id", jobId, "--parent-job-id", parentJobId))
      title?.takeIf { it.isNotBlank() }?.let { addAll(listOf("--result-title", it)) }
    }
    return dispatchRunCommand(context = context, commandPath = TERMUX_OPENER,
      arguments = args.toTypedArray(), runInBackground = runInBackground,
      successTitle = "Memindahkan ke kartu SD",
      successMessage = "Termux memeriksa kartu SD lalu menyalin folder hasilnya. " +
        "Aslinya di Downloads baru dihapus sesudah salinannya terbukti utuh.",
      commandPreview = "~/bin/termux-url-opener --move-to-sd \"$folder\"",
      pendingResultJobId = jobId, pendingJobKind = "move")
  }

  /**
   * Minta ulang path hasil dari done.json, pasangan --resend-metadata.
   * Untuk kabar selesai yang hilang sebelum v2.3.0 atau saat termux-am
   * belum terpasang; tidak ada unduhan dan tidak ada API di jalur ini.
   */
  fun runResendResult(context: Context, url: String, jobId: String, parentJobId: String,
                      runInBackground: Boolean): TermuxLaunchResult {
    val args = listOf(url.trim(), "--resend-result", "--app-package", context.packageName,
                      "--job-id", jobId, "--parent-job-id", parentJobId)
    return dispatchRunCommand(context = context, commandPath = TERMUX_OPENER,
      arguments = args.toTypedArray(), runInBackground = runInBackground,
      successTitle = "Mencari Path Hasil",
      successMessage = "Termux membaca done.json job ini lalu mengirim ulang path " +
        "berkas hasilnya. Filmnya tidak diunduh lagi.",
      commandPreview = "~/bin/termux-url-opener \"${url.trim()}\" --resend-result",
      pendingResultJobId = jobId, pendingJobKind = "result")
  }

  fun buildAutomationCommandPreview(
    request: AutomationRequest,
    settings: UserSettings,
    appPackage: String,
  ): String {
    val args = automationArguments(request, settings, appPackage)
    return buildString {
      append("~/bin/termux-url-opener")
      args.forEachIndexed { index, arg ->
        append(' ')
        // URL dan nama font bisa mengandung spasi atau tanda khusus.
        if (index == 0 || arg.contains(' ')) append('"').append(arg).append('"') else append(arg)
      }
    }
  }

  fun runAutomation(
    context: Context,
    request: AutomationRequest,
    settings: UserSettings,
  ): TermuxLaunchResult {
    val preview = buildAutomationCommandPreview(request, settings, context.packageName)
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_OPENER,
      arguments = automationArguments(request, settings, context.packageName).toTypedArray(),
      runInBackground = settings.runInBackground,
      successTitle = "Perintah Terkirim ke Termux",
      successMessage =
        "Termux sudah menerima perintahnya. Aplikasi sekarang menunggu kabar progress " +
          "dari skripnya, jadi status di bawah ini datang dari Termux, bukan tebakan aplikasi.",
      commandPreview = preview,
      pendingResultJobId = request.jobId,
    )
  }

  /**
   * Perintah metadata yang berdiri sendiri.
   *
   * `--metadata-only` membuat ulang teksnya dari subtitle Indonesia yang
   * sudah ada di folder job: satu panggilan AI, tanpa unduhan dan tanpa
   * terjemahan ulang. `--resend-metadata` bahkan tidak menyentuh API; ia
   * mengirim ulang metadata.json yang sudah tersimpan, untuk keadaan ketika
   * broadcastnya hilang karena aplikasi sedang ditutup.
   *
   * Sengaja tidak ada --mode di sini. Pekerjaan ini tidak punya mode unduhan,
   * dan skripnya menolak mengarang satu.
   */
  internal fun metadataArguments(
    url: String,
    jobId: String,
    appPackage: String,
    resendOnly: Boolean,
    parentJobId: String = "",
  ): List<String> =
    buildList {
      add(url.trim())
      add(if (resendOnly) "--resend-metadata" else "--metadata-only")
      // Penyedia dan model tidak ikut: sakelar TerIntegrasi yang
      // menentukan, dan kirim ulang memang tidak memanggil API sama sekali.
      addAll(listOf("--app-package", appPackage, "--job-id", jobId))
      if (parentJobId.isNotBlank()) addAll(listOf("--parent-job-id", parentJobId))
    }

  private fun metadataCommandPreview(arguments: List<String>): String =
    buildString {
      append("~/bin/termux-url-opener")
      arguments.forEachIndexed { index, arg ->
        append(' ')
        if (index == 0 || arg.contains(' ')) append('"').append(arg).append('"') else append(arg)
      }
    }

  fun runMetadataOnly(
    context: Context,
    url: String,
    jobId: String,
    runInBackground: Boolean,
    parentJobId: String = "",
  ): TermuxLaunchResult {
    val arguments =
      metadataArguments(url, jobId, context.packageName, resendOnly = false, parentJobId)
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_OPENER,
      arguments = arguments.toTypedArray(),
      runInBackground = runInBackground,
      successTitle = "Membuat Judul dan Deskripsi",
      successMessage =
        "Termux membuat metadatanya dari subtitle Indonesia yang sudah ada. " +
          "Filmnya tidak diunduh lagi dan subtitlenya tidak diterjemahkan ulang; " +
          "yang dipakai hanya satu panggilan AI.",
      commandPreview = metadataCommandPreview(arguments),
      pendingResultJobId = jobId, pendingJobKind = "metadata",
    )
  }

  fun runResendMetadata(
    context: Context,
    url: String,
    jobId: String,
    runInBackground: Boolean,
    parentJobId: String = "",
  ): TermuxLaunchResult {
    val arguments = metadataArguments(url, jobId, context.packageName, resendOnly = true, parentJobId)
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_OPENER,
      arguments = arguments.toTypedArray(),
      runInBackground = runInBackground,
      successTitle = "Mengambil Ulang Metadata",
      successMessage =
        "Termux mengirim ulang metadata yang sudah tersimpan untuk video ini. " +
          "Tidak ada API yang dipanggil, jadi ini tidak memakai kuota AI.",
      commandPreview = metadataCommandPreview(arguments),
      pendingResultJobId = jobId, pendingJobKind = "metadata",
    )
  }

  const val TERINTEGRASI_PACKAGE = "id.ulil.terintegrasi"

  fun openTerIntegrasi(context: Context): Boolean =
    try {
      val intent = context.packageManager.getLaunchIntentForPackage(TERINTEGRASI_PACKAGE)
        ?: return false
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
      true
    } catch (_: Exception) {
      false
    }

  /**
   * Minta Termux membaca sakelar AI bersama lalu mengabarkannya balik.
   *
   * Yang menyelesaikannya ter_ai.py di tablet, jadi tulisan di layar tidak
   * bisa berbeda dari penyedia yang sungguhan dipakai pekerjaan berikutnya.
   * Kabarnya TT_AI_CONFIG dan isinya tidak memuat key, cuma ada tidaknya.
   */
  fun readAiSwitch(context: Context): TermuxLaunchResult =
    dispatchRunCommand(
      context = context,
      commandPath = "/data/data/com.termux/files/usr/bin/python3",
      arguments = arrayOf("$TERMUX_BIN/tt_status.py", "--ai-config",
                          "--app-package", context.packageName),
      runInBackground = true,
      successTitle = "Membaca Sakelar AI",
      successMessage = "Termux membaca konfigurasi bersama keluarga Ter lalu " +
        "mengirim penyedia dan modelnya balik ke aplikasi ini.",
      commandPreview = "python3 ~/bin/tt_status.py --ai-config",
    )

  /**
   * Tulis model Gemini pilihan ulil ke konfigurasi bersama.
   *
   * Nama modelnya argumen proses tersendiri, bukan potongan baris shell,
   * dan tt_status.py memeriksanya lagi sebelum menulis. Penyedia utamanya
   * tidak disentuh: memilih model Gemini tidak memindahkan pekerjaan dari
   * OpenRouter.
   */
  fun setGeminiModel(context: Context, model: String): TermuxLaunchResult =
    dispatchRunCommand(
      context = context,
      commandPath = "/data/data/com.termux/files/usr/bin/python3",
      arguments = arrayOf("$TERMUX_BIN/tt_status.py", "--set-gemini-model", model,
                          "--app-package", context.packageName),
      runInBackground = true,
      successTitle = "Model Gemini Disimpan ke Sakelar Bersama",
      successMessage = "Termux menulis models.gemini ke " +
        "~/.ter-family/ai-providers.json, kolom lain tidak disentuh, lalu " +
        "mengirim keadaan sakelarnya balik.",
      commandPreview = "python3 ~/bin/tt_status.py --set-gemini-model $model",
    )

  fun setupAndCheckDependencies(context: Context): TermuxLaunchResult {
    val script =
      shell(
        """
        set -u
        FAILED=0
        pause_end() { read -r -p 'Tekan Enter untuk selesai...' _ || true; }
        echo "=== TermuxTube: Setup dan Cek Dependensi ==="
        echo "Skrip terjemahannya murni Python bawaan, jadi tidak ada SDK AI yang perlu dipasang."
        echo ""
        echo "[1/5] Memperbarui daftar paket Termux..."
        pkg update -y || echo "[PERINGATAN] pkg update gagal, lanjut dengan daftar paket yang ada."
        echo "[2/5] Memasang python, ffmpeg, termux-api, dan termux-am..."
        echo "      termux-am itu wajib: lewat perintah am itulah skrip mengirim kabar progress ke aplikasi."
        if ! pkg install -y python ffmpeg termux-api termux-am; then
          echo "[GAGAL] Paket dasar tidak terpasang. Periksa internet dan ruang kosong, lalu jalankan setup lagi."
          pause_end
          exit 1
        fi
        echo "[3/5] Memasang atau memperbarui yt-dlp lewat pip..."
        if ! pip install -U 'yt-dlp[default]'; then
          echo "[PERINGATAN] yt-dlp[default] gagal, mencoba yt-dlp biasa."
          pip install -U yt-dlp || FAILED=1
        fi
        echo "[4/5] Runtime JavaScript untuk yt-dlp (membantu, tetapi tidak wajib)..."
        if command -v deno >/dev/null 2>&1; then
          echo "  deno sudah ada."
        elif command -v node >/dev/null 2>&1; then
          echo "  nodejs sudah ada."
        elif pkg install -y deno; then
          echo "  deno terpasang."
        elif pkg install -y nodejs; then
          echo "  nodejs terpasang."
        else
          echo "  [LEWAT] Runtime JavaScript tidak terpasang. Setup tetap dilanjutkan;"
          echo "          yt-dlp mungkin kehilangan sebagian format sampai runtime itu ada."
        fi
        echo "[5/5] Menyiapkan folder kerja dan memeriksa semuanya..."
        mkdir -p ~/bin ~/fonts ~/.yt_automation_tmp
        if [ ! -d ~/storage/downloads ]; then
          termux-setup-storage || true
        fi
        for cmd in python3 ffmpeg ffprobe yt-dlp am termux-notification; do
          if command -v "§cmd" >/dev/null 2>&1; then
            echo "  [OK] §cmd"
          else
            echo "  [BELUM ADA] §cmd"
            FAILED=1
          fi
        done
        echo "Skrip di ~/bin/:"
        for f in termux-url-opener tt_subtitles.py translate_ai.py srt_to_ass.py make_metadata.py tt_status.py ter_ai.py; do
          if [ -x "§HOME/bin/§f" ]; then
            version="§(grep -a -m1 -o 'TT_SCRIPTS_VERSION[^0-9]*[0-9][0-9.]*' "§HOME/bin/§f" 2>/dev/null | sed 's/.*TT_SCRIPTS_VERSION[^0-9]*//' | sed 's/\.§//')"
            echo "  [OK] ~/bin/§f versi §version"
          elif [ -f "§HOME/bin/§f" ]; then
            echo "  [PERINGATAN] ~/bin/§f ada, tetapi belum bisa dieksekusi"
          else
            echo "  [BELUM ADA] ~/bin/§f, pakai tombol Sebarkan Skrip di aplikasi"
          fi
        done
        if [ -f ~/.ter-family/ter_ai.py ]; then
          echo "  [OK] ~/.ter-family/ter_ai.py (modul bersama keluarga Ter)"
        else
          echo "  [BELUM ADA] ~/.ter-family/ter_ai.py, tombol Sebarkan Skrip ikut menyebarkannya"
        fi
        if [ -f ~/fonts/Montserrat.ttf ]; then
          echo "  [OK] ~/fonts/Montserrat.ttf"
        else
          echo "  [BELUM ADA] ~/fonts/Montserrat.ttf, tombol Sebarkan Skrip ikut mengirimnya"
        fi
        echo ""
        if [ "§FAILED" -ne 0 ]; then
          echo "Ada yang belum beres, baca baris [BELUM ADA] di atas."
        else
          echo "Dependensi dasar siap."
        fi
        pause_end
        """
      )

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", script),
      runInBackground = false,
      successTitle = "Setup Dependensi Dikirim",
      successMessage =
        "Termux memasang python, ffmpeg, termux-api, termux-am, dan yt-dlp. " +
          "Runtime JavaScript dicoba juga, tetapi kegagalannya tidak menggagalkan setup.",
      commandPreview = "pkg install -y python ffmpeg termux-api termux-am && pip install -U 'yt-dlp[default]'",
    )
  }

  /**
   * Sebarkan skrip TermuxTube dan modul bersama dari assets dan font Montserrat bawaan aplikasi.
   *
   * Pemeriksaan versinya dilakukan di tablet sebelum satu berkas pun diubah:
   * kalau ada skrip tablet yang lebih baru daripada skrip aplikasi, seluruh
   * deploy dibatalkan dengan pesan jelas. Itu perbaikan terpenting dari versi
   * lama, yang menimpa apa pun tanpa cadangan dan tanpa bertanya.
   *
   * Muatan dikompresi gzip sebelum Base64. Selain lebih kecil, ini menjaga
   * satu argumen perintah tetap jauh di bawah batas ukuran argumen proses,
   * yang gampang terlampaui kalau semua skrip dan satu font dikirim mentah.
   */
  fun deployAllScripts(context: Context): TermuxLaunchResult {
    val scripts =
      try {
        TermuxScripts.loadAll(context)
      } catch (e: Exception) {
        return TermuxLaunchResult.Error(
          title = "Skrip di Aplikasi Tidak Terbaca",
          message =
            "Aplikasi tidak bisa membaca skrip dari assets/scripts/ " +
              "(${e.localizedMessage ?: e.javaClass.simpleName}). Tidak ada yang dikirim ke Termux.",
          commandPreview = "deploy assets/scripts/* -> ~/bin/",
        )
      }

    val fontBytes: ByteArray? =
      try {
        context.resources.openRawResource(R.font.montserrat).use { it.readBytes() }
      } catch (_: Exception) {
        null
      }

    if (scripts.none { it.fileName == "ter_ai.py" }) {
      return TermuxLaunchResult.Error(
        title = "Modul Bersama Belum Ada di APK Ini",
        message = "APK ini belum membawa ter_ai.py, jadi sakelar AI dan kabar " +
          "ke TerIntegrasi tidak akan jalan. Ini build yang belum lengkap; pakai APK finalnya.",
        commandPreview = "deploy assets/scripts/* -> ~/bin/",
      )
    }
    val script = buildString {
      appendLine(deployPreamble())
      scripts.forEach { appendLine("check_existing '${it.fileName}'") }
      appendLine(deployRefusalGate())
      scripts.forEach { backend ->
        val payload = gzipBase64(backend.content.toByteArray(Charsets.UTF_8))
        appendLine("install_script '${backend.fileName}' '$payload'")
      }
      if (fontBytes != null) {
        appendLine("install_font '${gzipBase64(fontBytes)}'")
      } else {
        appendLine(
          "echo '[PERINGATAN] Font Montserrat bawaan aplikasi tidak terbaca, jadi font tidak dikirim. Skripnya tetap dipasang.'"
        )
      }
      appendLine(deployEpilogue())
    }

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", script),
      runInBackground = false,
      successTitle = "Deploy Skrip ${TermuxScripts.SCRIPTS_VERSION} Dikirim",
      successMessage =
        "Termux memeriksa versi skrip yang sudah ada dulu. Skrip tablet yang lebih baru " +
          "tidak akan ditimpa, berkas lama dicadangkan dengan stempel waktu, dan font " +
          "Montserrat ikut dipasang ke ~/fonts/. Modul bersama keluarga Ter ikut disebarkan ke " +
          "~/.ter-family/, kecuali tablet sudah punya yang lebih baru dari aplikasi lain. " +
          "Hasil pemeriksaannya tampil di terminal Termux.",
      commandPreview =
        "deploy ${scripts.joinToString(", ") { it.fileName }} -> ~/bin/ + Montserrat.ttf -> ~/fonts/",
    )
  }

  private fun deployPreamble(): String =
    shell(
      """
      set -u
      TT_NEW_VERSION="${TermuxScripts.SCRIPTS_VERSION}"
      BIN_DIR="§HOME/bin"
      FONTS_DIR="§HOME/fonts"
      mkdir -p "§BIN_DIR" "§FONTS_DIR" "§HOME/.yt_automation_tmp"
      STAMP="§(date +%Y%m%d-%H%M%S)"
      BACKUP_DIR="§BIN_DIR/backup-§STAMP"
      REFUSED=0
      FAILED=0
      FAM_DIR="§HOME/.ter-family"
      module_version() {
        [ -f "§1" ] || return 0
        sed -n 's/^TER_AI_VERSION = "\([0-9][0-9A-Za-z.\-]*\)".*/\1/p' "§1" | head -n 1
      }
      # Versi modul bersama yang sudah ada dibaca sebelum satu berkas pun
      # diubah, persis kontraknya. Aplikasi yang lebih tua tidak boleh
      # memundurkan fondasi bersama, dan keputusannya tidak boleh bergantung
      # pada keadaan sesudah deploy ini sendiri mulai menulis.
      FAM_OLD="§(module_version "§FAM_DIR/ter_ai.py")"
      pause_end() { read -r -p 'Tekan Enter untuk selesai...' _ || true; }
      echo "=== TermuxTube: Sebarkan Skrip Versi §TT_NEW_VERSION ==="
      echo "Memeriksa skrip yang sudah ada di tablet..."
      extract_version() {
        grep -a -m1 -o "TT_SCRIPTS_VERSION[^0-9]*[0-9][0-9.]*" "§1" 2>/dev/null | sed 's/.*TT_SCRIPTS_VERSION[^0-9]*//' | sed 's/\.§//'
      }
      version_gt() {
        [ "§1" != "§2" ] && [ "§(printf '%s\n%s\n' "§1" "§2" | sort -V | tail -n 1)" = "§1" ]
      }
      check_existing() {
        name="§1"
        target="§BIN_DIR/§name"
        if [ "§name" = "ter_ai.py" ]; then
          # Modul bersama punya versinya sendiri dan tidak ikut gerbang
          # tolak TermuxTube: yang lebih baru di ~/.ter-family/ dilewati
          # nanti dengan pesan, bukan menggagalkan deploy skrip ini.
          if [ -f "§target" ]; then echo "  ter_ai.py: salinan jaring pengaman sudah ada, akan diganti (dicadangkan dulu)"
          else echo "  ter_ai.py: belum ada, akan dipasang"; fi
          return
        fi
        if [ -f "§target" ]; then
          current="§(extract_version "§target")"
          if [ -n "§current" ] && version_gt "§current" "§TT_NEW_VERSION"; then
            echo "[TOLAK] §name di tablet versi §current, lebih baru daripada §TT_NEW_VERSION dari aplikasi."
            REFUSED=1
          elif [ -n "§current" ]; then
            echo "  §name: versi tablet §current, akan diganti §TT_NEW_VERSION"
          else
            echo "  §name: tidak ada penanda versi (skrip lama), akan diganti §TT_NEW_VERSION dengan cadangan"
          fi
        else
          echo "  §name: belum ada, akan dipasang §TT_NEW_VERSION"
        fi
      }
      backup_if_exists() {
        src="§1"
        label="§2"
        if [ -f "§src" ]; then
          mkdir -p "§BACKUP_DIR"
          cp -p "§src" "§BACKUP_DIR/§label"
          echo "  cadangan lama: §BACKUP_DIR/§label"
        fi
      }
      install_script() {
        name="§1"
        payload="§2"
        target="§BIN_DIR/§name"
        tmp="§target.tmp.§§"
        backup_if_exists "§target" "§name"
        if ! printf '%s' "§payload" | base64 -d | gzip -d > "§tmp"; then
          echo "[GAGAL] §name tidak bisa dibongkar di tablet. Berkas lama tidak diubah."
          rm -f "§tmp"
          FAILED=1
          return
        fi
        chmod +x "§tmp"
        mv "§tmp" "§target"
        if [ "§name" = "ter_ai.py" ]; then
          echo "[OK] ~/bin/ter_ai.py versi §(module_version "§target") (jaring pengaman)"
          return
        fi
        installed="§(extract_version "§target")"
        if [ "§installed" = "§TT_NEW_VERSION" ]; then
          echo "[OK] ~/bin/§name versi §installed"
        else
          echo "[PERINGATAN] ~/bin/§name terpasang, tetapi penanda versinya '§installed', bukan §TT_NEW_VERSION."
        fi
      }
      install_font() {
        payload="§1"
        target="§FONTS_DIR/Montserrat.ttf"
        tmp="§target.tmp.§§"
        backup_if_exists "§target" "Montserrat.ttf"
        if ! printf '%s' "§payload" | base64 -d | gzip -d > "§tmp"; then
          echo "[GAGAL] Font Montserrat tidak bisa dibongkar di tablet."
          rm -f "§tmp"
          FAILED=1
          return
        fi
        chmod 644 "§tmp"
        mv "§tmp" "§target"
        echo "[OK] ~/fonts/Montserrat.ttf (§(wc -c < "§target") byte)"
      }
      """
    )

  private fun deployRefusalGate(): String =
    shell(
      """
      if [ "§REFUSED" -ne 0 ]; then
        echo ""
        echo "Deploy dibatalkan seluruhnya dan tidak ada berkas yang diubah."
        echo "Skrip di tablet lebih baru daripada skrip di aplikasi ini, jadi menimpanya hanya akan memundurkan perbaikanmu."
        echo "Perbarui aplikasinya dulu, atau periksa ~/bin/ kalau nomor versi itu tidak kamu kenali."
        pause_end
        exit 1
      fi
      echo ""
      echo "Memasang skrip dan font..."
      """
    )

  /**
   * Sebarkan modul bersama ke ~/.ter-family/, tanpa memundurkannya.
   *
   * Tiap aplikasi keluarga Ter membawa salinan ter_ai.py yang sama persis,
   * jadi tablet bisa saja sudah punya yang lebih baru dari aplikasi lain.
   * Deploy yang lebih tua melewati modulnya dengan pesan yang jelas, bukan
   * menimpanya dan bukan menggagalkan deploy skrip TermuxTube sendiri. Yang
   * lebih tua atau sama dicadangkan ke ~/.ter-family/backup-<stempel>/ dulu,
   * ditulis ke berkas sementara, baru dipindahkan.
   */
  private fun deploySharedModule() = shell(
    """
    echo ""
    echo "Modul bersama keluarga Ter (~/.ter-family/ter_ai.py)..."
    mkdir -p "§FAM_DIR"
    FAM_NEW="§(module_version "§BIN_DIR/ter_ai.py")"
    if [ -z "§FAM_NEW" ]; then
      echo "[GAGAL] ter_ai.py dari aplikasi ini tidak menyatakan versinya, jadi modul bersama tidak diubah."
      FAILED=1
    elif [ -n "§FAM_OLD" ] && version_gt "§FAM_OLD" "§FAM_NEW"; then
      echo "[LEWATI] Modul bersama di tablet versi §FAM_OLD, lebih baru daripada §FAM_NEW dari aplikasi ini. Tidak ditimpa."
    else
      if [ -f "§FAM_DIR/ter_ai.py" ]; then
        mkdir -p "§FAM_DIR/backup-§STAMP"
        cp -p "§FAM_DIR/ter_ai.py" "§FAM_DIR/backup-§STAMP/ter_ai.py"
      fi
      cp "§BIN_DIR/ter_ai.py" "§FAM_DIR/ter_ai.py.tmp.§§"
      mv "§FAM_DIR/ter_ai.py.tmp.§§" "§FAM_DIR/ter_ai.py"
      echo "[OK] ~/.ter-family/ter_ai.py versi §FAM_NEW"
    fi
    """,
  )

  private fun deployEpilogue(): String = deploySharedModule() + "\n" + shell(
    """
    echo ""
    if [ -d "§BACKUP_DIR" ]; then
      echo "Cadangan berkas lama ada di §BACKUP_DIR"
    fi
    if [ "§FAILED" -ne 0 ]; then
      echo "Ada berkas yang gagal dipasang. Baca pesan [GAGAL] di atas sebelum menjalankan job."
      pause_end
      exit 1
    fi
    echo "Selesai. Skrip TermuxTube versi §TT_NEW_VERSION, modul bersama, dan font Montserrat sudah di tempatnya."
    pause_end
    """,
  )

  /**
   * Sinkronkan API key ke ~/.bashrc Termux, termasuk menghapus key yang
   * dikosongkan di aplikasi. Versi lama hanya menulis nilai yang terisi, jadi
   * key yang sudah dihapus di aplikasi tetap hidup di bashrc.
   */
  fun syncApiKeysToBashrc(context: Context, settings: UserSettings): TermuxLaunchResult {
    val keysMap =
      buildString {
        append("GEMINI_API_KEY=").appendLine(settings.geminiApiKey.trim() + "\n")
        append("OPENROUTER_API_KEY=" + settings.openrouterApiKey.trim() + "\n")
      }
    val payloadB64 = Base64.encodeToString(keysMap.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    val pythonPatcher =
      """
      import base64, os, re

      bashrc = os.path.expanduser("~/.bashrc")
      existing = ""
      if os.path.exists(bashrc):
          with open(bashrc, "r", encoding="utf-8", errors="replace") as f:
              existing = f.read()

      payload = base64.b64decode("$payloadB64").decode("utf-8")
      # Key OpenAI/Groq lama sengaja tidak disentuh: keduanya keluar dari
      # jalur aktif, tetapi menghapus key ulil bukan keputusan aplikasi.
      known = ["GEMINI_API_KEY", "OPENROUTER_API_KEY"]
      values = {k: "" for k in known}
      for line in payload.splitlines():
          if "=" in line:
              k, v = line.split("=", 1)
              if k.strip() in values:
                  values[k.strip()] = v.strip()

      def shell_quote(val):
          return "'" + val.replace("'", "'\"'\"'") + "'"

      kept = []
      removed = []
      for ln in existing.splitlines():
          hit = None
          for k in known:
              if re.match(r"^\s*(export\s+)?" + re.escape(k) + "=", ln):
                  hit = k
                  break
          if hit is None:
              kept.append(ln)
          elif not values[hit] and hit not in removed:
              removed.append(hit)

      written = []
      for k in known:
          if values[k]:
              kept.append("export " + k + "=" + shell_quote(values[k]))
              written.append(k)

      with open(bashrc, "w", encoding="utf-8") as f:
          f.write("\n".join(kept).rstrip() + "\n")

      print("Tersimpan di ~/.bashrc:", ", ".join(written) if written else "(tidak ada)")
      print("Dihapus dari ~/.bashrc:", ", ".join(removed) if removed else "(tidak ada)")
      print("Ingat: key di ~/.bashrc berupa teks biasa, jadi jangan bagikan isi berkas itu.")
      """
        .trimIndent()

    val patcherB64 = Base64.encodeToString(pythonPatcher.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    val cmd =
      "printf '%s' '$patcherB64' | base64 -d | python3 && echo 'Selesai sinkronisasi.'; " +
        "read -r -p 'Tekan Enter untuk selesai...' _ || true"

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", cmd),
      runInBackground = false,
      successTitle = "Sinkronisasi ~/.bashrc Dikirim",
      successMessage =
        "Key yang terisi ditulis ke ~/.bashrc Termux, dan key yang kamu kosongkan " +
          "ikut dihapus dari sana. Di Termux key itu teks biasa, bukan terenkripsi.",
      commandPreview = "python3 sync_keys -> ~/.bashrc (tulis key terisi, hapus key kosong)",
    )
  }

  /**
   * Bersihkan hanya job yang punya done.json. Job yang belum selesai justru
   * yang paling berharga disimpan, karena video dan checkpoint terjemahannya
   * membuat job itu bisa dilanjutkan alih-alih diulang dari nol. Karena itu
   * tidak ada opsi "hapus semua" di sini.
   */
  fun cleanTempDirectory(context: Context): TermuxLaunchResult {
    val script =
      shell(
        """
        set -u
        TMP_DIR="§HOME/.yt_automation_tmp"
        mkdir -p "§TMP_DIR"
        REMOVED=0
        KEPT=0
        echo "=== TermuxTube: Bersihkan Job yang Sudah Selesai ==="
        for job in "§TMP_DIR"/*/; do
          [ -d "§job" ] || continue
          if [ -f "§{job}done.json" ]; then
            echo "  menghapus job selesai: §job"
            rm -rf "§job"
            REMOVED=§((REMOVED + 1))
          else
            echo "  menyimpan job belum selesai: §job"
            KEPT=§((KEPT + 1))
          fi
        done
        echo ""
        echo "Dihapus §REMOVED job selesai. Disimpan §KEPT job yang belum selesai supaya bisa dilanjutkan."
        echo "Hasil akhir di folder Download tidak disentuh."
        read -r -p 'Tekan Enter untuk selesai...' _ || true
        """
      )
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", script),
      runInBackground = false,
      successTitle = "Pembersihan Job Selesai Dikirim",
      successMessage =
        "Hanya folder job yang punya done.json yang dihapus. Job yang belum selesai " +
          "disimpan supaya bisa dilanjutkan, bukan diulang dari nol.",
      commandPreview = "hapus ~/.yt_automation_tmp/*/ yang punya done.json saja",
    )
  }

  fun checkFontsInTermux(context: Context, fontName: String): TermuxLaunchResult {
    val safeFont = fontName.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.trim()
    val searchWord = safeFont.split(" ").firstOrNull()?.takeIf { it.isNotBlank() } ?: "Montserrat"
    val script =
      shell(
        """
        set -u
        mkdir -p ~/fonts
        echo 'Font target: $safeFont'
        echo 'Isi ~/fonts/:'
        ls -lh ~/fonts/ || true
        echo ''
        echo 'Font yang dikenal libass (fc-list):'
        fc-list : family 2>/dev/null | grep -i '$searchWord' | sort -u || echo '(tidak ditemukan di fc-list, tetapi skrip tetap bisa memakai berkas di ~/fonts/)'
        read -r -p 'Tekan Enter untuk selesai...' _ || true
        """
      )
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", script),
      runInBackground = false,
      successTitle = "Pengecekan Font Dikirim",
      successMessage = "Memeriksa '$safeFont' di ~/fonts/ dan daftar font libass.",
      commandPreview = "ls -lh ~/fonts/ && fc-list : family | grep -i '$searchWord'",
    )
  }

  private fun gzipBase64(bytes: ByteArray): String {
    val output = ByteArrayOutputStream()
    GZIPOutputStream(output).use { it.write(bytes) }
    return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
  }

  /**
   * Pending intent hasil RUN_COMMAND. Termux mengisi bundle hasilnya sendiri,
   * jadi pending intent ini harus mutable di Android 12 ke atas, dan kode
   * permintaannya harus unik per job supaya hasil job kedua tidak tertelan
   * pending intent job pertama.
   */
  private fun resultPendingIntent(context: Context, jobId: String, jobKind: String = ""): PendingIntent {
    val intent =
      Intent(context, TermuxResultReceiver::class.java).apply {
        action = context.packageName + ".TT_RESULT"
        data = Uri.parse("termuxtube://job/" + Uri.encode(jobId))
        putExtra(TermuxResultReceiver.EXTRA_JOB_ID, jobId)
        putExtra(TermuxResultReceiver.EXTRA_JOB_KIND, jobKind)
      }
    val flags =
      PendingIntent.FLAG_ONE_SHOT or
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    return PendingIntent.getBroadcast(context, jobId.hashCode(), intent, flags)
  }

  private fun dispatchRunCommand(
    context: Context,
    commandPath: String,
    arguments: Array<String>,
    runInBackground: Boolean,
    successTitle: String,
    successMessage: String,
    commandPreview: String,
    pendingResultJobId: String? = null,
    pendingJobKind: String = "",
  ): TermuxLaunchResult {
    val status = checkTermuxStatus(context)
    if (!status.isTermuxInstalled) {
      return TermuxLaunchResult.Error(
        title = "Termux Belum Terpasang",
        message = "Instal Termux versi F-Droid (com.termux) terlebih dahulu agar aplikasi dapat menjalankan skrip.",
        commandPreview = commandPreview,
        requiresTermuxInstall = true,
      )
    }

    if (!status.hasRunCommandPermission) {
      return TermuxLaunchResult.Error(
        title = "Izin RUN_COMMAND Diperlukan",
        message = "Berikan izin 'Run commands in Termux environment' agar perintah dapat dikirim ke Termux.",
        commandPreview = commandPreview,
        requiresPermission = true,
      )
    }

    val intent =
      Intent(ACTION_RUN_COMMAND).apply {
        setClassName(TERMUX_PACKAGE, RUN_COMMAND_SERVICE)
        putExtra(EXTRA_COMMAND_PATH, commandPath)
        putExtra(EXTRA_ARGUMENTS, arguments)
        putExtra(EXTRA_WORKDIR, TERMUX_HOME)
        putExtra(EXTRA_BACKGROUND, runInBackground)
        putExtra(EXTRA_SESSION_ACTION, "0")
        if (pendingResultJobId != null) {
          putExtra(EXTRA_PENDING_INTENT, resultPendingIntent(context, pendingResultJobId, pendingJobKind))
        }
      }

    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
          context.startForegroundService(intent)
        } catch (_: IllegalStateException) {
          context.startService(intent)
        }
      } else {
        context.startService(intent)
      }
      TermuxLaunchResult.Success(
        title = successTitle,
        message = successMessage,
        commandPreview = commandPreview,
      )
    } catch (e: SecurityException) {
      TermuxLaunchResult.Error(
        title = "Izin Termux Ditolak",
        message =
          "Pastikan 'allow-external-apps = true' sudah aktif di ~/.termux/termux.properties dan izin RUN_COMMAND aktif (${e.localizedMessage ?: "SecurityException"}).",
        commandPreview = commandPreview,
        requiresPermission = true,
      )
    } catch (_: ActivityNotFoundException) {
      TermuxLaunchResult.Error(
        title = "Layanan Termux Tidak Ditemukan",
        message = "Instal ulang Termux versi F-Droid (com.termux) agar RunCommandService tersedia.",
        commandPreview = commandPreview,
        requiresTermuxInstall = true,
      )
    } catch (e: IllegalStateException) {
      TermuxLaunchResult.Error(
        title = "Termux Tidak Dapat Dimulai di Background",
        message =
          "Buka aplikasi Termux sekali terlebih dahulu atau matikan mode Background (${e.localizedMessage ?: "IllegalStateException"}).",
        commandPreview = commandPreview,
      )
    } catch (e: Exception) {
      TermuxLaunchResult.Error(
        title = "Gagal Mengirim ke Termux",
        message =
          e.localizedMessage
            ?: "Terjadi kesalahan saat memanggil RunCommandService. Pastikan allow-external-apps = true.",
        commandPreview = commandPreview,
      )
    }
  }
}
