package bg.apkprevodach

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val workerUrl = "https://apk-prevodach-bg.reks1976bulgaria.workers.dev"
    private val executor = Executors.newSingleThreadExecutor()
    private val languages = listOf(
        "Български" to "bg", "English" to "en", "Гръцки" to "el",
        "Руски" to "ru", "Украински" to "uk", "Виетнамски" to "vi",
        "Китайски (опростен)" to "zh", "Италиански" to "it", "Испански" to "es"
    )
    private var selectedApk: Uri? = null
    private var pendingResult: ByteArray? = null
    private lateinit var status: TextView
    private lateinit var apiKey: EditText
    private lateinit var sourceUrl: EditText
    private lateinit var translateButton: Button
    private lateinit var languageSpinner: Spinner

    private val apkPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedApk = uri
            sourceUrl.setText("")
            status.text = "Избран файл: ${uri.lastPathSegment ?: "APK"}"
        }
    }

    private val savePicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        val bytes = pendingResult
        if (uri != null && bytes != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                status.text = "Готово! Преведеният APK е записан."
                Toast.makeText(this, "APK файлът е записан успешно.", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                status.text = "Грешка при запис: ${e.message}"
            } finally { pendingResult = null }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("private_settings", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 28, 24, 24)
        }
        root.addView(TextView(this).apply {
            text = "🇧🇬 APK Преводач BG"
            textSize = 26f; gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "Избери целевия език:"
            textSize = 16f; setPadding(0, 24, 0, 8)
        })
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languages.map { it.first })
        }
        root.addView(languageSpinner, matchWidth())
        root.addView(Button(this).apply {
            text = "Избери APK файл от телефона"
            setOnClickListener { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*")) }
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "Или постави директен линк към APK от GitHub Releases:"
            textSize = 14f; setPadding(0, 16, 0, 6)
        }, matchWidth())
        sourceUrl = EditText(this).apply {
            hint = "https://github.com/.../releases/download/.../*.apk"
            inputType = 17
            setSingleLine(true)
            setPadding(12, 8, 12, 8)
        }
        root.addView(sourceUrl, matchWidth())
        status = TextView(this).apply {
            text = "Няма избран APK. Можеш да избереш файл или да поставиш GitHub линк."
            textSize = 14f; setPadding(0, 12, 0, 12)
        }
        root.addView(status, matchWidth())
        root.addView(TextView(this).apply {
            text = "Частен API ключ (APP_API_KEY):"
            textSize = 14f
        }, matchWidth())
        apiKey = EditText(this).apply {
            hint = "Въведи ключа от настройките на Worker"
            inputType = 129
            setSingleLine(true)
            setText(prefs.getString("app_api_key", ""))
        }
        root.addView(apiKey, matchWidth())
        root.addView(Button(this).apply {
            text = "Провери API ключа"
            setOnClickListener { checkApiKey() }
        }, matchWidth())
        root.addView(Button(this).apply {
            text = "Тест на OPUS-MT връзката"
            setOnClickListener { testOpusConnection() }
        }, matchWidth())
        translateButton = Button(this).apply {
            text = "Преведи APK"
            setOnClickListener { startTranslation() }
        }
        root.addView(translateButton, matchWidth())
        root.addView(TextView(this).apply {
            text = "Големите APK файлове се изтеглят директно от GitHub Releases в GitHub Actions — не е нужно да ги качваш от телефона. Резултатът се връща на части през частния Cloudflare KV. Запазена е и възможността за локален APK файл до около 18 MB. Иконата на преведеното приложение получава малко българско знаме, без да се заменя оригиналният дизайн."
            textSize = 13f; setPadding(0, 20, 0, 16)
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "Автор: APK Преводач BG 🇧🇬"
            gravity = Gravity.CENTER; textSize = 13f
        }, matchWidth())
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun checkApiKey() {
        val key = apiKey.text.toString().trim()
        if (key.isBlank() || key == "APP_API_KEY") {
            status.text = "Въведи реалната стойност на APP_API_KEY от Cloudflare, не името на настройката."
            return
        }
        status.text = "Проверка на ключа..."
        executor.execute {
            try {
                val result = JSONObject(request("GET", "/api/auth/check", key))
                runOnUiThread { status.text = if (result.optBoolean("authenticated")) "Връзката с Cloudflare е удостоверена успешно." else "Ключът не е потвърден." }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Проверката е неуспешна: ${e.message ?: "грешка"}" }
            }
        }
    }

    private fun testOpusConnection() {
        val key = apiKey.text.toString().trim()
        if (key.isBlank()) {
            status.text = "Въведи APP_API_KEY преди теста."
            return
        }
        val target = languages[languageSpinner.selectedItemPosition].second
        if (target == "ru") {
            status.text = "Избери различен целеви език за теста."
            return
        }
        getSharedPreferences("private_settings", MODE_PRIVATE).edit().putString("app_api_key", key).apply()
        status.text = "Тестване на OPUS-MT (руски → английски → избран език)..."
        executor.execute {
            try {
                val translated = OpusMtClient(workerUrl, key)
                    .translateRussianTexts(listOf("Привет", "Ещё"), target)
                runOnUiThread {
                    status.text = "OPUS-MT работи успешно. Пример: „Привет“ → „${translated[0]}“; „Ещё“ → „${translated[1]}“."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "OPUS-MT не е достъпен: ${e.message ?: "неизвестна грешка"}. Провери HF_TOKEN и Worker настройките."
                }
            }
        }
    }

    private fun startTranslation() {
        val uri = selectedApk
        val releaseUrl = sourceUrl.text.toString().trim()
        val key = apiKey.text.toString().trim()
        if (releaseUrl.isBlank() && uri == null) { Toast.makeText(this, "Избери APK файл или постави GitHub Release линк.", Toast.LENGTH_SHORT).show(); return }
        if (releaseUrl.isNotBlank() && !releaseUrl.matches(Regex("https://github\\.com/[^/]+/[^/]+/releases/download/[^/]+/[^/]+\\.apk", RegexOption.IGNORE_CASE))) {
            Toast.makeText(this, "Постави директен HTTPS линк към APK от GitHub Releases.", Toast.LENGTH_LONG).show(); return
        }
        if (key.isBlank()) { Toast.makeText(this, "Въведи частния API ключ.", Toast.LENGTH_SHORT).show(); return }
        getSharedPreferences("private_settings", MODE_PRIVATE).edit().putString("app_api_key", key).apply()
        val lang = languages[languageSpinner.selectedItemPosition].second
        translateButton.isEnabled = false
        status.text = if (releaseUrl.isNotBlank()) "Изпращане на GitHub Release линка..." else "Подготовка и качване на APK..."
        executor.execute {
            try {
                val body: String
                if (releaseUrl.isNotBlank()) {
                    val filename = releaseUrl.substringAfterLast('/').ifBlank { "input.apk" }
                    body = JSONObject().put("target_language", lang).put("filename", filename).put("source_url", releaseUrl).toString()
                } else {
                    val input = contentResolver.openInputStream(uri!!) ?: error("Файлът не може да бъде отворен.")
                    val bytes = input.use { stream ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) { val n = stream.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                        out.toByteArray()
                    }
                    require(bytes.size <= 18 * 1024 * 1024) { "Файлът е по-голям от 18 MB. Използвай GitHub Release линк." }
                    require(bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) { "Избраният файл не е валиден APK." }
                    val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    val filename = uri.lastPathSegment?.substringAfterLast('/') ?: "input.apk"
                    body = JSONObject().put("target_language", lang).put("filename", filename).put("apk_base64", encoded).toString()
                }
                val jobResponse = request("POST", "/api/jobs", key, body)
                val jobId = JSONObject(jobResponse).getString("job_id")
                runOnUiThread { status.text = "Заявката е приета. Обработката започва..." }
                var completed = false
                var finalState = JSONObject()
                for (i in 0 until 720) {
                    Thread.sleep(10000)
                    val state = JSONObject(request("GET", "/api/jobs/$jobId", key))
                    finalState = state
                    val phase = state.optString("status", "running")
                    runOnUiThread { status.text = when (phase) {
                        "queued" -> "Заявката е на опашка..."
                        "running" -> "Превеждане, добавяне на знамето и сглобяване... Проверка ${i + 1}/720"
                        "completed" -> "Преводът е готов. Изтегляне на частите..."
                        "failed" -> "Обработката е неуспешна: ${state.optString("error", "Провери GitHub Actions.")}"
                        else -> "Статус: $phase"
                    } }
                    if (phase == "failed") error(state.optString("error", "Обработката е неуспешна."))
                    if (phase == "completed") { completed = true; break }
                }
                if (!completed) error("Изтече времето за изчакване. Провери GitHub Actions.")
                val output = ByteArrayOutputStream()
                val chunks = finalState.optInt("output_chunks", 0)
                if (chunks > 0) {
                    for (index in 0 until chunks) {
                        val part = JSONObject(request("GET", "/api/jobs/$jobId/download/$index", key))
                        val bytes = android.util.Base64.decode(part.getString("chunk_base64"), android.util.Base64.DEFAULT)
                        output.write(bytes)
                        val done = index + 1
                        runOnUiThread { status.text = "Изтегляне на резултата: $done/$chunks части" }
                    }
                } else {
                    val result = JSONObject(request("GET", "/api/jobs/$jobId/download", key))
                    output.write(android.util.Base64.decode(result.getString("apk_base64"), android.util.Base64.DEFAULT))
                }
                pendingResult = output.toByteArray()
                val outputName = finalState.optString("output_filename", "MeeTube-BG.apk")
                runOnUiThread { savePicker.launch(outputName) }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Грешка: ${e.message ?: "Неуспешна заявка"}" }
            } finally {
                runOnUiThread { translateButton.isEnabled = true }
            }
        }
    }

    private fun request(method: String, path: String, key: String, body: String? = null): String {
        val connection = (URL(workerUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 30000
            readTimeout = 180000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val message = try { JSONObject(response).optString("message", JSONObject(response).optString("error", "HTTP $code")) } catch (_: Exception) { "HTTP $code" }
                error(message)
            }
            return response
        } finally { connection.disconnect() }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
