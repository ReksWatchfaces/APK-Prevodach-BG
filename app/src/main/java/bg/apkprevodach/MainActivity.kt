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
    private lateinit var translateButton: Button
    private lateinit var languageSpinner: Spinner

    private val apkPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedApk = uri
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
            text = "Избери APK файл"
            setOnClickListener { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*")) }
        }, matchWidth())
        status = TextView(this).apply {
            text = "Няма избран файл."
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
        translateButton = Button(this).apply {
            text = "Преведи APK"
            setOnClickListener { startTranslation() }
        }
        root.addView(translateButton, matchWidth())
        root.addView(TextView(this).apply {
            text = "Езици: Български, English, Гръцки, Руски, Украински, Виетнамски, Китайски, Италиански и Испански.\n\nAPK се изпраща към частния Worker и се пази временно в Cloudflare KV (без R2). Резултатът се изтегля директно в телефона. Максимален размер за този вариант: около 18 MB."
            textSize = 13f; setPadding(0, 20, 0, 16)
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "Автор: Георги Захариев 🇧🇬"
            gravity = Gravity.CENTER; textSize = 13f
        }, matchWidth())
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun startTranslation() {
        val uri = selectedApk
        val key = apiKey.text.toString().trim()
        if (uri == null) { Toast.makeText(this, "Първо избери APK файл.", Toast.LENGTH_SHORT).show(); return }
        if (key.isBlank()) { Toast.makeText(this, "Въведи частния API ключ.", Toast.LENGTH_SHORT).show(); return }
        getSharedPreferences("private_settings", MODE_PRIVATE).edit().putString("app_api_key", key).apply()
        val lang = languages[languageSpinner.selectedItemPosition].second
        translateButton.isEnabled = false
        status.text = "Подготовка и качване на APK..."
        executor.execute {
            try {
                val input = contentResolver.openInputStream(uri) ?: error("Файлът не може да бъде отворен.")
                val bytes = input.use { stream ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) { val n = stream.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                    out.toByteArray()
                }
                require(bytes.size <= 18 * 1024 * 1024) { "Файлът е по-голям от 18 MB." }
                require(bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) { "Избраният файл не е валиден APK." }
                val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                val filename = uri.lastPathSegment?.substringAfterLast('/') ?: "input.apk"
                val body = JSONObject().put("target_language", lang).put("filename", filename).put("apk_base64", encoded).toString()
                val jobResponse = request("POST", "/api/jobs", key, body)
                val jobId = JSONObject(jobResponse).getString("job_id")
                runOnUiThread { status.text = "Качено. Преводът започна..."; }
                var completed = false
                for (i in 0 until 540) {
                    Thread.sleep(10000)
                    val state = JSONObject(request("GET", "/api/jobs/$jobId", key))
                    val phase = state.optString("status", "running")
                    runOnUiThread { status.text = when (phase) {
                        "queued" -> "Заявката е на опашка..."
                        "running" -> "Превеждане и сглобяване... Проверка ${i + 1}/540"
                        "completed" -> "Преводът е готов. Изтегляне..."
                        "failed" -> "Обработката е неуспешна: ${state.optString("error", "Провери GitHub Actions.")}"
                        else -> "Статус: $phase"
                    } }
                    if (phase == "failed") error(state.optString("error", "Обработката е неуспешна."))
                    if (phase == "completed") { completed = true; break }
                }
                if (!completed) error("Изтече времето за изчакване. Провери GitHub Actions.")
                val result = JSONObject(request("GET", "/api/jobs/$jobId/download", key))
                val output = android.util.Base64.decode(result.getString("apk_base64"), android.util.Base64.DEFAULT)
                pendingResult = output
                runOnUiThread { savePicker.launch(result.optString("filename", "translated.apk")) }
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
