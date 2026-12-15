package com.shuttle.btcontrol

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.UUID

data class Found(val name: String, val addr: String)

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class Ble(private val ctx: Context) {
    val state = MutableStateFlow("연결 안 됨")
    val connected = MutableStateFlow(false)
    val found = MutableStateFlow<List<Found>>(emptyList())
    val log = MutableStateFlow<List<String>>(emptyList())
    private val h = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? get() = ctx.getSystemService(BluetoothManager::class.java).adapter
    private var gatt: BluetoothGatt? = null
    private var wc: BluetoothGattCharacteristic? = null
    private val buf = ByteArrayOutputStream()
    private var pending: CompletableDeferred<ByteArray>? = null
    private var wDone: CompletableDeferred<Unit>? = null
    private val mutex = Mutex()
    private val done = Runnable { pending?.complete(buf.toByteArray()); pending = null }

    fun addLog(s: String) = log.update { (it + s).takeLast(80) }

    fun scan() {
        val sc = adapter?.bluetoothLeScanner ?: run { state.value = "블루투스가 꺼져 있음"; return }
        found.value = emptyList()
        val cb = object : ScanCallback() {
            override fun onScanResult(t: Int, r: ScanResult) {
                val a = r.device.address
                if (found.value.none { it.addr == a }) {
                    val n = r.scanRecord?.deviceName ?: r.device.name ?: "(이름 없음)"
                    found.value = (found.value + Found(n, a)).sortedBy {
                        if (it.name.startsWith("SD1000")) 0 else if (it.name != "(이름 없음)") 1 else 2
                    }
                }
            }
        }
        val set = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        sc.startScan(null, set, cb)
        h.postDelayed({ sc.stopScan(cb) }, 15000)
    }

    fun connect(addr: String) {
        disconnect()
        state.value = "연결 중..."
        gatt = adapter?.getRemoteDevice(addr)?.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        connected.value = false; wc = null
        gatt?.close(); gatt = null
        state.value = "연결 안 됨"
    }

    private fun ready(g: BluetoothGatt) {
        connected.value = true
        state.value = "블루투스 연결됨 · ${g.device.name ?: g.device.address}"
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                state.value = "서비스 검색 중..."
                h.postDelayed({ g.discoverServices() }, 500)
            } else {
                connected.value = false
                state.value = "연결 실패/끊김 (status $status)"
                addLog("끊김 status=$status")
                g.close(); if (gatt === g) gatt = null
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            var w: BluetoothGattCharacteristic? = null
            var n: BluetoothGattCharacteristic? = null
            for (s in g.services) {
                val u = s.uuid.toString()
                if (u.startsWith("00001800") || u.startsWith("00001801")) continue
                var sw: BluetoothGattCharacteristic? = null
                var sn: BluetoothGattCharacteristic? = null
                for (c in s.characteristics) {
                    val p = c.properties
                    addLog("서비스 $u / 특성 ${c.uuid} props=$p")
                    if (sw == null && p and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) sw = c
                    if (sn == null && p and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) sn = c
                }
                if (sw != null && sn != null) { w = sw; n = sn; break }
            }
            if (w == null || n == null) { state.value = "시리얼 특성을 찾지 못함 (로그의 UUID 확인)"; return }
            wc = w
            g.setCharacteristicNotification(n, true)
            val d = n.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            if (d == null) { ready(g); return }
            val v = if (n.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) else { d.value = v; g.writeDescriptor(d) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = ready(g)
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { wDone?.complete(Unit) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) = rx(c.value)
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = rx(value)
    }

    private fun rx(v: ByteArray?) {
        if (v == null) return
        h.post { buf.write(v); h.removeCallbacks(done); h.postDelayed(done, 80) }
    }

    private suspend fun send(b: ByteArray) {
        val g = gatt ?: error("연결 안 됨")
        val c = wc ?: error("쓰기 특성 없음")
        val noResp = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0
        val type = if (noResp) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        for (chunk in b.toList().chunked(20)) {
            val bytes = chunk.toByteArray()
            wDone = CompletableDeferred()
            val ok = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            else { c.writeType = type; c.value = bytes; g.writeCharacteristic(c) }
            if (!ok) error("BLE 쓰기 실패")
            if (noResp) delay(25) else withTimeout(1000) { wDone!!.await() }
        }
    }

    private fun show(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) } + "  |" +
        String(b, Charsets.ISO_8859_1).map { if (it.code in 32..126) it else '.' }.joinToString("")

    suspend fun request(tx: ByteArray, logIt: Boolean = true): ByteArray = withContext(NonCancellable) {
        mutex.withLock {
            buf.reset()
            val d = CompletableDeferred<ByteArray>(); pending = d
            if (logIt) addLog("TX " + show(tx))
            try {
                send(tx)
                val r = withTimeoutOrNull(1500) { d.await() }
                    ?: run { addLog("응답 없음(타임아웃)"); error("응답 없음(타임아웃)") }
                if (logIt) addLog("RX " + show(r))
                r
            } finally { pending = null }
        }
    }
}
