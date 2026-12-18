package com.example

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.ui.theme.MyApplicationTheme
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

private const val APP_CHECK_TAG = "AppCheckInit"
private const val AI_TAG = "YoutubeSeoAi"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val YOUTUBE_UPLOAD_SCOPE = "https://www.googleapis.com/auth/youtube.upload"

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
  "unavailable",
  "overloaded",
  "high demand",
  "resource exhausted",
  "resource_exhausted",
  "quota",
  "rate limit",
  "too many requests",
  "deadline exceeded",
)

fun configureAppCheck(context: Context, intent: Intent?) {
  try {
    if (FirebaseApp.getApps(context).isEmpty()) {
      FirebaseApp.initializeApp(context)
    }

    if (BuildConfig.DEBUG) {
      val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
      if (!debugToken.isNullOrEmpty()) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
          "$DEBUG_STORE_PREFIX$persistenceKey",
          Context.MODE_PRIVATE,
        )
        prefs.edit().putString(DEBUG_SECRET_KEY, debugToken).commit()
        Log.d(APP_CHECK_TAG, "App Check debug secret configured successfully.")
      } else {
        Log.w(APP_CHECK_TAG, "No debug token found in Intent extra.")
      }
      FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        DebugAppCheckProviderFactory.getInstance(),
      )
      Log.d(APP_CHECK_TAG, "DebugAppCheckProviderFactory installed.")
    } else {
      val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
      if (resId != 0) {
        val siteKey = context.getString(resId)
        if (siteKey.isNotBlank()) {
          FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            RecaptchaAppCheckProviderFactory.getInstance(siteKey),
          )
          Log.d(APP_CHECK_TAG, "RecaptchaAppCheckProviderFactory installed.")
        } else {
          Log.e(APP_CHECK_TAG, "recaptcha_site_key resource string is blank.")
        }
      } else {
        Log.e(APP_CHECK_TAG, "recaptcha_site_key string resource not found in package.")
      }
    }
  } catch (e: Exception) {
    Log.e(APP_CHECK_TAG, "Failed to initialize Firebase App Check", e)
  }
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    // Configure Firebase App Check with launch intent before any UI or Firebase operations
    configureAppCheck(this, intent)

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
    )
    setContent {
      MyApplicationTheme {
        Scaffold(
          modifier = Modifier.fillMaxSize(),
          containerColor = Color(0xFF0D0D10),
          contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
          Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            KangbasStudioWebView()
          }
        }
      }
    }
  }
}

class AndroidDownloadBridge(
  private val activity: ComponentActivity,
  private val getWebView: () -> WebView?,
  private val launchYoutubeAuthConsent: (IntentSenderRequest, (String?, String?) -> Unit) -> Unit,
) {
  private val chunkBuffers = ConcurrentHashMap<String, File>()

  private val seoSchema by lazy {
    Schema.obj(
      properties = mapOf(
        "title" to Schema.string(description = "Judul video YouTube menarik dalam Bahasa Indonesia, maksimal 90 karakter"),
        "description" to Schema.string(description = "Deskripsi video YouTube lengkap, ramah, informatif, beserta ajakan subscribe dan hashtag relevan dalam Bahasa Indonesia"),
        "tags" to Schema.array(
          items = Schema.string(),
          description = "6 sampai 10 tag SEO YouTube singkat dalam Bahasa Indonesia/Islami/relevan",
        ),
      ),
    )
  }

  private fun seoConfig(level: ThinkingLevel) = generationConfig {
    responseMimeType = "application/json"
    responseSchema = seoSchema
    maxOutputTokens = 4096
    thinkingConfig = thinkingConfig {
      thinkingLevel = level
    }
  }

  private val primarySeoModel by lazy {
    Firebase.ai.generativeModel(
      modelName = "gemini-4-hydrogen",
      generationConfig = seoConfig(ThinkingLevel.LOW),
    )
  }

  private val fallbackSeoModel by lazy {
    Firebase.ai.generativeModel(
      modelName = "gemini-3.5-flash-lite",
      generationConfig = seoConfig(ThinkingLevel.MINIMAL),
    )
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    if (e is ServerException) {
      val message = e.message.orEmpty().lowercase()
      if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
        return false
      }
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
        TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    return false
  }

  private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primarySeoModel) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(AI_TAG, "Primary model timed out; falling back", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(AI_TAG, "Primary model transient failure; falling back", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackSeoModel) }
  }

  private fun evalJs(script: String) {
    activity.runOnUiThread {
      getWebView()?.evaluateJavascript(script, null)
    }
  }

  private fun persistBytesToDownloads(filename: String, mimeType: String, bytes: ByteArray) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Downloads.DISPLAY_NAME, filename)
          put(MediaStore.Downloads.MIME_TYPE, mimeType)
          put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KangbasStudio")
        }
      val resolver = activity.contentResolver
      val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      if (uri != null) {
        resolver.openOutputStream(uri)?.use { it.write(bytes) }
      }
    } else {
      val dir = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "KangbasStudio")
      if (!dir.exists()) dir.mkdirs()
      FileOutputStream(File(dir, filename)).use { it.write(bytes) }
    }
  }

  private fun persistTempFileToDownloads(tempFile: File, filename: String, mimeType: String) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Downloads.DISPLAY_NAME, filename)
          put(MediaStore.Downloads.MIME_TYPE, mimeType)
          put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KangbasStudio")
        }
      val resolver = activity.contentResolver
      val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      if (uri != null) {
        resolver.openOutputStream(uri)?.use { out ->
          tempFile.inputStream().use { input -> input.copyTo(out) }
        }
      }
    } else {
      val dir = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "KangbasStudio")
      if (!dir.exists()) dir.mkdirs()
      tempFile.copyTo(File(dir, filename), overwrite = true)
    }
  }

  @JavascriptInterface
  fun generateYoutubeSeo(requestId: String, contextJson: String) {
    activity.lifecycleScope.launch(Dispatchers.IO) {
      try {
        val ctxObj = try { JSONObject(contextJson) } catch (_: Exception) { JSONObject() }
        val videoTitle = ctxObj.optString("title", "")
        val videoType = ctxObj.optString("type", "ngaji")
        val details = ctxObj.optString("details", "")

        val promptText = buildString {
          appendLine("Buatkan metadata SEO YouTube profesional dalam Bahasa Indonesia yang sopan, menarik diklik (CTR tinggi tapi tidak berlebihan/clickbait palsu), dan sangat relevan.")
          appendLine("Jenis konten: $videoType")
          if (videoTitle.isNotBlank()) appendLine("Judul/Konteks awal: $videoTitle")
          if (details.isNotBlank()) appendLine("Detail konten: $details")
          appendLine("Format output JSON dengan field:")
          appendLine("- title: maksimal 90 karakter")
          appendLine("- description: 2-3 paragraf singkat + ajakan Like/Subscribe + 3-5 hashtag di akhir")
          appendLine("- tags: array berisi 8 tag kata kunci pencarian YouTube (tanpa tanda #)")
        }

        val jsonString = runWithFallback { model ->
          val buffer = StringBuilder()
          model.generateContentStream(promptText).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) buffer.append(delta)
          }
          buffer.toString()
        }

        if (jsonString.isBlank()) {
          val err = JSONObject().apply {
            put("ok", false)
            put("error", "Model Gemini mengembalikan respons kosong.")
          }.toString()
          evalJs("window.__onAndroidGeminiSeo && window.__onAndroidGeminiSeo(${JSONObject.quote(requestId)}, ${JSONObject.quote(err)});")
          return@launch
        }

        val parsed = JSONObject(jsonString)
        val out = JSONObject().apply {
          put("ok", true)
          put("title", parsed.optString("title", videoTitle))
          put("description", parsed.optString("description", ""))
          put("tags", parsed.optJSONArray("tags") ?: JSONArray())
        }.toString()
        evalJs("window.__onAndroidGeminiSeo && window.__onAndroidGeminiSeo(${JSONObject.quote(requestId)}, ${JSONObject.quote(out)});")
      } catch (e: TimeoutCancellationException) {
        Log.e(AI_TAG, "Gemini SEO timed out", e)
        val err = JSONObject().apply {
          put("ok", false)
          put("error", "Permintaan Gemini habis waktu. Silakan coba lagi.")
        }.toString()
        evalJs("window.__onAndroidGeminiSeo && window.__onAndroidGeminiSeo(${JSONObject.quote(requestId)}, ${JSONObject.quote(err)});")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(AI_TAG, "Gemini SEO failed", e)
        val err = JSONObject().apply {
          put("ok", false)
          put("error", e.localizedMessage ?: "Gagal menghubungi Gemini AI Logic.")
        }.toString()
        evalJs("window.__onAndroidGeminiSeo && window.__onAndroidGeminiSeo(${JSONObject.quote(requestId)}, ${JSONObject.quote(err)});")
      }
    }
  }

  @JavascriptInterface
  fun saveBase64File(filename: String, mimeType: String, base64Data: String) {
    try {
      val bytes = Base64.decode(base64Data, Base64.DEFAULT)
      persistBytesToDownloads(filename, mimeType, bytes)
      activity.runOnUiThread {
        Toast.makeText(activity, "Tersimpan ke Download/KangbasStudio/$filename", Toast.LENGTH_LONG).show()
      }
    } catch (e: Exception) {
      activity.runOnUiThread {
        Toast.makeText(activity, "Gagal menyimpan file: ${e.message}", Toast.LENGTH_SHORT).show()
      }
    }
  }

  @JavascriptInterface
  fun beginChunkedFile(transferId: String) {
    try {
      val tmp = File(activity.cacheDir, "dl_${transferId.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.tmp")
      if (tmp.exists()) tmp.delete()
      chunkBuffers[transferId] = tmp
    } catch (_: Exception) {}
  }

  @JavascriptInterface
  fun appendChunkedFile(transferId: String, base64Chunk: String) {
    try {
      val tmp = chunkBuffers[transferId] ?: return
      val bytes = Base64.decode(base64Chunk, Base64.DEFAULT)
      FileOutputStream(tmp, true).use { it.write(bytes) }
    } catch (_: Exception) {}
  }

  @JavascriptInterface
  fun finishChunkedFile(transferId: String, filename: String, mimeType: String) {
    val tmp = chunkBuffers.remove(transferId) ?: return
    try {
      persistTempFileToDownloads(tmp, filename, mimeType)
      activity.runOnUiThread {
        Toast.makeText(activity, "Tersimpan ke Download/KangbasStudio/$filename", Toast.LENGTH_LONG).show()
      }
    } catch (e: Exception) {
      activity.runOnUiThread {
        Toast.makeText(activity, "Gagal menyimpan file: ${e.message}", Toast.LENGTH_SHORT).show()
      }
    } finally {
      tmp.delete()
    }
  }

  @JavascriptInterface
  fun finishShareVideo(
    transferId: String,
    filename: String,
    mimeType: String,
    title: String,
    description: String,
    preferYoutubeApp: Boolean,
  ) {
    val tmp = chunkBuffers.remove(transferId) ?: return
    try {
      val shareDir = File(activity.cacheDir, "share")
      if (!shareDir.exists()) shareDir.mkdirs()
      // Clean old staged share files older than 2 hours
      val cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000L
      shareDir.listFiles()?.forEach { f ->
        if (f.lastModified() < cutoff) f.delete()
      }
      val safeName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "video_kangbas.mp4" }
      val shareFile = File(shareDir, safeName)
      tmp.copyTo(shareFile, overwrite = true)

      val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", shareFile)
      val cleanMime = mimeType.ifBlank { "video/*" }

      activity.runOnUiThread {
        try {
          val caption = buildString {
            if (title.isNotBlank()) appendLine(title)
            if (description.isNotBlank()) append(description)
          }.trim()
          if (caption.isNotBlank()) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("YouTube Caption", caption))
          }

          val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = cleanMime
            putExtra(Intent.EXTRA_STREAM, uri)
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
            if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
            clipData = ClipData.newRawUri("Video", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }

          var launchedDirect = false
          if (preferYoutubeApp) {
            val ytIntent = Intent(sendIntent).setPackage("com.google.android.youtube")
            if (ytIntent.resolveActivity(activity.packageManager) != null) {
              try {
                activity.startActivity(ytIntent)
                launchedDirect = true
              } catch (_: Exception) {}
            }
          }
          if (!launchedDirect) {
            val chooser = Intent.createChooser(sendIntent, "Kirim Video ke YouTube").apply {
              addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(chooser)
          }
          if (caption.isNotBlank()) {
            Toast.makeText(activity, "Judul & deskripsi juga disalin ke clipboard!", Toast.LENGTH_SHORT).show()
          }
        } catch (e: Exception) {
          Toast.makeText(activity, "Gagal membuka aplikasi kirim: ${e.message}", Toast.LENGTH_LONG).show()
        }
      }
    } catch (e: Exception) {
      activity.runOnUiThread {
        Toast.makeText(activity, "Gagal menyiapkan video untuk dibagikan: ${e.message}", Toast.LENGTH_SHORT).show()
      }
    } finally {
      tmp.delete()
    }
  }

  private fun emitYoutubeProgress(uploadId: String, pct: Int, message: String) {
    val payload = JSONObject().apply {
      put("uploadId", uploadId)
      put("pct", pct)
      put("message", message)
    }.toString()
    evalJs("window.__onYoutubeUploadProgress && window.__onYoutubeUploadProgress(${JSONObject.quote(payload)});")
  }

  private fun emitYoutubeDone(uploadId: String, ok: Boolean, videoId: String = "", url: String = "", thumbUploaded: Boolean = false, error: String = "") {
    val payload = JSONObject().apply {
      put("uploadId", uploadId)
      put("ok", ok)
      put("videoId", videoId)
      put("url", url)
      put("thumbUploaded", thumbUploaded)
      put("error", error)
    }.toString()
    evalJs("window.__onYoutubeUploadDone && window.__onYoutubeUploadDone(${JSONObject.quote(payload)});")
  }

  @JavascriptInterface
  fun finishYoutubeUpload(transferId: String, uploadId: String, metaJson: String) {
    val tmp = chunkBuffers.remove(transferId)
    if (tmp == null || !tmp.exists()) {
      emitYoutubeDone(uploadId, ok = false, error = "File video sementara tidak ditemukan.")
      return
    }

    emitYoutubeProgress(uploadId, 5, "Meminta izin akun Google YouTube...")
    val authRequest = AuthorizationRequest.builder()
      .setRequestedScopes(listOf(Scope(YOUTUBE_UPLOAD_SCOPE)))
      .build()

    Identity.getAuthorizationClient(activity)
      .authorize(authRequest)
      .addOnSuccessListener { result ->
        if (result.hasResolution() && result.pendingIntent != null) {
          val req = IntentSenderRequest.Builder(result.pendingIntent!!.intentSender).build()
          launchYoutubeAuthConsent(req) { token, err ->
            if (!token.isNullOrBlank()) {
              performYoutubeResumableUpload(tmp, uploadId, metaJson, token)
            } else {
              tmp.delete()
              emitYoutubeDone(uploadId, ok = false, error = err ?: "Izin upload YouTube dibatalkan.")
            }
          }
        } else {
          val token = result.accessToken
          if (!token.isNullOrBlank()) {
            performYoutubeResumableUpload(tmp, uploadId, metaJson, token)
          } else {
            tmp.delete()
            emitYoutubeDone(uploadId, ok = false, error = "Token akses Google YouTube tidak tersedia.")
          }
        }
      }
      .addOnFailureListener { e ->
        tmp.delete()
        val msg = e.localizedMessage ?: "Gagal menghubungkan akun Google."
        emitYoutubeDone(
          uploadId,
          ok = false,
          error = "Otorisasi YouTube gagal ($msg). Pastikan perangkat memiliki akun Google aktif, atau gunakan 'Kirim via Aplikasi YouTube'.",
        )
      }
  }

  private fun performYoutubeResumableUpload(
    videoFile: File,
    uploadId: String,
    metaJson: String,
    accessToken: String,
  ) {
    activity.lifecycleScope.launch(Dispatchers.IO) {
      try {
        val meta = try { JSONObject(metaJson) } catch (_: Exception) { JSONObject() }
        val title = meta.optString("title", "Video Mesin YT Kangbas").take(100).ifBlank { "Video Mesin YT Kangbas" }
        val description = meta.optString("description", "")
        val tagsArr = meta.optJSONArray("tags") ?: JSONArray()
        val categoryId = meta.optString("categoryId", "22").ifBlank { "22" }
        val privacy = meta.optString("privacyStatus", "public").ifBlank { "public" }
        val madeForKids = meta.optBoolean("madeForKids", false)
        val syntheticMedia = meta.optBoolean("containsSyntheticMedia", false)
        val mimeType = meta.optString("mimeType", "video/mp4").ifBlank { "video/mp4" }
        val thumbBase64 = meta.optString("thumbnailBase64", "")
        val thumbMime = meta.optString("thumbnailMime", "image/jpeg").ifBlank { "image/jpeg" }

        val snippet = JSONObject().apply {
          put("title", title)
          put("description", description)
          if (tagsArr.length() > 0) put("tags", tagsArr)
          put("categoryId", categoryId)
        }
        val status = JSONObject().apply {
          put("privacyStatus", privacy)
          put("selfDeclaredMadeForKids", madeForKids)
          put("containsSyntheticMedia", syntheticMedia)
        }
        val bodyObj = JSONObject().apply {
          put("snippet", snippet)
          put("status", status)
        }

        emitYoutubeProgress(uploadId, 12, "Membuka sesi upload YouTube...")
        val fileLen = videoFile.length()
        val initConn = (URL("https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status")
          .openConnection() as HttpURLConnection).apply {
          requestMethod = "POST"
          connectTimeout = 20000
          readTimeout = 30000
          doOutput = true
          setRequestProperty("Authorization", "Bearer $accessToken")
          setRequestProperty("Content-Type", "application/json; charset=UTF-8")
          setRequestProperty("X-Upload-Content-Length", fileLen.toString())
          setRequestProperty("X-Upload-Content-Type", mimeType)
          outputStream.use { it.write(bodyObj.toString().toByteArray(Charsets.UTF_8)) }
        }

        val uploadUrl: String?
        try {
          val initCode = initConn.responseCode
          if (initCode !in 200..299) {
            val errBody = initConn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            emitYoutubeDone(uploadId, ok = false, error = "Inisialisasi YouTube ditolak ($initCode): ${errBody.take(260)}")
            return@launch
          }
          uploadUrl = initConn.getHeaderField("Location")
        } finally {
          initConn.disconnect()
        }

        if (uploadUrl.isNullOrBlank()) {
          emitYoutubeDone(uploadId, ok = false, error = "Server YouTube tidak mengembalikan URL unggahan.")
          return@launch
        }

        emitYoutubeProgress(uploadId, 18, "Mengunggah video ke YouTube (0%)...")
        val putConn = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
          requestMethod = "PUT"
          connectTimeout = 30000
          readTimeout = 120000
          doOutput = true
          setFixedLengthStreamingMode(fileLen)
          setRequestProperty("Authorization", "Bearer $accessToken")
          setRequestProperty("Content-Type", mimeType)
        }

        var videoId = ""
        try {
          putConn.outputStream.use { out ->
            videoFile.inputStream().use { input ->
              val buf = ByteArray(64 * 1024)
              var sent = 0L
              var lastPct = 18
              while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                sent += n
                val pct = 18 + ((sent.toDouble() / fileLen.coerceAtLeast(1L)) * 74.0).toInt()
                if (pct > lastPct) {
                  lastPct = pct
                  val uploadPct = ((sent.toDouble() / fileLen.coerceAtLeast(1L)) * 100.0).toInt()
                  emitYoutubeProgress(uploadId, pct.coerceAtMost(92), "Mengunggah video ke YouTube ($uploadPct%)...")
                }
              }
              out.flush()
            }
          }

          val putCode = putConn.responseCode
          val respText = (if (putCode in 200..299) putConn.inputStream else putConn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
          if (putCode !in 200..299) {
            emitYoutubeDone(uploadId, ok = false, error = "Upload video gagal ($putCode): ${respText.take(260)}")
            return@launch
          }
          val respJson = try { JSONObject(respText) } catch (_: Exception) { JSONObject() }
          videoId = respJson.optString("id", "")
        } finally {
          putConn.disconnect()
        }

        var thumbUploaded = false
        if (videoId.isNotBlank() && thumbBase64.isNotBlank()) {
          emitYoutubeProgress(uploadId, 95, "Mengunggah thumbnail video...")
          try {
            val thumbBytes = Base64.decode(thumbBase64, Base64.DEFAULT)
            val thumbConn = (URL("https://www.googleapis.com/upload/youtube/v3/thumbnails/set?videoId=$videoId&uploadType=media")
              .openConnection() as HttpURLConnection).apply {
              requestMethod = "POST"
              connectTimeout = 15000
              readTimeout = 30000
              doOutput = true
              setFixedLengthStreamingMode(thumbBytes.size)
              setRequestProperty("Authorization", "Bearer $accessToken")
              setRequestProperty("Content-Type", thumbMime)
              outputStream.use { it.write(thumbBytes) }
            }
            try {
              thumbUploaded = thumbConn.responseCode in 200..299
            } finally {
              thumbConn.disconnect()
            }
          } catch (_: Exception) {}
        }

        val finalUrl = if (videoId.isNotBlank()) "https://youtu.be/$videoId" else "https://studio.youtube.com"
        emitYoutubeProgress(uploadId, 100, "Selesai diunggah ke YouTube!")
        emitYoutubeDone(uploadId, ok = true, videoId = videoId, url = finalUrl, thumbUploaded = thumbUploaded)
      } catch (e: Exception) {
        emitYoutubeDone(uploadId, ok = false, error = e.localizedMessage ?: "Gagal mengunggah ke YouTube.")
      } finally {
        videoFile.delete()
      }
    }
  }

  @JavascriptInterface
  fun downloadRemoteUrl(url: String, filename: String, mimeType: String) {
    try {
      val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
      val safeName = filename.ifBlank { URLUtil.guessFileName(url, null, mimeType) }
      val request =
        DownloadManager.Request(Uri.parse(url))
          .setTitle(safeName)
          .setDescription("Mengunduh dari Mesin YT Kangbas")
          .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
          .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "KangbasStudio/$safeName")
      if (mimeType.isNotBlank()) request.setMimeType(mimeType)
      dm.enqueue(request)
      activity.runOnUiThread {
        Toast.makeText(activity, "Mengunduh $safeName ke Download/KangbasStudio...", Toast.LENGTH_LONG).show()
      }
    } catch (e: Exception) {
      activity.runOnUiThread {
        Toast.makeText(activity, "Gagal mengunduh: ${e.message}", Toast.LENGTH_SHORT).show()
      }
    }
  }

  @JavascriptInterface
  fun openExternalUrl(url: String) {
    try {
      val trimmed = url.trim()
      if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) return
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      activity.startActivity(intent)
    } catch (e: Exception) {
      activity.runOnUiThread {
        Toast.makeText(activity, "Tidak dapat membuka tautan: ${e.message}", Toast.LENGTH_SHORT).show()
      }
    }
  }

  @JavascriptInterface
  fun fetchQuranAudioBase64(url: String): String {
    return try {
      val allowedHosts = setOf(
        "everyayah.com",
        "www.everyayah.com",
        "cdn.islamic.network",
        "verses.quran.com",
        "audio.qurancdn.com",
        "mirrors.quranicaudio.com",
        "download.quranicaudio.com",
      )
      var currentUrl = url.trim()
      var hops = 0
      while (hops < 5) {
        val parsed = Uri.parse(currentUrl)
        val host = parsed.host?.lowercase() ?: return ""
        if ((parsed.scheme != "https" && parsed.scheme != "http") || !allowedHosts.any { host == it || host.endsWith(".$it") }) {
          return ""
        }
        val conn = URL(currentUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.instanceFollowRedirects = false
        conn.requestMethod = "GET"
        conn.setRequestProperty(
          "User-Agent",
          "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
        )
        try {
          val code = conn.responseCode
          if (code in 300..399) {
            val loc = conn.getHeaderField("Location") ?: return ""
            currentUrl = URL(URL(currentUrl), loc).toString()
            hops++
            continue
          }
          if (code !in 200..299) return ""
          val bytes = conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
              val n = input.read(buf)
              if (n <= 0) break
              total += n
              if (total > 12 * 1024 * 1024) break
              out.write(buf, 0, n)
            }
            out.toByteArray()
          }
          return Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
          conn.disconnect()
        }
      }
      ""
    } catch (_: Exception) {
      ""
    }
  }

  @JavascriptInterface
  fun apiRequest(url: String, method: String, authHeader: String, bodyJson: String): String {
    return try {
      val allowedApiHosts = setOf("api.kie.ai", "api.sunoapi.org", "kieai.redpandaai.co")
      val parsed = Uri.parse(url.trim())
      val host = parsed.host?.lowercase() ?: return ""
      if (parsed.scheme != "https" || !allowedApiHosts.any { host == it || host.endsWith(".$it") }) {
        return ""
      }
      val conn = URL(url.trim()).openConnection() as HttpURLConnection
      conn.connectTimeout = 15000
      conn.readTimeout = 30000
      conn.requestMethod = if (method.equals("POST", ignoreCase = true)) "POST" else "GET"
      conn.setRequestProperty(
        "User-Agent",
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
      )
      conn.setRequestProperty("Accept", "application/json")
      if (authHeader.isNotBlank()) conn.setRequestProperty("Authorization", authHeader)
      if (conn.requestMethod == "POST") {
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
      }
      try {
        val code = conn.responseCode
        val stream = if (code in 200..399) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        JSONObject().apply {
          put("status", code)
          put("body", text)
        }.toString()
      } finally {
        conn.disconnect()
      }
    } catch (e: Exception) {
      JSONObject().apply {
        put("status", 0)
        put("error", e.message ?: "network")
      }.toString()
    }
  }

  @JavascriptInterface
  fun fetchRemoteAudioBase64(url: String): String {
    return try {
      var currentUrl = url.trim()
      var hops = 0
      while (hops < 5) {
        val parsed = Uri.parse(currentUrl)
        val host = parsed.host?.lowercase() ?: return ""
        if (parsed.scheme != "https" || host == "localhost" || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) {
          return ""
        }
        val conn = URL(currentUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 25000
        conn.instanceFollowRedirects = false
        conn.requestMethod = "GET"
        conn.setRequestProperty(
          "User-Agent",
          "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
        )
        try {
          val code = conn.responseCode
          if (code in 300..399) {
            val loc = conn.getHeaderField("Location") ?: return ""
            currentUrl = URL(URL(currentUrl), loc).toString()
            hops++
            continue
          }
          if (code !in 200..299) return ""
          val bytes = conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
              val n = input.read(buf)
              if (n <= 0) break
              total += n
              if (total > 24 * 1024 * 1024) break
              out.write(buf, 0, n)
            }
            out.toByteArray()
          }
          return Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
          conn.disconnect()
        }
      }
      ""
    } catch (_: Exception) {
      ""
    }
  }

  @JavascriptInterface
  fun saveAppStateBackup(json: String) {
    try {
      val tmp = File(activity.filesDir, "kangbas_state_backup.tmp")
      val dst = File(activity.filesDir, "kangbas_state_backup.json")
      tmp.writeText(json, Charsets.UTF_8)
      if (!tmp.renameTo(dst)) {
        dst.writeText(json, Charsets.UTF_8)
        tmp.delete()
      }
    } catch (_: Exception) {}
  }

  @JavascriptInterface
  fun loadAppStateBackup(): String {
    return try {
      val dst = File(activity.filesDir, "kangbas_state_backup.json")
      if (dst.exists()) dst.readText(Charsets.UTF_8) else ""
    } catch (_: Exception) {
      ""
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun KangbasStudioWebView() {
  val context = LocalContext.current
  val activity = context as? ComponentActivity
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var canGoBack by remember { mutableStateOf(false) }
  var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
  var pendingAuthCallback by remember { mutableStateOf<((String?, String?) -> Unit)?>(null) }

  val filePickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      pendingFileCallback?.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
      pendingFileCallback = null
    }

  val youtubeAuthLauncher: ActivityResultLauncher<IntentSenderRequest> =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { activityResult ->
      val cb = pendingAuthCallback
      pendingAuthCallback = null
      if (cb == null) return@rememberLauncherForActivityResult
      try {
        val act = activity
        if (act == null) {
          cb(null, "Activity tidak tersedia")
          return@rememberLauncherForActivityResult
        }
        val authResult = Identity.getAuthorizationClient(act)
          .getAuthorizationResultFromIntent(activityResult.data)
        val token = authResult.accessToken
        if (!token.isNullOrBlank()) {
          cb(token, null)
        } else {
          cb(null, "Akses YouTube tidak diberikan.")
        }
      } catch (e: ApiException) {
        cb(null, "Izin YouTube dibatalkan atau gagal (${e.statusCode}).")
      } catch (e: Exception) {
        cb(null, e.localizedMessage ?: "Gagal memproses otorisasi YouTube.")
      }
    }

  BackHandler(enabled = canGoBack) {
    webViewRef?.goBack()
  }

  AndroidView(
    modifier = Modifier.fillMaxSize(),
    factory = { ctx ->
      WebView(ctx).apply {
        setBackgroundColor(AndroidColor.parseColor("#0D0D10"))
        settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          databaseEnabled = true
          allowFileAccess = true
          allowContentAccess = true
          mediaPlaybackRequiresUserGesture = false
          mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
          useWideViewPort = true
          loadWithOverviewMode = true
        }
        val bridge = activity?.let { act ->
          AndroidDownloadBridge(
            activity = act,
            getWebView = { webViewRef },
            launchYoutubeAuthConsent = { req, callback ->
              pendingAuthCallback = callback
              youtubeAuthLauncher.launch(req)
            },
          )
        }
        if (bridge != null) {
          addJavascriptInterface(bridge, "AndroidBridge")
        }
        setDownloadListener { url, _, contentDisposition, mimeType, _ ->
          if (url.startsWith("http://") || url.startsWith("https://")) {
            val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
            bridge?.downloadRemoteUrl(url, guessed, mimeType ?: "application/octet-stream")
          }
        }
        webViewClient =
          object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
              canGoBack = view?.canGoBack() == true
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
              return false
            }
          }
        webChromeClient =
          object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
              request?.grant(request.resources)
            }

            override fun onShowFileChooser(
              webView: WebView?,
              filePathCallback: ValueCallback<Array<Uri>>?,
              fileChooserParams: FileChooserParams?,
            ): Boolean {
              pendingFileCallback?.onReceiveValue(null)
              pendingFileCallback = filePathCallback
              val acceptTypes =
                fileChooserParams?.acceptTypes
                  ?.filter { it.isNotBlank() }
                  ?.map {
                    when {
                      it.startsWith(".") -> "*/*"
                      it.contains("/") -> it
                      else -> "*/*"
                    }
                  }
                  ?.distinct()
                  ?.toTypedArray()
                  ?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*")
              filePickerLauncher.launch(acceptTypes)
              return true
            }
          }
        loadUrl("file:///android_asset/index.html")
        webViewRef = this
      }
    },
  )
}
