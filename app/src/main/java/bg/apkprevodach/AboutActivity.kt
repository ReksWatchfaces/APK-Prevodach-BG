package bg.apkprevodach
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
class AboutActivity : AppCompatActivity() {
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val v=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(28,36,28,36) }
  v.addView(TextView(this).apply { text="Автор"; textSize=24f })
  v.addView(TextView(this).apply { text="Георги Захариев"; textSize=28f; setPadding(0,20,0,12) })
  v.addView(TextView(this).apply { text="🇧🇬 България 🇧🇬"; textSize=23f })
  setContentView(v)
 }
}
