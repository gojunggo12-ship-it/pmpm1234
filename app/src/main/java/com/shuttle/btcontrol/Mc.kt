package com.shuttle.btcontrol

data class Dev(val code: String, val no: Int) {
    fun ascii(): String {
        val hex = code in listOf("X", "Y", "B", "W")
        return code.padEnd(2, '*') + (if (hex) "%06X".format(no) else "%06d".format(no))
    }
}

object Cfg {
    var station = 0          // 앱 화면에서 변경 (0~31)
    var sumCheck = false     // QJ71C24N 스위치 설정의 합계 체크와 일치시킬 것
    var crlf = true          // MC 프로토콜 형식4는 true, 형식1은 false
}

// TODO: 최종 PLC 디바이스 주소 확정 후 이 파일의 Addr만 수정 (현재 값은 임시)
object Addr {
    val RUN = Dev("D", 100)        // 0=STOP 1=RUN 2=ALARM
    val MODE = Dev("D", 101)       // 0=수동 1=자동
    val FLOOR = Dev("D", 102)
    val INTERLOCK = Dev("D", 103)  // 0=없음
    val ERROR = Dev("D", 104)
    val BATTERY = Dev("D", 105)    // 0.01V 단위
    val CHARGE = Dev("D", 106)     // 0=대기 1=충전중
    val SENSOR = Dev("M", 200)     // 비트 8개 연속
    val SENSOR_NAMES = listOf("상승리미트", "하강리미트", "중간위치", "전진리미트", "후진리미트", "좌측리미트", "우측리미트", "충돌방지")
    val MANUAL = Dev("M", 300); val AUTO = Dev("M", 301); val START = Dev("M", 302)
    val RESET = Dev("M", 303); val ESTOP = Dev("M", 304)
    val JOGS = listOf(
        "상승" to Dev("M", 310), "하강" to Dev("M", 311),
        "중간상승" to Dev("M", 312), "중간하강" to Dev("M", 313),
        "주행전진\n횡행좌측" to Dev("M", 314), "주행후진\n횡행우측" to Dev("M", 315)
    )
}

// MC 프로토콜 QnA 호환 4C 프레임(ASCII, 형식4: 끝에 CR LF) - 실제 PLC 통신으로 확인됨
object Mc {
    // F8 + 국번(2) + 네트워크(00) + PC(FF) + 요구상대I/O(03FF) + 요구상대국번(00) + 자국번(00)
    fun body(cmd: String, sub: String, d: Dev, pts: Int, data: String = ""): String =
        "F8" + "%02X".format(Cfg.station) + "00" + "FF" + "03FF" + "00" + "00" +
            cmd + sub + d.ascii() + "%04X".format(pts) + data

    fun frame(body: String): ByteArray {
        val sum = if (Cfg.sumCheck) "%02X".format(body.sumOf { it.code } and 0xFF) else ""
        return ("\u0005" + body + sum + (if (Cfg.crlf) "\r\n" else "")).toByteArray(Charsets.ISO_8859_1)
    }

    /** 응답에서 ETX 앞부분(헤더+데이터)을 돌려줌. NAK이면 예외 */
    fun data(rx: ByteArray): String {
        val s = String(rx, Charsets.ISO_8859_1)
        if (rx.isEmpty()) error("빈 응답")
        if (rx[0] == 0x15.toByte()) error("PLC 오류응답(NAK): " + s.drop(1).filter { it.code in 32..126 })
        val e = s.indexOf('\u0003')
        if (e < 0) error("응답 형식 불명: " + s.filter { it.code in 32..126 })
        return s.substring(0, e)
    }

    fun checkOk(rx: ByteArray) { if (rx.isNotEmpty() && rx[0] == 0x15.toByte()) data(rx) else if (rx.isEmpty()) error("빈 응답") }
}

class Plc(private val ble: Ble) {
    suspend fun readWords(d: Dev, n: Int, log: Boolean = false): List<Int> {
        val t = Mc.data(ble.request(Mc.frame(Mc.body("0401", "0000", d, n)), log)).takeLast(n * 4)
        if (t.length < n * 4) error("데이터 길이 부족")
        return t.chunked(4).map { it.toInt(16) }
    }
    suspend fun readBits(d: Dev, n: Int): List<Boolean> {
        val t = Mc.data(ble.request(Mc.frame(Mc.body("0401", "0001", d, n)), false)).takeLast(n)
        if (t.length < n) error("데이터 길이 부족")
        return t.map { it == '1' }
    }
    suspend fun writeBit(d: Dev, on: Boolean) =
        Mc.checkOk(ble.request(Mc.frame(Mc.body("1401", "0001", d, 1, if (on) "1" else "0")), true))
    suspend fun writeWord(d: Dev, v: Int) =
        Mc.checkOk(ble.request(Mc.frame(Mc.body("1401", "0000", d, 1, "%04X".format(v))), true))
}
