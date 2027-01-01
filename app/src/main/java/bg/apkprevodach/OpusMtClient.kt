package bg.apkprevodach

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Text-only OPUS-MT client. APK binaries must never be passed to this class.
 * The Android extraction/rebuild layer supplies and consumes the strings.
 */
class OpusMtClient(
    private val workerUrl: String,
    private val appApiKey: String
) {
    private val supportedTargets = setOf("bg", "en", "el", "ru", "uk", "vi", "zh", "it", "es")

    fun translateRussianTexts(texts: List<String>, targetLanguage: String): List<String> {
        require(targetLanguage in supportedTargets) { "Неподдържан целеви език." }
        if (texts.isEmpty()) return emptyList()

        // Use the shared Russian -> English stage, then English -> requested language.
        val english = translateBatches(texts, "ru", "en")
        if (targetLanguage == "en") return english
        return translateBatches(english, "en", targetLanguage)
    }

    private fun translateBatches(texts: List<String>, source: String, target: String): List<String> {
        val result = ArrayList<String>(texts.size)
        texts.chunked(32).forEach { batch ->
            val payload = JSONObject()
                .put("source_language", source)
                .put("target_language", target)
                .put("texts", JSONArray(batch))
                .toString()
            val response = postWithRetry("/api/opus/translate", payload)
            val json = JSONObject(response)
            val translations = json.optJSONArray("translations")
                ?: error("OPUS-MT не върна списък с преводи.")
            require(translations.length() == batch.size) { "OPUS-MT върна непълен пакет." }
            for (i in 0 until translations.length()) {
                val value = translations.optString(i)
                require(value.isNotBlank()) { "OPUS-MT върна празен превод в пакет." }
                result.add(value)
            }
        }
        return result
    }

    private fun postWithRetry(path: String, body: String): String {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val connection = (URL(workerUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 30_000
                    readTimeout = 180_000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $appApiKey")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code in 200..299) return response
                    throw IllegalStateException("OPUS API HTTP $code: $response")
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) Thread.sleep(1_000L shl attempt)
            }
        }
        throw IllegalStateException("Неуспешна връзка с OPUS-MT след 3 опита.", lastError)
    }
}
