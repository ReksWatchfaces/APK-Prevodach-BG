package bg.apkprevodach
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
 private lateinit var status: TextView
 private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
  if (uri != null) status.text = "Избран файл: ${uri.lastPathSegment}\nИзборът работи; анализът и преводът са предстоящи функции."
 }
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val box = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_HORIZONTAL; setPadding(32,48,32,24) }
  box.addView(TextView(this).apply { text="🇧🇬 APK Преводач BG"; textSize=26f })
  box.addView(TextView(this).apply { text="Онлайн + офлайн • XML • Smali • Emoji"; textSize=16f; setPadding(0,18,0,22) })
  box.addView(Button(this).apply { text="Избери APK файл"; setOnClickListener { picker.launch(arrayOf("application/vnd.android.package-archive","*/*")) } })
  box.addView(Button(this).apply { text="Автор"; setOnClickListener { startActivity(Intent(this@MainActivity,AboutActivity::class.java)) } })
  box.addView(TextView(this).apply { text="Офлайн: локален речник и ръчни корекции.\nОнлайн: преводач след настройка и съгласие.\nЕмоджитата се запазват."; textSize=16f; setPadding(0,20,0,20) })
  status=TextView(this).apply { text="Няма избран файл." }; box.addView(status); setContentView(box)
 }
}
