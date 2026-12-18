package com.example.termux

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.core.content.ContextCompat
import com.example.model.AiProvider
import com.example.model.AutomationMode
import com.example.model.SubtitleStyle
import com.example.model.TermuxLaunchResult
import com.example.model.TermuxStatus
import com.example.model.UserSettings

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

  const val TERMUX_HOME = "/data/data/com.termux/files/home"
  const val TERMUX_BIN = "$TERMUX_HOME/bin"
  const val TERMUX_SHELL = "/data/data/com.termux/files/usr/bin/bash"
  const val TERMUX_OPENER = "$TERMUX_BIN/termux-url-opener"

  const val ALLOW_EXTERNAL_CMD =
    "mkdir -p ~/.termux && (grep -q '^allow-external-apps' ~/.termux/termux.properties 2>/dev/null && sed -i 's/^allow-external-apps.*/allow-external-apps = true/' ~/.termux/termux.properties || echo 'allow-external-apps = true' >> ~/.termux/termux.properties) && termux-reload-settings"

  private val YOUTUBE_URL_REGEX =
    Regex("""https?://(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be)/\S+""", RegexOption.IGNORE_CASE)

  fun extractYouTubeUrl(rawText: String): String {
    val trimmed = rawText.trim()
    val match = YOUTUBE_URL_REGEX.find(trimmed)
    return match?.value?.trimEnd('.', ',', ';', ')', ']') ?: trimmed
  }

  fun isValidYouTubeUrl(url: String): Boolean {
    return YOUTUBE_URL_REGEX.matches(url.trim())
  }

  fun checkTermuxStatus(context: Context): TermuxStatus {
    val pm = context.packageManager
    val termuxInfo =
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(TERMUX_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
          @Suppress("DEPRECATION")
          pm.getPackageInfo(TERMUX_PACKAGE, 0)
        }
      } catch (_: Exception) {
        null
      }

    val termuxApiInstalled =
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(TERMUX_API_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
          @Suppress("DEPRECATION")
          pm.getPackageInfo(TERMUX_API_PACKAGE, 0)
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
      // Abaikan secara aman jika tidak ada handler pengaturan
    }
  }

  fun openFDroidTermux(context: Context): Boolean {
    return try {
      val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_TERMUX_URL)).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
      true
    } catch (_: Exception) {
      false
    }
  }

  fun openTermuxApp(context: Context): Boolean {
    return try {
      val intent = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE) ?: return false
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
      true
    } catch (_: Exception) {
      false
    }
  }

  fun buildAutomationCommandPreview(
    url: String,
    mode: AutomationMode,
    provider: AiProvider,
    model: String,
    subLang: String,
    subtitleStyle: SubtitleStyle,
    settings: UserSettings,
  ): String {
    return buildString {
      append("~/bin/termux-url-opener \"$url\"")
      append(" --mode ${mode.code}")
      append(" --provider ${provider.id}")
      append(" --model $model")
      append(" --lang $subLang")
      append(" --style ${subtitleStyle.id}")
      append(" --batch-size ${settings.batchSize}")
      append(" --font \"${settings.subtitleFont}\"")
    }
  }

  fun runAutomation(
    context: Context,
    url: String,
    mode: AutomationMode,
    provider: AiProvider,
    model: String,
    subLang: String,
    subtitleStyle: SubtitleStyle,
    settings: UserSettings,
  ): TermuxLaunchResult {
    val args =
      arrayOf(
        url.trim(),
        "--mode",
        mode.code.toString(),
        "--provider",
        provider.id,
        "--model",
        model.trim(),
        "--lang",
        subLang.trim().ifEmpty { "ar,ar-orig,ar-EG,ar-SA,en" },
        "--style",
        subtitleStyle.id,
        "--batch-size",
        settings.batchSize.coerceIn(10, 200).toString(),
        "--font",
        settings.subtitleFont.trim().ifEmpty { "Montserrat Medium" },
      )
    val preview =
      buildAutomationCommandPreview(url.trim(), mode, provider, model, subLang, subtitleStyle, settings)

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_OPENER,
      arguments = args,
      runInBackground = settings.runInBackground,
      successTitle = "Perintah Dikirim ke Termux",
      successMessage =
        if (settings.runInBackground) {
          "Mode ${mode.code} berjalan di background. Pantau notifikasi Termux."
        } else {
          "Membuka terminal Termux untuk memproses mode ${mode.code} (${mode.shortTitle})."
        },
      commandPreview = preview,
    )
  }

  fun setupAndCheckDependencies(context: Context): TermuxLaunchResult {
    val script =
      """
      set -e
      echo "=== TermuxTube: Setup & Cek Dependensi ==="
      echo "[1/4] Memperbarui paket Termux..."
      pkg update -y
      pkg install -y python ffmpeg git termux-api
      echo "[2/4] Memasang/update library Python..."
      pip install -U yt-dlp google-genai openai
      echo "[3/4] Menyiapkan direktori kerja..."
      mkdir -p ~/bin ~/fonts ~/.yt_automation_tmp
      if [ ! -d ~/storage/downloads ]; then
        termux-setup-storage || true
      fi
      echo "[4/4] Memeriksa skrip di ~/bin/:"
      for f in termux-url-opener translate_ai.py srt_to_ass.py; do
        if [ -x "${'$'}HOME/bin/${'$'}f" ]; then
          echo "  [OK] ~/bin/${'$'}f (executable)"
        elif [ -f "${'$'}HOME/bin/${'$'}f" ]; then
          echo "  [WARN] ~/bin/${'$'}f (belum +x)"
        else
          echo "  [MISSING] ~/bin/${'$'}f — gunakan tombol Deploy Skrip di TermuxTube"
        fi
      done
      echo ""
      echo "Font di ~/fonts/:"
      ls -la ~/fonts/ 2>/dev/null || echo "  (kosong)"
      echo ""
      echo "Status selesai! Tekan Enter untuk menutup..."
      read -r _ || true
      """
        .trimIndent()

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", script),
      runInBackground = false,
      successTitle = "Setup Dependensi Dimulai",
      successMessage = "Termux menjalankan instalasi python, ffmpeg, git, termux-api, yt-dlp, google-genai, openai.",
      commandPreview = "pkg install -y python ffmpeg git termux-api && pip install -U yt-dlp google-genai openai",
    )
  }

  fun deployAllScripts(context: Context): TermuxLaunchResult {
    val bashCommands = buildString {
      appendLine("set -e")
      appendLine("mkdir -p ~/bin ~/fonts ~/.yt_automation_tmp")
      TermuxScripts.ALL_SCRIPTS.forEach { script ->
        val b64 = Base64.encodeToString(script.content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        appendLine("printf '%s' '$b64' | base64 -d > \"\$HOME/bin/${script.fileName}\"")
        appendLine("chmod +x \"\$HOME/bin/${script.fileName}\"")
        appendLine("echo '[OK] Deployed ~/bin/${script.fileName}'")
      }
      appendLine("echo ''")
      appendLine("echo 'Semua 3 skrip backend berhasil dipasang di ~/bin/'")
      appendLine("read -r -p 'Tekan Enter untuk selesai...' _ || true")
    }

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", bashCommands),
      runInBackground = false,
      successTitle = "Deploy 3 Skrip ke ~/bin/",
      successMessage = "termux-url-opener, translate_ai.py, dan srt_to_ass.py dikirim ke Termux.",
      commandPreview = "deploy termux-url-opener, translate_ai.py, srt_to_ass.py -> ~/bin/",
    )
  }

  fun syncApiKeysToBashrc(context: Context, settings: UserSettings): TermuxLaunchResult {
    val keysMap =
      buildString {
        append("GEMINI_API_KEY=").appendLine(settings.geminiApiKey.trim())
        append("OPENAI_API_KEY=").appendLine(settings.openaiApiKey.trim())
        append("GROQ_API_KEY=").appendLine(settings.groqApiKey.trim())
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
updates = {}
for line in payload.splitlines():
    if "=" in line:
        k, v = line.split("=", 1)
        if v.strip():
            updates[k.strip()] = v.strip()

def shell_quote(val: str) -> str:
    return "'" + val.replace("'", "'\"'\"'") + "'"

lines = existing.splitlines()
filtered = []
for ln in lines:
    if any(re.match(rf"^\s*export\s+{re.escape(k)}=", ln) for k in updates):
        continue
    filtered.append(ln)

for k, v in updates.items():
    filtered.append(f"export {k}={shell_quote(v)}")

with open(bashrc, "w", encoding="utf-8") as f:
    f.write("\n".join(filtered).rstrip() + "\n")

print("Tersinkron ke ~/.bashrc:", ", ".join(updates.keys()) if updates else "(tidak ada key diisi)")
"""
        .trimIndent()

    val patcherB64 = Base64.encodeToString(pythonPatcher.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    val cmd =
      "printf '%s' '$patcherB64' | base64 -d | python3 && source ~/.bashrc && echo 'Selesai sinkronisasi!' && read -r -p 'Tekan Enter...' _ || true"

    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", cmd),
      runInBackground = false,
      successTitle = "Sinkronisasi ~/.bashrc Dikirim",
      successMessage = "API Key yang terisi akan diperbarui aman di ~/.bashrc Termux.",
      commandPreview = "python3 sync_keys -> ~/.bashrc (base64-encoded, safe quotes)",
    )
  }

  fun cleanTempDirectory(context: Context): TermuxLaunchResult {
    val cmd =
      "rm -rf ~/.yt_automation_tmp && mkdir -p ~/.yt_automation_tmp && echo '[OK] Folder sementara ~/.yt_automation_tmp dibersihkan.' && read -r -p 'Tekan Enter...' _ || true"
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", cmd),
      runInBackground = false,
      successTitle = "Pembersihan Temp Dikirim",
      successMessage = "Menghapus cache video & subtitle sementara di ~/.yt_automation_tmp.",
      commandPreview = "rm -rf ~/.yt_automation_tmp && mkdir -p ~/.yt_automation_tmp",
    )
  }

  fun checkFontsInTermux(context: Context, fontName: String): TermuxLaunchResult {
    val safeFont = fontName.replace("'", "")
    val cmd =
      "mkdir -p ~/fonts && echo 'Font target: $safeFont' && echo 'Isi ~/fonts/:' && ls -lh ~/fonts/ || true; echo ''; echo 'Font sistem libass (fc-list):'; fc-list : family 2>/dev/null | grep -i '${safeFont.split(" ").firstOrNull() ?: "Montserrat"}' | sort -u || echo '(tidak ditemukan di fc-list)'; read -r -p 'Tekan Enter...' _ || true"
    return dispatchRunCommand(
      context = context,
      commandPath = TERMUX_SHELL,
      arguments = arrayOf("-lc", cmd),
      runInBackground = false,
      successTitle = "Pengecekan Font Dimulai",
      successMessage = "Memeriksa '$fontName' di ~/fonts/ dan cache libass.",
      commandPreview = "ls -lh ~/fonts/ && fc-list : family | grep -i '${safeFont.split(" ").firstOrNull() ?: "Montserrat"}'",
    )
  }

  private fun dispatchRunCommand(
    context: Context,
    commandPath: String,
    arguments: Array<String>,
    runInBackground: Boolean,
    successTitle: String,
    successMessage: String,
    commandPreview: String,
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
        message =
          "Instal ulang Termux versi F-Droid (com.termux) agar RunCommandService tersedia.",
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
