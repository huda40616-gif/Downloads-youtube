package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.AiProvider
import com.example.model.AutomationMode
import com.example.model.SubtitleStyle
import com.example.model.TermuxLaunchResult
import com.example.model.UserSettings
import com.example.termux.TermuxRunner
import com.example.termux.TermuxScripts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TermuxTubeUnitTest {

  @Test
  fun `extractYouTubeUrl cleans share text and validates host`() {
    val shared = "Tonton film ini! https://youtu.be/dQw4w9WgXcQ?si=abc123."
    val extracted = TermuxRunner.extractYouTubeUrl(shared)
    assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc123", extracted)
    assertTrue(TermuxRunner.isValidYouTubeUrl(extracted))
    assertFalse(TermuxRunner.isValidYouTubeUrl("https://example.com/video"))
  }

  @Test
  fun `embedded backend scripts contain audited Arabic and ASS rules`() {
    assertEquals(3, TermuxScripts.ALL_SCRIPTS.size)
    assertTrue(TermuxScripts.TERMUX_URL_OPENER.contains("""SUB_LANGS="ar,ar-orig,ar-EG,ar-SA,en""""))
    assertTrue(TermuxScripts.TERMUX_URL_OPENER.contains("BATCH_SIZE=80"))
    assertTrue(TermuxScripts.TERMUX_URL_OPENER.contains(">&2"))
    assertTrue(TermuxScripts.TRANSLATE_AI_PY.contains("def build_prompt("))
    assertTrue(TermuxScripts.TRANSLATE_AI_PY.contains("2 ** attempt"))
    assertTrue(TermuxScripts.TRANSLATE_AI_PY.contains("Fusha"))
    assertTrue(TermuxScripts.SRT_TO_ASS_PY.contains(""""override_prefix": r"{\be0}""""))
    assertFalse(TermuxScripts.SRT_TO_ASS_PY.contains(""""override_prefix": r"{\blur2}""""))
    assertTrue(TermuxScripts.SRT_TO_ASS_PY.contains("&H73000000"))
    assertTrue(TermuxScripts.SRT_TO_ASS_PY.contains("192,192,115,1"))
  }

  @Test
  fun `runAutomation fails gracefully without crashing when Termux is missing`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val result =
      TermuxRunner.runAutomation(
        context = context,
        url = "https://youtu.be/dQw4w9WgXcQ",
        mode = AutomationMode.FULL_HARDSUB,
        provider = AiProvider.GEMINI,
        model = AiProvider.GEMINI.defaultModel,
        subLang = "ar,ar-orig,ar-EG,ar-SA,en",
        subtitleStyle = SubtitleStyle.CINEMATIC,
        settings = UserSettings(),
      )
    assertTrue(result is TermuxLaunchResult.Error)
    val error = result as TermuxLaunchResult.Error
    assertTrue(error.requiresTermuxInstall)
  }
}
