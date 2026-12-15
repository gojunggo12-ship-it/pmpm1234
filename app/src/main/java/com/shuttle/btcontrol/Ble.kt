package com.shuttle.btcontrol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID

data class Found(val name: String, val addr: String)

@SuppressLint("MissingPermission")
class Ble(private val ctx: Context) {
    val state = MutableStateFlow("연결 안 됨")
    val connected = MutableStateFlow(false)
    val found = MutableStateFlow<List<Found>>(emptyList())
    val log = MutableStateFlow<List<String>>(emptyList())

    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val adapter: BluetoothAdapter? get() = ctx.getSystemService(BluetoothManager::class.java).adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: BluetoothSocket? = null
    private var reader: Job? = null
    private val buf = ByteArrayOutputStream()
    private val lock = Any()
    @Volatile private var lastRx = 0L
    private val mutex = Mutex()

    fun addLog(s: String) = log.update { (it + s).takeLast(80) }

    /** 폰에 페어링된 기기 목록 (SD1000은 먼저 폰 설정에서 페어링 필요) */
    fun scan() {
        val a = adapter
        if (a == null || !a.isEnabled) { state.value = "블루투스가 꺼져 있음"; return }
        found.value = a.bondedDevices.map { Found(it.name ?: "(이름 없음)", it.address) }
            .sortedBy { if (it.name.startsWith("SD1000")) 0 else 1 }
        if (found.value.isEmpty()) addLog("페어링된 기기가 없음 - 폰 설정에서 SD1000을 먼저 페어링하세요")
    }

    fun connect(addr: String) {
        disconnect()
        state.value = "연결 중..."
        val a = adapter ?: run { state.value = "블루투스가 꺼져 있음"; return }
        scope.launch {
            try {
                a.cancelDiscovery()
                val dev = a.getRemoteDevice(addr)
                val s = dev.createRfcommSocketToServiceRecord(SPP)
                try { s.connect() } catch (e: IOException) { try { s.close() } catch (x: IOException) { }; throw e }
                socket = s
                startReader(s)
                connected.value = true
                state.value = "블루투스 연결됨 · ${dev.name ?: addr}"
            } catch (e: Exception) {
                state.value = "연결 실패: ${e.message}"
                addLog("연결 실패: ${e.message}")
            }
        }
    }

    fun disconnect() {
        reader?.cancel(); reader = null
        try { socket?.close() } catch (e: IOException) { }
        socket = null
        connected.value = false
        state.value = "연결 안 됨"
    }

    private fun lost(msg: String) {
        connected.value = false
        state.value = msg
        addLog(msg)
        try { socket?.close() } catch (e: IOException) { }
        socket = null
    }

    private fun startReader(s: BluetoothSocket) {
        reader = scope.launch {
            val ins = s.inputStream
            val tmp = ByteArray(256)
            try {
                while (isActive) {
                    val n = ins.read(tmp)
                    if (n < 0) break
                    synchronized(lock) { buf.write(tmp, 0, n); lastRx = SystemClock.elapsedRealtime() }
                }
            } catch (e: IOException) { }
            if (socket === s) lost("연결 끊김")
        }
    }

    private fun show(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) } + "  |" +
        String(b, Charsets.ISO_8859_1).map { if (it.code in 32..126) it else '.' }.joinToString("")

    private suspend fun waitRx(): ByteArray {
        val start = SystemClock.elapsedRealtime()
        while (true) {
            delay(20)
            val now = SystemClock.elapsedRealtime()
            val r = synchronized(lock) { if (buf.size() > 0 && now - lastRx >= 80) buf.toByteArray() else null }
            if (r != null) return r
            if (now - start > 1500) { addLog("응답 없음(타임아웃)"); error("응답 없음(타임아웃)") }
        }
    }

    suspend fun request(tx: ByteArray, logIt: Boolean = true): ByteArray = withContext(NonCancellable) {
        mutex.withLock {
            val s = socket ?: error("연결 안 됨")
            synchronized(lock) { buf.reset(); lastRx = 0L }
            if (logIt) addLog("TX " + show(tx))
            try { s.outputStream.write(tx); s.outputStream.flush() }
            catch (e: IOException) { lost("전송 실패: ${e.message}"); error("전송 실패") }
            val r = waitRx()
            if (logIt) addLog("RX " + show(r))
            r
        }
    }
}
