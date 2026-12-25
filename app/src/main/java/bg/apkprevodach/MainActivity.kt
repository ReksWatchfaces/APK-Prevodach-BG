package bg.apkprevodach

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var targetLanguage: Spinner

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            status.text = "Избран APK файл: ${uri.lastPathSegment ?: "APK"}"
            status.tag = uri
            contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 36, 28, 24)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        box.addView(TextView(this).apply {
            text = "🇧🇬 APK Преводач BG"
            textSize = 26f
            gravity = Gravity.CENTER
        })

        box.addView(TextView(this).apply {
            text = "Избери език, на който да бъде преведено приложението:"
            textSize = 16f
            setPadding(0, 24, 0, 8)
        })

        targetLanguage = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Български", "English", "Гръцки", "Руски", "Украински", "Виетнамски", "Китайски", "Италиански", "Испански")
            )
        }
        box.addView(targetLanguage)

        box.addView(Button(this).apply {
            text = "Избери APK файл"
            setOnClickListener {
                picker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
            }
        })

        status = TextView(this).apply {
            text = "Няма избран файл."
            textSize = 14f
            setPadding(0, 12, 0, 12)
        }
        box.addView(status)

        box.addView(Button(this).apply {
            text = "Преведи APK"
            setOnClickListener {
                val uri = status.tag as? android.net.Uri
                if (uri == null) {
                    Toast.makeText(this@MainActivity, "Първо избери APK файл.", Toast.LENGTH_SHORT).show()
                } else {
                    val language = listOf("Български", "English", "Гръцки", "Руски", "Украински", "Виетнамски", "Китайски", "Италиански", "Испански")[targetLanguage.selectedItemPosition]
                    Toast.makeText(
                        this@MainActivity,
                        "Избран език: $language. Двигателят за декодиране, превод и повторно сглобяване още се разработва.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        })

        box.addView(TextView(this).apply {
            text = "Поддържани цели: Български и English.\nЕмоджитата и форматните маркери трябва да се запазват при превода.\nРеалното декодиране, машинният превод и повторното сглобяване предстоят."
            textSize = 14f
            setPadding(0, 22, 0, 22)
        })

        box.addView(TextView(this).apply {
            text = "Автор: Георги Захариев 🇧🇬 България 🇧🇬"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 8)
        })

        setContentView(box)
    }
}
