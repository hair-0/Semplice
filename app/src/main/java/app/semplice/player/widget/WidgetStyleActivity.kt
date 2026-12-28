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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.semplice.player.R
import app.semplice.player.design.PillAction
import kotlinx.coroutines.launch

class WidgetStyleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1)
        if (id < 0) return finish()
        val prefs = widgetPrefs(id)
        setContent {
            var layout by rememberSaveable { mutableIntStateOf(prefs.getInt("layout",0).coerceIn(0,5)) }
            var art by rememberSaveable { mutableStateOf(prefs.getBoolean("art",false)) }
            var tint by rememberSaveable { mutableIntStateOf(prefs.getInt("tint",0).coerceIn(palette.indices)) }
            var radius by rememberSaveable { mutableFloatStateOf(prefs.getInt("radius",25).coerceIn(0,48).toFloat()) }
            var alpha by rememberSaveable { mutableFloatStateOf(prefs.getInt("alpha",90).coerceIn(20,100).toFloat()) }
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
                        val names = stringArrayResource(R.array.widget_colors)
                        Row {
                            palette.forEachIndexed { i,color ->
                                IconButton({tint=i;art=false}, Modifier.semantics {
                                    contentDescription = names[i]
                                    selected = i == tint && !art
                                }) {
                                    Box(Modifier.size(34.dp).background(Color(color), CircleShape), contentAlignment=Alignment.Center) {
                                        if (i == tint && !art) Text("✓")
                                    }
                                }
                            }
                        }
                        val corners = stringResource(R.string.eps_widget_radius)
                        val opacity = stringResource(R.string.eps_widget_opacity)
                        Text("$corners  ${radius.toInt()}")
                        Slider(radius, { radius = it }, Modifier.semantics { contentDescription = corners }, valueRange = 0f..48f)
                        Text("$opacity  ${alpha.toInt()}%")
                        Slider(alpha, { alpha = it }, Modifier.semantics { contentDescription = opacity }, valueRange = 20f..100f)
                        PillAction({
                            prefs.edit().putInt("layout",layout).putInt("radius",radius.toInt()).putInt("alpha",alpha.toInt())
                                .putBoolean("art",art).putInt("tint",tint).apply()
                            WidgetPlayback.layoutChanged()
                            lifecycleScope.launch {
                                try { WidgetPlayback.reload(applicationContext) }
                                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (_: Exception) { /* The launcher may already have removed this widget. */ }
                                finally { finish() }
                            }
                        }, Modifier.fillMaxWidth(), primary = true) { Text(stringResource(R.string.save)) }
                    }
                }
            }
        }
    }
}
