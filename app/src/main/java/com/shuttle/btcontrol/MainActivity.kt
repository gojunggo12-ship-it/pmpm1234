package com.shuttle.btcontrol

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

val BLUE_LIGHT = Color(0xFF4C8DFF)
val BLUE_BRAND = Color(0xFF1F5BD1)
val BLUE_DARK = Color(0xFF14306B)
val DIM = Color(0xFF9FB3D9)
val LAMP_ON = Color(0xFF22D35F)
val YELLOW = Color(0xFFFFD60A)
val REDC = Color(0xFFE5262B)

// 잠금 해제 스위치: 인터록 확인과 주소 확정이 끝난 뒤에 true로 변경
val LIVE = false

object Dv {
    val UP_OK = Dev("X", 3)            // 상승 확인
    val DN_OK = Dev("X", 4)            // 하강 확인
    // 아래는 주소 확정 전 (null = 미정). 주소가 정해지기 전에는 LIVE를 true로 하지 말 것
    val UP: Dev? = Dev("M", 7900)      // 시험용 앱 전용 비트 (래더에서 안 쓰는 번호인지 확인 필요)
    val DN: Dev? = Dev("M", 7901)
    val SPEED_UP: Dev? = null
    val SPEED_DN: Dev? = null
    val FWD: Dev? = null
    val REV: Dev? = null
}

class MainActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val ble = Ble(applicationContext)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { App(ble) } }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(
        modifier.background(Color(0x59102A66), RoundedCornerShape(18.dp))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)).padding(12.dp),
        content = content
    )

@Composable
fun SmallBtn(t: String, c: Color, m: Modifier, onClick: () -> Unit) =
    Button(
        onClick = onClick, modifier = m.height(42.dp), shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c, contentColor = Color.White)
    ) { Text(t, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }

@Composable
fun StatusLine(text: String, dot: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Color.White, fontSize = 13.sp, maxLines = 2)
    }
}

@Composable
fun Lamp(label: String, on: Boolean, live: Boolean = true) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Color.White.copy(alpha = if (live) 1f else 0.5f), fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
        Canvas(Modifier.size(52.dp)) {
            val c = center
            val r = size.minDimension / 2
            val body = r * 0.62f
            if (on) drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xAA39FF7A), Color.Transparent), c, r),
                radius = r, center = c
            )
            drawCircle(
                brush = if (on) Brush.radialGradient(
                    listOf(Color(0xFFB6FFCF), Color(0xFF1FCB57)), c - Offset(body * 0.25f, body * 0.25f), body * 1.4f
                ) else SolidColor(Color(0xFF1B2A44)),
                radius = body, center = c
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.35f), radius = body, center = c,
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
fun RoundBtn(text: String, c: Color, textColor: Color, enabled: Boolean) {
    Box(
        Modifier.size(68.dp).clip(CircleShape).background(c.copy(alpha = if (enabled) 1f else 0.4f))
            .border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = textColor.copy(alpha = if (enabled) 1f else 0.7f), fontSize = 12.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun Selector(sel: Int, onToggle: () -> Unit) {
    val rot by animateFloatAsState(
        targetValue = if (sel == 0) -45f else 45f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 200f), label = "sel"
    )
    Box(
        Modifier.size(112.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFF2A2F3A), Color(0xFF05070B))))
            .border(2.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            .clickable { onToggle() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(72.dp).rotate(rot)) {
            val w = size.width
            val h = size.height
            val p = Path().apply {
                moveTo(w * 0.5f, h * 0.02f)
                lineTo(w * 0.88f, h * 0.42f)
                lineTo(w * 0.62f, h * 0.42f)
                lineTo(w * 0.62f, h * 0.98f)
                lineTo(w * 0.38f, h * 0.98f)
                lineTo(w * 0.38f, h * 0.42f)
                lineTo(w * 0.12f, h * 0.42f)
                close()
            }
            drawPath(p, Brush.verticalGradient(listOf(Color(0xFF6CB2FF), Color(0xFF2F6FD0))))
            drawPath(p, Color.White.copy(alpha = 0.5f), style = Stroke(2.dp.toPx()))
        }
    }
}

/** 삼각형 방향 버튼. 누르는 동안만 250ms마다 ON 재전송, 떼면 OFF. 최대 30초. 잠금이면 반응 없음 */
@Composable
fun TriBtn(
    label: String, up: Boolean, dev: Dev?, en: Boolean, plc: Plc,
    scope: CoroutineScope, onJog: (Int) -> Unit, modifier: Modifier
) {
    val active = en && dev != null
    var down by remember { mutableStateOf(false) }
    Box(
        modifier.height(92.dp).clip(RoundedCornerShape(16.dp))
            .background(if (!active) Color(0x40000000) else if (down) Color(0xFF3B82F6) else Color(0xCC14306B))
            .border(1.dp, Color.White.copy(alpha = if (active) 0.5f else 0.2f), RoundedCornerShape(16.dp))
            .pointerInput(active) {
                detectTapGestures(onPress = {
                    if (!active || dev == null) return@detectTapGestures
                    down = true; onJog(1)
                    val job = scope.launch {
                        try { withTimeoutOrNull(30_000) { while (true) { plc.writeBit(dev, true); delay(250) } } }
                        catch (e: CancellationException) { throw e } catch (e: Exception) { }
                    }
                    tryAwaitRelease()
                    job.cancel(); down = false
                    scope.launch { try { plc.writeBit(dev, false) } catch (e: Exception) { } finally { onJog(-1) } }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        val c = Color.White.copy(alpha = if (active) 1f else 0.35f)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(30.dp)) {
                val p = Path().apply {
                    if (up) { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height) }
                    else { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height) }
                    close()
                }
                drawPath(p, color = c)
            }
            Text(label, color = c, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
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
    var showAdv by remember { mutableStateOf(false) }
    var station by remember { mutableStateOf(prefs.getInt("st", 0).toString()) }
    var jog by remember { mutableIntStateOf(0) }
    var upOk by remember { mutableStateOf(false) }
    var dnOk by remember { mutableStateOf(false) }
    var plcState by remember { mutableIntStateOf(0) }   // 0=대기 1=정상 2=이상
    var pollErr by remember { mutableStateOf("") }
    var sel by remember { mutableIntStateOf(0) }        // 0=SHUTTLE 1=SATELITE (화면 표시만)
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

    LaunchedEffect(connected) {
        if (!connected) { plcState = 0; upOk = false; dnOk = false; return@LaunchedEffect }
        plcState = 0
        var fails = 0
        while (true) {
            if (jog > 0) { delay(100); continue }
            try {
                val b = plc.readBits(Dv.UP_OK, 2)
                upOk = b[0]; dnOk = b[1]; fails = 0; plcState = 1; pollErr = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (++fails >= 3) { plcState = 2; pollErr = e.message ?: "오류"; upOk = false; dnOk = false }
            }
            delay(200)
        }
    }

    if (showScan) AlertDialog(
        onDismissRequest = { showScan = false },
        confirmButton = { TextButton(onClick = { showScan = false }) { Text("닫기") } },
        title = { Text("장치 선택") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (found.isEmpty()) Text("페어링된 기기가 없습니다", color = DIM)
                found.forEach { f ->
                    Text("${f.name}\n${f.addr}", Modifier.fillMaxWidth().clickable {
                        showScan = false; prefs.edit().putString("addr", f.addr).apply(); ble.connect(f.addr)
                    }.padding(vertical = 10.dp))
                }
            }
        })

    val plcOk = plcState == 1
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF16408F), Color(0xFF2B63C4), Color(0xFF1B4A9F))))
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. 블루투스 버튼 + 로고
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Panel(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallBtn("장치 검색", BLUE_LIGHT, Modifier.weight(1f)) { ensure { ble.scan(); showScan = true } }
                    SmallBtn("다시 연결", BLUE_DARK, Modifier.weight(1f)) {
                        prefs.getString("addr", null)?.let { a -> ensure { ble.connect(a) } }
                            ?: run { ensure { ble.scan(); showScan = true } }
                    }
                    SmallBtn("연결 해제", BLUE_DARK, Modifier.weight(1f)) { ble.disconnect() }
                }
            }
            Box(
                Modifier.width(104.dp).height(64.dp).clip(RoundedCornerShape(14.dp)).background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Text("TSPG", color = BLUE_BRAND, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            }
        }

        // 2. 상태 메시지 2줄
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusLine(state, if (connected) LAMP_ON else DIM)
            StatusLine(
                when (plcState) {
                    1 -> "PLC 통신 정상"
                    2 -> "PLC 통신 이상: $pollErr"
                    else -> if (connected) "PLC 확인 중..." else "PLC 통신 대기"
                },
                when (plcState) { 1 -> LAMP_ON; 2 -> Color(0xFFFF6B6B); else -> DIM }
            )
        }

        // 3. 램프 + RESET/비상정지/선택 스위치
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Panel(Modifier.weight(1f)) {
                Text("SHUTTLE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Lamp("HOME", false, false); Lamp("정위치", false, false)
                }
                Spacer(Modifier.height(10.dp))
                Text("SATELITE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Lamp("HOME", false, false); Lamp("정위치", false, false)
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Lamp("UP", upOk && plcOk); Lamp("DOWN", dnOk && plcOk)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    RoundBtn("RESET", YELLOW, Color.Black, false)
                    RoundBtn("비상\n정지", REDC, Color.White, false)
                }
                Panel(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("SHUTTLE", color = Color.White.copy(alpha = if (sel == 0) 1f else 0.5f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text("SATELITE", color = Color.White.copy(alpha = if (sel == 1) 1f else 0.5f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Selector(sel) { sel = 1 - sel } }
                    Spacer(Modifier.height(6.dp))
                    Text("표시만 (PLC 전송 안 함)", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp,
                        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
        }

        // 4. 방향 버튼 (전부 잠금)
        Panel(Modifier.fillMaxWidth()) {
            val en = connected && LIVE
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TriBtn("SPEED UP", true, Dv.SPEED_UP, en, plc, scope, { jog += it }, Modifier.weight(1f))
                TriBtn("주행 FWD", true, Dv.FWD, en, plc, scope, { jog += it }, Modifier.weight(1f))
                TriBtn("UP", true, Dv.UP, en, plc, scope, { jog += it }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TriBtn("SPEED DN", false, Dv.SPEED_DN, en, plc, scope, { jog += it }, Modifier.weight(1f))
                TriBtn("주행 REV", false, Dv.REV, en, plc, scope, { jog += it }, Modifier.weight(1f))
                TriBtn("DOWN", false, Dv.DN, en, plc, scope, { jog += it }, Modifier.weight(1f))
            }
        }
        Text("시험 모드: UP/DOWN 확인 램프만 동작합니다. 나머지는 인터록 확인 전까지 잠금 상태입니다.",
            color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)

        // 5. 설정 / 통신 로그 (접이식)
        TextButton(onClick = { showAdv = !showAdv }) {
            Text(if (showAdv) "설정 · 통신 로그 접기" else "설정 · 통신 로그 펼치기", color = Color.White)
        }
        if (showAdv) Panel(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                station,
                { s -> station = s.filter { it.isDigit() }.take(2); prefs.edit().putInt("st", Cfg.station).apply() },
                label = { Text("PLC 국번 (0~31)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(tx, { tx = it }, label = { Text("HEX 바이트") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallBtn("전송", BLUE_DARK, Modifier.weight(1f)) {
                    scope.launch { try { ble.request(hexBytes(tx)) } catch (e: Exception) { ble.addLog("오류: ${e.message}") } }
                }
                SmallBtn("D100 읽기", BLUE_DARK, Modifier.weight(1f)) {
                    scope.launch { try { plc.readWords(Addr.RUN, 1, true) } catch (e: Exception) { ble.addLog("오류: ${e.message}") } }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(log.takeLast(30).joinToString("\n"), color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
        }
    }
}
