package com.example.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object CryptoHelper {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val KEY_ALIAS = "termuxtube_api_key_master"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val IV_SIZE_BYTES = 12
  private const val TAG_SIZE_BITS = 128

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
    if (existing != null) return existing.secretKey

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec =
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  /**
   * Enkripsi satu API key untuk disimpan di dalam aplikasi.
   *
   * Hasilnya null kalau Keystore gagal. Pemanggil WAJIB memberi tahu pengguna
   * dan tidak boleh menulis apa pun, karena versi lama mengembalikan teks
   * kosong di sini lalu aplikasi tetap bilang "tersimpan" padahal key hilang.
   * Teks kosong yang masuk memang berarti pengguna mengosongkan key, dan itu
   * dikembalikan sebagai teks kosong.
   */
  fun encrypt(plainText: String): String? {
    if (plainText.isEmpty()) return ""
    return try {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
      val iv = cipher.iv ?: return null
      val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
      val combined = ByteArray(iv.size + cipherBytes.size)
      System.arraycopy(iv, 0, combined, 0, iv.size)
      System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
      Base64.encodeToString(combined, Base64.NO_WRAP)
    } catch (_: Exception) {
      null
    }
  }

  fun decrypt(encryptedBase64: String): String {
    if (encryptedBase64.isEmpty()) return ""
    return try {
      val combined = Base64.decode(encryptedBase64, Base64.NO_WRAP)
      if (combined.size <= IV_SIZE_BYTES) return ""
      val iv = combined.copyOfRange(0, IV_SIZE_BYTES)
      val cipherBytes = combined.copyOfRange(IV_SIZE_BYTES, combined.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      val spec = GCMParameterSpec(TAG_SIZE_BITS, iv)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
      String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    } catch (_: Exception) {
      // Key tersimpan tidak bisa dibaca lagi (misalnya kunci Keystore hilang
      // setelah restore). Kembalikan kosong supaya pengguna mengisi ulang,
      // bukan mengarang nilai.
      ""
    }
  }
}
