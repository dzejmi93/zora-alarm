package rs.zora.alarm

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Calendar

/** Ekran koji se pojavi preko zaključanog ekrana dok alarm zvoni. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val id = intent.getIntExtra(Scheduler.EXTRA_ID, 0)
        val a = if (id == Scheduler.TIMER_ID) null else Store.get(this, id) ?: AlarmService.current
        val label = if (id == Scheduler.TIMER_ID) "Tajmer je završen" else a?.label?.ifBlank { "Alarm" } ?: "Alarm"
        val canSnooze = !intent.getBooleanExtra(AlarmService.EXTRA_TEST, false) && id != Scheduler.TIMER_ID && a?.snooze != false
        AlarmService.onStopped = { runOnUiThread { finish() } }

        setContent {
            ZoraTheme {
                RingUi(label, a?.stationName, canSnooze,
                    onSnooze = { send(AlarmService.ACTION_SNOOZE) },
                    onStop = { send(AlarmService.ACTION_STOP) })
            }
        }
    }

    private fun send(action: String) {
        try { startService(Intent(this, AlarmService::class.java).setAction(action)) } catch (e: Exception) { }
        finish()
    }

    override fun onDestroy() {
        AlarmService.onStopped = null
        super.onDestroy()
    }
}

@Composable
private fun RingUi(label: String, station: String?, canSnooze: Boolean, onSnooze: () -> Unit, onStop: () -> Unit) {
    BackHandler { }
    var now by remember { mutableStateOf(Calendar.getInstance()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); now = Calendar.getInstance() } }
    val tr = rememberInfiniteTransition(label = "pulse")
    val sc by tr.animateFloat(1f, 1.12f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "sc")
    val status by AlarmService.status.collectAsState()

    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0A0B0D), Color(0xFF16304D))))
            .systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 48.dp)) {
            Text(
                String.format("%02d:%02d", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE)),
                fontSize = 92.sp, fontWeight = FontWeight.Thin, color = Color.White,
            )
            Text(label, fontSize = 20.sp, fontWeight = FontWeight.Light, color = Color.White)
            if (station != null) Text("Radio: $station", fontSize = 14.sp, color = ZIce)
            if (status.isNotBlank()) Text(status, fontSize = 13.sp, color = Color(0xCCFFFFFF), modifier = Modifier.padding(top = 6.dp))
        }
        Box(
            Modifier.size(120.dp).scale(sc).clip(CircleShape).background(Color(0x33FFFFFF)),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(56.dp).clip(CircleShape).background(Color(0x55FFFFFF))) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (canSnooze) {
                OutlinedButton(
                    onClick = onSnooze, modifier = Modifier.fillMaxWidth().height(60.dp),
                    shape = RoundedCornerShape(30.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                ) { Text("Odloži ${Scheduler.SNOOZE_MIN} min", fontSize = 18.sp, fontWeight = FontWeight.Light) }
            }
            Button(
                onClick = onStop, modifier = Modifier.fillMaxWidth().height(60.dp),
                shape = RoundedCornerShape(30.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ZInk, contentColor = Color(0xFF0A0B0D)),
            ) { Text("Isključi", fontSize = 18.sp, fontWeight = FontWeight.Medium) }
        }
    }
}
