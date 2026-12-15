package com.shuttle.btcontrol

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

val BG = Color(0xFF0E131A); val CARD = Color(0xFF18202B); val BLUE = Color(0xFF3B82F6)
val GREEN = Color(0xFF2E7D32); val AMBER = Color(0xFF8A6A10); val RED = Color(0xFFC62828)
val GREY = Color(0xFF2A3340); val DIM = Color(0xFF8B96A5)

class MainActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val ble = Ble(applicationContext)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { App(ble) } }
    }
}

@Composable
fun Btn(t: String, c: Color, m: Modifier = Modifier, en: Boolean = true, onClick: () -> Unit) =
    Button(onClick = onClick, modifier = m.height(52.dp), enabled = en, shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c, contentColor = Color.White, disabledContainerColor = GREY, disabledContentColor = DIM)) {
        Text(t, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
    }

@Composable
fun Card2(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(CARD, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** 누르는 동안만 250ms마다 ON 재전송, 떼면 OFF. 최대 30초 */
@Composable
fun Jog(label: String, dev: Dev, en: Boolean, plc: Plc, scope: CoroutineScope, onJog: (Int) -> Unit, modifier: Modifier) {
    var down by remember { mutableStateOf(false) }
    Box(modifier.height(64.dp)
        .background(if (!en) GREY else if (down) BLUE else Color(0xFF263241), RoundedCornerShape(10.dp))
        .pointerInput(en) {
            detectTapGestures(onPress = {
                if (!en) return@detectTapGestures
                down = true; onJog(1)
                val job = scope.launch {
                    try { withTimeoutOrNull(30_000) { while (true) { plc.writeBit(dev, true); delay(250) } } }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { }
                }
                tryAwaitRelease()
                job.cancel(); down = false
                scope.launch { try { plc.writeBit(dev, false) } catch (e: Exception) { } finally { onJog(-1) } }
            })
        }, contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
    }
}

fun hexBytes(s: String): ByteArray =
    s.split(Regex("[\\s,]+")).filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()

@Composable
fun App(ble: Ble) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val plc = remember { Plc(ble) }
    val prefs = remember { ctx.getSharedPreferences("p", 0) }
    val connected by ble.connected.collectAsState()
    val state by ble.state.collectAsState()
    val found by ble.found.collectAsState()
    val log by ble.log.collectAsState()
    var showScan by remember { mutableStateOf(false) }
    var station by remember { mutableStateOf(prefs.getInt("st", 0).toString()) }
    var jog by remember { mutableIntStateOf(0) }
    var v by remember { mutableStateOf(mapOf<String, Int>()) }
    var sensors by remember { mutableStateOf(List(8) { false }) }
    var pollErr by remember { mutableStateOf("") }
    var tx by remember { mutableStateOf("") }
    var pendingAct by remember { mutableStateOf<(() -> Unit)?>(null) }
    Cfg.station = station.toIntOrNull()?.coerceIn(0, 31) ?: 0

    val perms = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) { pendingAct?.invoke() }
        pendingAct = null
    }
    fun ensure(a: () -> Unit) {
        if (perms.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) a()
        else { pendingAct = a; launcher.launch(perms) }
    }
    fun cmd(d: Dev, pulse: Boolean = true) = scope.launch {
        try { plc.writeBit(d, true); if (pulse) { delay(300); plc.writeBit(d, false) } } catch (e: Exception) { }
    }

    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        var fails = 0
        while (true) {
            if (jog > 0) { delay(100); continue }
            try {
                val m = mutableMapOf<String, Int>()
                m["run"] = plc.readWords(Addr.RUN, 1)[0]
                m["mode"] = plc.readWords(Addr.MODE, 1)[0]
                m["floor"] = plc.readWords(Addr.FLOOR, 1)[0]
                m["il"] = plc.readWords(Addr.INTERLOCK, 1)[0]
                m["err"] = plc.readWords(Addr.ERROR, 1)[0]
                m["bat"] = plc.readWords(Addr.BATTERY, 1)[0]
                m["chg"] = plc.readWords(Addr.CHARGE, 1)[0]
                sensors = plc.readBits(Addr.SENSOR, 8)
                v = m; fails = 0; pollErr = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (++fails >= 3) pollErr = "PLC 통신 이상: ${e.message}" }
            delay(300)
        }
    }

    if (showScan) AlertDialog(
        onDismissRequest = { showScan = false },
        confirmButton = { TextButton(onClick = { showScan = false }) { Text("닫기") } },
        title = { Text("장치 선택") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (found.isEmpty()) Text("검색 중... (8초)", color = DIM)
                found.forEach { f ->
                    Text("${f.name}\n${f.addr}", Modifier.fillMaxWidth().clickable {
                        showScan = false; prefs.edit().putString("addr", f.addr).apply(); ble.connect(f.addr)
                    }.padding(vertical = 10.dp))
                }
            }
        })

    Column(Modifier.fillMaxSize().background(BG).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("셔틀 BT 제어", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(state, color = if (connected) Color(0xFF4CAF50) else DIM, fontSize = 14.sp)
        if (pollErr.isNotEmpty()) Text(pollErr, color = Color(0xFFFF6B6B), fontSize = 13.sp)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("장치 검색", BLUE, Modifier.weight(1f)) { ensure { ble.scan(); showScan = true } }
            Btn("다시 연결", GREY, Modifier.weight(1f)) {
                prefs.getString("addr", null)?.let { a -> ensure { ble.connect(a) } } ?: run { ensure { ble.scan(); showScan = true } }
            }
            Btn("연결 해제", GREY, Modifier.weight(1f)) { ble.disconnect() }
        }

        Card2 {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("수동", BLUE, Modifier.weight(1f), connected) { cmd(Addr.MANUAL) }
                Btn("자동", GREY, Modifier.weight(1f), connected) { cmd(Addr.AUTO) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("AUTO START", GREEN, Modifier.weight(1f), connected) { cmd(Addr.START) }
                Btn("알람 리셋", AMBER, Modifier.weight(1f), connected) { cmd(Addr.RESET) }
            }
            Btn("비상정지", RED, Modifier.fillMaxWidth().height(64.dp), connected) { cmd(Addr.ESTOP) }
            Text("비상정지는 보조 수단입니다. 현장 비상정지 버튼을 대신하지 않습니다.", color = DIM, fontSize = 12.sp)
        }

        val run = v["run"]; val il = v["il"] ?: 0; val err = v["err"]
        Card2 {
            Text("운전상태", color = DIM, fontSize = 13.sp)
            Text(when (run) { null -> "-"; 0 -> "STOP"; 1 -> "RUN"; 2 -> "ALARM"; else -> "코드 $run" },
                color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text("${if (v["mode"] == 1) "자동" else "수동"} 모드 · ${v["floor"] ?: "-"} 층", color = Color.White)
            if (il != 0) Box(Modifier.fillMaxWidth().background(Color(0xFFEF5350), RoundedCornerShape(8.dp)).padding(10.dp)) {
                Text("인터록 코드 $il", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
        Card2 {
            Text("에러코드", color = DIM, fontSize = 13.sp)
            Text(if (err == null) "-" else "$err · ${if (err == 0) "정상" else "이상"}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).background(CARD, RoundedCornerShape(14.dp)).padding(14.dp)) {
                Text("배터리 전압", color = DIM, fontSize = 13.sp)
                Text(v["bat"]?.let { "%.2f V".format(it / 100.0) } ?: "-", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).background(CARD, RoundedCornerShape(14.dp)).padding(14.dp)) {
                Text("충전 상태", color = DIM, fontSize = 13.sp)
                Text(when (v["chg"]) { null -> "-"; 0 -> "대기"; 1 -> "충전중"; else -> "코드 ${v["chg"]}" }, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        Card2 {
            Text("승강 센서", color = DIM, fontSize = 13.sp)
            Addr.SENSOR_NAMES.forEachIndexed { i, n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(if (sensors[i]) Color(0xFF4CAF50) else GREY, CircleShape))
                    Text("  $n", color = Color.White, modifier = Modifier.weight(1f))
                    Text(if (sensors[i]) "감지" else "없음", color = DIM)
                }
            }
        }

        Text("수동 조작", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Card2 {
            Text("누르는 동안만 움직입니다. 셔틀이 보이는 곳에서만 사용하세요. 최대 30초 후 자동 해제됩니다.",
                color = Color(0xFFE0A030), fontSize = 12.sp)
            Addr.JOGS.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (l, d) -> Jog(l, d, connected, plc, scope, { jog += it }, Modifier.weight(1f)) }
                }
            }
        }

        Text("설정", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Card2 {
            OutlinedTextField(station, { s -> station = s.filter { it.isDigit() }.take(2); prefs.edit().putInt("st", Cfg.station).apply() },
                label = { Text("PLC 국번 (0~31)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }

        Text("통신 로그 / 직접 전송", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Card2 {
            OutlinedTextField(tx, { tx = it }, label = { Text("HEX 바이트 (예: 05 46 39 ...)") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("전송", GREY, Modifier.weight(1f), connected) { scope.launch { try { ble.request(hexBytes(tx)) } catch (e: Exception) { ble.addLog("오류: ${e.message}") } } }
                Btn("D100 읽기", GREY, Modifier.weight(1f), connected) { scope.launch { try { plc.readWords(Addr.RUN, 1, true) } catch (e: Exception) { ble.addLog("오류: ${e.message}") } } }
            }
            Text(log.takeLast(30).joinToString("\n"), color = DIM, fontSize = 11.sp)
        }
    }
}
