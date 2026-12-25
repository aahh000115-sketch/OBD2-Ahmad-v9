package com.ahmedsagheer.fahs

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val ioLock = Any()
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    private val monitoring = AtomicBoolean(false)
    private val paired = mutableListOf<BluetoothDevice>()
    private lateinit var deviceSpinner: Spinner
    private lateinit var deviceAdapter: ArrayAdapter<String>
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var connectButton: Button
    private val metricViews = linkedMapOf<String, TextView>()
    private val navy = 0xFF0B1220.toInt()
    private val panel = 0xFF142238.toInt()
    private val mint = 0xFF39C6A3.toInt()
    private val white = 0xFFF4F7FB.toInt()
    private val muted = 0xFF9FB0C5.toInt()

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); buildUi(); requestBtPermission() }

    private fun buildUi() {
        val scroll = ScrollView(this).apply { setBackgroundColor(navy); isFillViewport = true }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(30))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun text(value: String, size: Float = 14f, color: Int = white, bold: Boolean = false) =
            TextView(this).apply {
                text = value; textSize = size; setTextColor(color)
                if (bold) setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(4))
            }
        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(panel, 20)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        fun action(label: String, primary: Boolean = false, callback: () -> Unit): Button =
            Button(this).apply {
                text = label; isAllCaps = false; textSize = 14f
                setTextColor(if (primary) 0xFFFFFFFF.toInt() else white)
                background = rounded(if (primary) 0xFF2457D6.toInt() else 0xFF20314A.toInt(), 13)
                stateListAnimator = null
                setPadding(dp(12), dp(5), dp(12), dp(5))
                setOnClickListener { callback() }
                layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) }
            }
        fun heading(label: String) = text(label, 17f, 0xFF8FB3FF.toInt(), true)

        // Brand header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(4), 0, dp(18))
        }
        val mark = TextView(this).apply {
            text = "ف"; textSize = 25f; gravity = Gravity.CENTER; setTextColor(white)
            setTypeface(null, Typeface.BOLD); background = rounded(0xFF2457D6.toInt(), 16)
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12),0,0,0) }
        brand.addView(text("احمد حاضري obd2", 23f, white, true))
        brand.addView(text("مركز فحص وتشخيص OBD-II", 12f, muted))
        header.addView(mark); header.addView(brand, LinearLayout.LayoutParams(0,-2,1f))
        header.addView(text("V3.0", 11f, 0xFF8FB3FF.toInt(), true))
        page.addView(header)

        // Connection panel
        val connection = card()
        connection.addView(heading("اتصال جهاز الفحص"))
        status = text("● غير متصل", 14f, 0xFFFFC857.toInt(), true)
        connection.addView(status)
        deviceSpinner = Spinner(this)
        deviceAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, mutableListOf("حدّث الأجهزة المقترنة"))
        deviceSpinner.adapter = deviceAdapter
        deviceSpinner.background = rounded(0xFF0D192B.toInt(), 12)
        connection.addView(deviceSpinner, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        val refreshConnect = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
        val refresh = action("تحديث", false) { loadPaired() }
        refresh.layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(5) }
        val connect = action("اتصال", true) { connect() }
        connect.layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(5) }
        connectButton = connect
        refreshConnect.addView(refresh); refreshConnect.addView(connect); connection.addView(refreshConnect)
        connection.addView(action("قطع الاتصال", false) { disconnect("تم قطع الاتصال يدويًا") })
        page.addView(connection)

        // Vehicle identity
        val car = card()
        car.addView(heading("ملف المركبة"))
        car.addView(text("Toyota Avalon 2015", 18f, white, true))
        car.addView(text("3.5L V6  •  2GR-FE  •  OBD-II", 13f, muted))
        car.addView(text("يمكن تغيير السيارة لاحقًا؛ البيانات المعروضة تعتمد على دعم المركبة والمحول.", 11f, muted))
        page.addView(car)

        // Live dashboard
        val liveCard = card()
        liveCard.addView(heading("البيانات المباشرة"))
        liveCard.addView(text("تُقرأ القيم من وحدة المحرك عبر المحول، وقد لا تدعم بعض السيارات جميع القراءات.", 11f, muted))
        val grid = android.widget.GridLayout(this).apply {
            columnCount = 2; rowCount = 3; layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        listOf(
            "RPM" to "دورة المحرك",
            "SPEED" to "السرعة",
            "COOLANT" to "حرارة التبريد",
            "LOAD" to "حمل المحرك",
            "THROTTLE" to "فتحة الخانق",
            "VOLT" to "جهد البطارية"
        ).forEach { (key, label) ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(11), dp(12), dp(11))
                background = rounded(0xFF0D192B.toInt(), 14)
            }
            tile.addView(text(label, 12f, muted, true))
            val value = text("—", 20f, white, true)
            metricViews[key] = value; tile.addView(value)
            val lp = android.widget.GridLayout.LayoutParams().apply {
                width = 0; height = dp(82); columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)
                setMargins(dp(4), dp(5), dp(4), dp(5))
            }
            grid.addView(tile, lp)
        }
        liveCard.addView(grid)
        liveCard.addView(action("تحديث البيانات الآن", true) { readLiveOnce() })
        liveCard.addView(action("تشغيل / إيقاف التحديث التلقائي", false) { toggleMonitoring() })
        page.addView(liveCard)

        // Diagnostic tools
        val diag = card()
        diag.addView(heading("أدوات التشخيص"))
        diag.addView(action("قراءة أكواد أعطال المحرك", true) { readCodes() })
        diag.addView(action("فحص جاهزية أنظمة الانبعاثات", false) { readReadiness() })
        diag.addView(action("قراءة رقم الهيكل VIN", false) { readVin() })
        diag.addView(action("مسح أكواد المحرك", false) { confirmClear() })
        page.addView(diag)

        val logCard = card()
        logCard.addView(heading("تقرير الفحص"))
        log = text("بانتظار الاتصال بمحول ELM327. بعد الاتصال ابدأ بقراءة الأكواد والبيانات الحية.", 13f, white)
        log.setLineSpacing(dp(3).toFloat(), 1f)
        logCard.addView(log)
        logCard.addView(action("مسح التقرير الظاهر", false) { log.text = "تم مسح التقرير الظاهر." })
        page.addView(logCard)

        val safety = text(
            "مهم: هذه النسخة تقرأ وظائف OBD-II القياسية، ولا تدّعي فحص ABS أو SRS أو BCM. لا تمسح الأكواد قبل حفظها. أوقف السيارة بأمان عند تحذير ضغط الزيت أو الحرارة أو وجود طرق ميكانيكي شديد.",
            11f, muted
        )
        safety.setPadding(dp(4), dp(3), dp(4), dp(8))
        page.addView(safety)
        page.addView(text("احمد حاضري obd2  •  أداة مساعدة وليست بديلًا عن الفحص الفني", 10f, muted).apply { gravity = Gravity.CENTER })
        scroll.addView(page); setContentView(scroll)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(color: Int, radius: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), 0xFF263A57.toInt())
        }

    private fun requestBtPermission() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 41)
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    private fun append(message: String) { runOnUiThread { log.text = message } }
    private fun connected() = socket?.isConnected == true && input != null && output != null

    private fun loadPaired() {
        if (!hasPermission()) { requestBtPermission(); return }
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) { append("هذا الهاتف لا يدعم Bluetooth."); return }
        if (!adapter.isEnabled) { append("فعّل Bluetooth من إعدادات الهاتف أولاً."); return }
        try {
            paired.clear(); paired.addAll(adapter.bondedDevices.sortedBy { (it.name ?: "") + it.address })
            deviceAdapter.clear()
            paired.forEach { deviceAdapter.add("${it.name ?: "جهاز Bluetooth"} — ${it.address}") }
            if (paired.isEmpty()) deviceAdapter.add("لا توجد أجهزة مقترنة. اربط ELM327 من إعدادات الهاتف.")
            append("تم العثور على ${paired.size} جهاز مقترن. اختر محول ELM327.")
        } catch (e: SecurityException) { append("صلاحية Bluetooth غير متاحة. اسمح بالأجهزة القريبة.") }
    }

    private fun connect() {
        if (!hasPermission()) { requestBtPermission(); return }
        val index = deviceSpinner.selectedItemPosition
        if (index !in paired.indices) { append("حدّث القائمة واختر محول ELM327 المقترن."); return }
        val device = paired[index]
        status.text = "● جارٍ الاتصال…"
        thread {
            try {
                closeSocket()
                val adapter = BluetoothAdapter.getDefaultAdapter()
                adapter?.cancelDiscovery()
                val s = device.createRfcommSocketToServiceRecord(spp)
                s.connect(); socket = s; input = s.inputStream; output = s.outputStream
                val init = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0").map { it to send(it) }
                runOnUiThread { status.text = "● متصل"; status.setTextColor(mint); connectButton.text = "إعادة الاتصال" }
                append("تم الاتصال بالمحول وتهيئته.\n" + init.joinToString("\n") { "${it.first}: ${it.second}" })
            } catch (e: Exception) {
                closeSocket(); runOnUiThread { status.text = "● فشل الاتصال"; status.setTextColor(0xFFFF6B6B.toInt()) }
                append("فشل الاتصال: ${e.message ?: "خطأ غير معروف"}\nتأكد من اقتران الجهاز وأنه Bluetooth Classic SPP.")
            }
        }
    }

    private fun closeSocket() { try { socket?.close() } catch (_: Exception) {}; socket = null; input = null; output = null }
    private fun disconnect(message: String) { monitoring.set(false); closeSocket(); status.text = "● غير متصل"; status.setTextColor(0xFFFFC857.toInt()); append(message) }

    private fun send(command: String, timeoutMs: Long = 2200): String = synchronized(ioLock) {
        val out = output ?: error("لا يوجد اتصال بالمحول")
        val ins = input ?: error("لا يوجد اتصال بالمحول")
        out.write((command.trim() + "\r").toByteArray(Charsets.US_ASCII)); out.flush()
        val response = StringBuilder(); val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            while (ins.available() > 0) {
                val ch = ins.read().toChar()
                if (ch == '>') return@synchronized response.toString().trim()
                if (ch != '\r' && ch != '\n') response.append(ch)
            }
            Thread.sleep(12)
        }
        response.toString().trim()
    }

    private fun hexBytes(raw: String): List<Int> {
        var value = raw.uppercase()
        listOf("SEARCHING...", "NO DATA", "UNABLE TO CONNECT", "BUS INIT: ERROR", "ERROR", "STOPPED", "?", ">").forEach { value = value.replace(it, "") }
        val hex = value.filter { it in '0'..'9' || it in 'A'..'F' }
        val even = if (hex.length % 2 == 0) hex else hex.dropLast(1)
        return even.chunked(2).mapNotNull { it.toIntOrNull(16) }
    }
    private fun responseBytes(raw: String, prefix: List<Int>): List<Int>? {
        val bytes = hexBytes(raw)
        val at = bytes.windowed(prefix.size).indexOfFirst { it == prefix }
        return if (at >= 0) bytes.drop(at + prefix.size) else null
    }
    private fun readPid(pid: String, prefix: List<Int>, count: Int = 1): List<Int>? {
        val raw = send("01$pid")
        return responseBytes(raw, prefix)?.takeIf { it.size >= count }?.take(count)
    }

    private fun readLiveOnce() = thread {
        if (!connected()) { append("اتصل بمحول ELM327 أولاً."); return@thread }
        try {
            val rpm = readPid("0C", listOf(0x41,0x0C), 2)?.let { (it[0] * 256 + it[1]) / 4.0 }
            val speed = readPid("0D", listOf(0x41,0x0D))?.firstOrNull()
            val coolant = readPid("05", listOf(0x41,0x05))?.firstOrNull()?.minus(40)
            val load = readPid("04", listOf(0x41,0x04))?.firstOrNull()?.let { it * 100.0 / 255.0 }
            val throttle = readPid("11", listOf(0x41,0x11))?.firstOrNull()?.let { it * 100.0 / 255.0 }
            val voltage = send("ATRV").takeIf { it.contains(Regex("\\d")) }
            val values = listOf(
                "RPM" to (rpm?.let { "${it.toInt()} rpm" } ?: "غير متاح"),
                "SPEED" to (speed?.let { "$it كم/س" } ?: "غير متاح"),
                "COOLANT" to (coolant?.let { "$it °C" } ?: "غير متاح"),
                "LOAD" to (load?.let { "${"%.1f".format(it)}%" } ?: "غير متاح"),
                "THROTTLE" to (throttle?.let { "${"%.1f".format(it)}%" } ?: "غير متاح"),
                "VOLT" to (voltage ?: "غير متاح")
            )
            runOnUiThread { values.forEach { (k,v) -> metricViews[k]?.text = labelFor(k) + "\n" + v } }
            append("تم تحديث البيانات الحية.\n" + values.joinToString("\n") { "${labelFor(it.first)}: ${it.second}" })
        } catch (e: Exception) { append("تعذرت قراءة البيانات: ${e.message}") }
    }
    private fun labelFor(k: String) = when(k) { "RPM" -> "دورة المحرك"; "SPEED" -> "السرعة"; "COOLANT" -> "حرارة سائل التبريد"; "LOAD" -> "حمل المحرك"; "THROTTLE" -> "وضع الخانق"; else -> "جهد البطارية" }

    private fun toggleMonitoring() {
        if (!connected()) { append("اتصل بالمحول أولاً."); return }
        if (monitoring.get()) { monitoring.set(false); append("تم إيقاف التحديث التلقائي."); return }
        if (!monitoring.compareAndSet(false, true)) return
        append("بدأ تحديث البيانات كل ثانيتين…")
        thread { while (monitoring.get() && connected()) { try { readLiveBlocking() } catch (e: Exception) { append("توقف التحديث: ${e.message}"); monitoring.set(false) }; Thread.sleep(2000) } }
    }
    private fun readLiveBlocking() {
        val rpm = readPid("0C", listOf(0x41,0x0C), 2)?.let { (it[0]*256+it[1])/4 }
        val speed = readPid("0D", listOf(0x41,0x0D))?.firstOrNull()
        val temp = readPid("05", listOf(0x41,0x05))?.firstOrNull()?.minus(40)
        val values = listOf("RPM" to (rpm?.let { "$it rpm" } ?: "غير متاح"), "SPEED" to (speed?.let { "$it كم/س" } ?: "غير متاح"), "COOLANT" to (temp?.let { "$it °C" } ?: "غير متاح"))
        runOnUiThread { values.forEach { (k,v) -> metricViews[k]?.text = labelFor(k)+"\n"+v } }
    }

    private fun readCodes() = thread {
        if (!connected()) { append("اتصل بالمحول أولاً."); return@thread }
        try {
            val raw = send("03", 5000)
            val bytes = responseBytes(raw, listOf(0x43)) ?: emptyList()
            val codes = mutableListOf<String>()
            var i = 0
            while (i + 1 < bytes.size) {
                val a = bytes[i]; val b = bytes[i+1]; i += 2
                if (a == 0 && b == 0) continue
                val family = when ((a shr 6) and 3) { 0 -> 'P'; 1 -> 'C'; 2 -> 'B'; else -> 'U' }
                val first = (a shr 4) and 3; val second = a and 15
                codes.add("$family$first${second.toString(16).uppercase()}${(b shr 4).toString(16).uppercase()}${(b and 15).toString(16).uppercase()}")
            }
            val result = if (codes.isEmpty()) "لم تظهر أكواد مخزنة في استجابة Mode 03." else codes.distinct().joinToString("\n") { "• $it" }
            append("أكواد أعطال المحرك (OBD-II)\n$result\n\nملاحظة: هذه ليست قراءة شاملة لوحدات ABS/SRS/BCM.")
        } catch (e: Exception) { append("تعذرت قراءة الأكواد: ${e.message}") }
    }

    private fun readReadiness() = thread {
        if (!connected()) { append("اتصل بالمحول أولاً."); return@thread }
        try {
            val raw = send("0101"); val b = responseBytes(raw, listOf(0x41,0x01))
            if (b == null || b.size < 4) { append("لم تتوفر بيانات الجاهزية.\n$raw"); return@thread }
            val supportedBits=b[2]; val incompleteBits=b[3]
            val names = listOf("مراقبة الاشتعال غير المنتظم", "نظام الوقود", "المكونات الشاملة", "المحفز", "المحفز المسخّن", "نظام تبخر الوقود", "الهواء الثانوي", "نظام المكيف")
            val lines = names.mapIndexed { index, name ->
                val bit = 7-index
                val supported = (supportedBits and (1 shl bit)) != 0
                val incomplete = (incompleteBits and (1 shl bit)) != 0
                "$name: " + if(!supported) "غير مدعوم" else if(incomplete) "لم يكتمل الاختبار" else "مكتمل"
            }
            append("حالة جاهزية OBD\n" + lines.joinToString("\n") + "\n\nحالة الجاهزية قد تتأثر بمسح الأكواد أو فصل البطارية.")
        } catch (e: Exception) { append("تعذر فحص الجاهزية: ${e.message}") }
    }

    private fun readVin() = thread {
        if (!connected()) { append("اتصل بالمحول أولاً."); return@thread }
        try {
            val raw = send("0902", 6000)
            val bytes = hexBytes(raw)
            val marker = bytes.indexOf(0x49)
            val data = if (marker >= 0) bytes.drop(marker + 3).filter { it in 0x20..0x7E } else emptyList()
            val vin = data.map { it.toChar() }.joinToString("").take(17)
            append(if (vin.length == 17) "رقم الهيكل VIN:\n$vin" else "لم يتمكن المحول/السيارة من إرجاع VIN.\n$raw")
        } catch (e: Exception) { append("تعذرت قراءة VIN: ${e.message}") }
    }

    private fun confirmClear() {
        if (!connected()) { append("اتصل بالمحول أولاً."); return }
        AlertDialog.Builder(this).setTitle("تأكيد مسح الأكواد")
            .setMessage("المسح لا يصلح سبب العطل وقد يحذف بيانات مهمة ويعيد ضبط readiness. اقرأ الأكواد واحفظها أولاً. هل تريد تنفيذ المسح؟")
            .setNegativeButton("إلغاء", null).setPositiveButton("مسح الأكواد") { _, _ -> thread { try { append("استجابة المسح:\n${send("04", 5000)}") } catch(e: Exception) { append("فشل المسح: ${e.message}") } } }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); if (requestCode == 41 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) append("تم منح صلاحية Bluetooth. حدّث الأجهزة المقترنة.") else if (requestCode == 41) append("يلزم السماح بصلاحية الأجهزة القريبة للاتصال بالمحول.") }
    override fun onDestroy() { monitoring.set(false); closeSocket(); super.onDestroy() }
}
