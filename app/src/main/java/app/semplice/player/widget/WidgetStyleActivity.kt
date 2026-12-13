package app.semplice.player.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.semplice.player.R
import kotlinx.coroutines.launch

class WidgetStyleActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1)
        if (id < 0) return finish()
        val prefs = widgetPrefs(id)
        setContent {
            var layout by remember { mutableIntStateOf(prefs.getInt("layout",0)) }
            var art by remember { mutableStateOf(prefs.getBoolean("art",false)) }
            var tint by remember { mutableIntStateOf(prefs.getInt("tint",0)) }
            var radius by remember { mutableFloatStateOf(prefs.getInt("radius",25).toFloat()) }
            var alpha by remember { mutableFloatStateOf(prefs.getInt("alpha",90).toFloat()) }
            MaterialTheme(colors = darkColors(primary=Color(0xffeeccff),secondary=Color(0xffdebaff))) {
                Surface {
                    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(palette[tint]),Color(0xff181326))))
                        .systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
                        Text(stringResource(R.string.eps_widget),style=MaterialTheme.typography.h5)
                        Text(stringResource(R.string.eps_widget_layout),Modifier.padding(top=16.dp))
                        listOf(R.string.eps_widget_auto,R.string.eps_widget_1,R.string.eps_widget_2,R.string.eps_widget_3,
                            R.string.eps_widget_4,R.string.eps_widget_5).forEachIndexed { i,label ->
                            TextButton({layout=i}) {
                                RadioButton(layout==i,null)
                                Text(stringResource(label),Modifier.padding(start=12.dp))
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(stringResource(R.string.eps_widget_color),Modifier.weight(1f))
                            Switch(art,{art=it})
                        }
                        Text(stringResource(R.string.eps_widget_tint))
                        Row {
                            palette.forEachIndexed { i,color ->
                                IconButton({tint=i;art=false}) {
                                    Box(Modifier.size(34.dp).background(Color(color), CircleShape), contentAlignment=Alignment.Center) {
                                        if (i == tint && !art) Text("✓")
                                    }
                                }
                            }
                        }
                        Text(stringResource(R.string.eps_widget_radius)+"  "+radius.toInt())
                        Slider(radius,{radius=it},valueRange=0f..48f)
                        Text(stringResource(R.string.eps_widget_opacity)+"  "+alpha.toInt()+"%")
                        Slider(alpha,{alpha=it},valueRange=20f..100f)
                        Button({
                            prefs.edit().putInt("layout",layout).putInt("radius",radius.toInt()).putInt("alpha",alpha.toInt())
                                .putBoolean("art",art).putInt("tint",tint).apply()
                            lifecycleScope.launch { WidgetPlayback.reload(applicationContext); finish() }
                        },Modifier.fillMaxWidth(),shape=CircleShape) { Text(stringResource(R.string.save)) }
                    }
                }
            }
        }
    }
}
