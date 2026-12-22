package sa.ahmed.avalon

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private data class LiveValues(
        val rpm: String,
        val speed: String,
        val coolant: String,
        val load: String,
        val throttle: String,
        val voltage: String
    )

    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val busy = AtomicBoolean(false)
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var connected = false
    private var pairedDevices: List<BluetoothDevice> = emptyList()

    private lateinit var status: TextView
    private lateinit var result: TextView
    private lateinit var deviceSpinner: Spinner
    private lateinit var refreshButton: Button
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button
    private val operationButtons = mutableListOf<Button>()
    private val metricViews = mutableMapOf<String, TextView>()

    private val backgroundColor = Color.rgb(8, 15, 32)
    private val panelColor = Color.rgb(17, 28, 53)
    private val blue = Color.rgb(42, 91, 220)
    private val mint = Color.rgb(74, 220, 184)
    private val muted = Color.rgb(157, 174, 204)
    private val white = Color.WHITE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        loadPairedDevices()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(color: Int, radius: Int = 18) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun text(
        value: String,
        size: Float = 14f,
        color: Int = white,
        bold: Boolean = false
    ) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(15), dp(16), dp(15))
        background = rounded(panelColor)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        }
    }

    private fun actionButton(
        label: String,
        primary: Boolean = false,
        action: () -> Unit
    ) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setTextColor(white)
        background = rounded(if (primary) blue else Color.rgb(35, 48, 76), 12)
        stateListAnimator = null
        setPadding(dp(12), dp(4), dp(12), dp(4))
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(7)
        }
        setOnClickListener { action() }
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(24), dp(18), dp(18))
            setBackgroundColor(backgroundColor)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(backgroundColor)
            isFillViewport = true
            addView(page)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, 0, 0, dp(14))
        }
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleColumn.addView(text("أحمد صغير فحص", 24f, white, true))
        titleColumn.addView(text("منصة تشخيص أفالون 2015", 13f, muted))
        header.addView(titleColumn, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("AVALON", 12f, Color.rgb(112, 157, 255), true))
        page.addView(header)

        val vehicle = card()
        vehicle.addView(text("TOYOTA  AVALON  2015", 17f, white, true))
        vehicle.addView(text("2GR-FE  •  3.5L V6", 13f, muted))
        status = text("● غير متصل", 14f, Color.rgb(255, 190, 90), true).apply {
            setPadding(0, dp(11), 0, 0)
        }
        vehicle.addView(status)
        page.addView(vehicle)

        val connection = card()
        connection.addView(text("الاتصال بالمحول", 17f, white, true))
        connection.addView(text("Bluetooth Classic • ELM327 SPP", 12f, muted))
        deviceSpinner = Spinner(this)
        connection.addView(deviceSpinner)
        refreshButton = actionButton("تحديث الأجهزة المقترنة") { loadPairedDevices() }
        connectButton = actionButton("اتصال بالمحول", true) { connectSelected() }
        disconnectButton = actionButton("قطع الاتصال") { disconnect() }
        connection.addView(refreshButton)
        connection.addView(connectButton)
        connection.addView(disconnectButton)
        page.addView(connection)

        val dashboard = card()
        dashboard.addView(text("البيانات الحية", 17f, white, true))
        dashboard.addView(text("تُحدّث عند الطلب من وحدة المحرك", 12f, muted))
        dashboard.addView(metricRow(
            metric("rpm", "سرعة المحرك", "RPM"),
            metric("speed", "سرعة السيارة", "كم/س")
        ))
        dashboard.addView(metricRow(
            metric("coolant", "حرارة المحرك", "°C"),
            metric("load", "حمل المحرك", "%")
        ))
        dashboard.addView(metricRow(
            metric("throttle", "فتحة الخانق", "%"),
            metric("voltage", "جهد المحول", "V")
        ))
        val liveButton = actionButton("تحديث البيانات الحية", true) { readLive() }
        operationButtons.add(liveButton)
        dashboard.addView(liveButton)
        page.addView(dashboard)

        val diagnostics = card()
        diagnostics.addView(text("تشخيص المحرك", 17f, white, true))
        diagnostics.addView(text("قراءات OBD-II القياسية المدعومة عبر ELM327", 12f, muted))
        addOperationButton(diagnostics, "قراءة أكواد الأعطال", true) { readCodes() }
        addOperationButton(diagnostics, "فحص جاهزية الانبعاثات") { readReadiness() }
        addOperationButton(diagnostics, "قراءة رقم الهيكل VIN") { readVin() }
        addOperationButton(diagnostics, "مسح أكواد المحرك") { confirmClear() }
        page.addView(diagnostics)

        val systems = card()
        systems.addView(text("تغطية الأنظمة", 17f, white, true))
        systems.addView(text(
            "التغطية هنا محدودة بما يتيحه محول ELM327 وأوامر OBD-II القياسية.",
            12f,
            muted
        ))
        systemRow(systems, "ECM • المحرك والانبعاثات", "OBD-II قياسي", mint)
        systemRow(systems, "ECT • ناقل الحركة", "غير متاح عبر هذا المسار", muted)
        systemRow(systems, "ABS / VSC • الفرامل والثبات", "غير مدعوم", muted)
        systemRow(systems, "SRS • الوسائد الهوائية", "غير مدعوم", muted)
        systemRow(systems, "Body / A-C • البودي والمكيف", "غير مدعوم", muted)
        page.addView(systems)

        val outputCard = card()
        outputCard.addView(text("نتائج الفحص", 17f, white, true))
        result = text("اتصل بالمحول ثم ابدأ الفحص.", 13f, muted)
        result.setPadding(0, dp(10), 0, dp(4))
        outputCard.addView(result)
        page.addView(outputCard)

        page.addView(text(
            "الفحص القياسي لا يغطي كل وحدات تويوتا. لا تمسح الأكواد قبل تسجيلها ومعالجة سبب العطل.",
            11f,
            muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(5), dp(4), dp(5))
        })
        page.addView(text("الإصدار 3.0  •  Avalon Diagnostic", 10f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        setContentView(scroll)
        updateControls()
    }

    private fun metric(key: String, title: String, unit: String): LinearLayout {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(9))
            background = rounded(Color.rgb(25, 39, 67), 13)
        }
        tile.addView(text(title, 11f, muted))
        val value = text("—", 22f, mint, true)
        metricViews[key] = value
        tile.addView(value)
        tile.addView(text(unit, 10f, muted))
        return tile
    }

    private fun metricRow(first: View, second: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        addView(first, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginEnd = dp(6)
            topMargin = dp(8)
        })
        addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(6)
            topMargin = dp(8)
        })
    }

    private fun addOperationButton(
        parent: LinearLayout,
        label: String,
        primary: Boolean = false,
        action: () -> Unit
    ) {
        val button = actionButton(label, primary, action)
        operationButtons.add(button)
        parent.addView(button)
    }

    private fun systemRow(parent: LinearLayout, name: String, state: String, color: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(text(name, 12f, white), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text(state, 10f, color))
        parent.addView(row)
    }

    private fun hasBluetoothPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        ) return true

        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 7)
        setStatus("● مطلوب السماح بالوصول إلى أجهزة Bluetooth", Color.rgb(255, 190, 90))
        return false
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                loadPairedDevices()
            } else {
                setStatus("● صلاحية Bluetooth مرفوضة", Color.rgb(255, 125, 125))
            }
        }
    }

    private fun loadPairedDevices() {
        if (!hasBluetoothPermission()) return
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) {
                setStatus("● هذا الهاتف لا يدعم Bluetooth", Color.rgb(255, 125, 125))
                return
            }
            if (!adapter.isEnabled) {
                pairedDevices = emptyList()
                setDeviceNames(listOf("فعّل Bluetooth واقرن محول ELM327"))
                setStatus("● Bluetooth متوقف", Color.rgb(255, 190, 90))
                return
            }
            pairedDevices = adapter.bondedDevices.sortedBy { it.name ?: it.address }
            val names = pairedDevices.map { "${it.name ?: "جهاز"} • ${it.address}" }
            setDeviceNames(if (names.isEmpty()) listOf("لا توجد أجهزة مقترنة") else names)
            setStatus(if (pairedDevices.isEmpty()) {
                "● اقترن بمحول ELM327 من إعدادات الهاتف"
            } else {
                "● الأجهزة المقترنة: ${pairedDevices.size}"
            }, if (pairedDevices.isEmpty()) Color.rgb(255, 190, 90) else muted)
        } catch (_: SecurityException) {
            setStatus("● تعذر الوصول إلى أجهزة Bluetooth", Color.rgb(255, 125, 125))
        }
    }

    private fun setDeviceNames(names: List<String>) {
        deviceSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            names
        )
    }

    private fun connectSelected() {
        if (!hasBluetoothPermission()) return
        if (connected) {
            showResult("الاتصال", "المحول متصل بالفعل.")
            return
        }
        if (pairedDevices.isEmpty()) {
            showResult("الاتصال", "اقرن محول ELM327 من إعدادات Bluetooth ثم حدّث القائمة.")
            return
        }
        if (!busy.compareAndSet(false, true)) return

        val device = pairedDevices.getOrNull(deviceSpinner.selectedItemPosition)
        if (device == null) {
            busy.set(false)
            showResult("الاتصال", "اختر محولًا مقترنًا من القائمة.")
            return
        }

        setStatus("● جارٍ الاتصال بالمحول...", Color.rgb(112, 157, 255))
        updateControls()
        thread {
            var newSocket: BluetoothSocket? = null
            try {
                newSocket = device.createRfcommSocketToServiceRecord(spp)
                newSocket.connect()
                socket = newSocket
                input = newSocket.inputStream
                output = newSocket.outputStream
                listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach {
                    command(it)
                }
                val protocol = command("ATDP")
                connected = true
                runOnUiThread {
                    setStatus("● متصل: ${device.name ?: device.address}", mint)
                    showResult("الاتصال", "تم الاتصال وتهيئة محول ELM327.\nالبروتوكول المكتشف: $protocol")
                }
            } catch (error: Exception) {
                try {
                    newSocket?.close()
                } catch (_: IOException) {
                }
                connected = false
                socket = null
                input = null
                output = null
                runOnUiThread {
                    setStatus("● فشل الاتصال", Color.rgb(255, 125, 125))
                    showResult(
                        "تعذر الاتصال",
                        "${error.message ?: "تحقق من اقتران المحول"}\n\nتأكد من أن المحول Bluetooth Classic وأنه غير متصل بجهاز آخر."
                    )
                }
            } finally {
                busy.set(false)
                runOnUiThread { updateControls() }
            }
        }
    }

    private fun disconnect() {
        if (!connected) return
        try {
            socket?.close()
        } catch (_: IOException) {
        } finally {
            connected = false
            socket = null
            input = null
            output = null
            setStatus("● غير متصل", Color.rgb(255, 190, 90))
            showResult("الاتصال", "تم قطع الاتصال بالمحول.")
            updateControls()
        }
    }

    @Synchronized
    @Throws(IOException::class, InterruptedException::class)
    private fun command(cmd: String): String {
        val out = output ?: throw IOException("غير متصل")
        val inp = input ?: throw IOException("غير متصل")
        out.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        out.flush()

        val response = StringBuilder()
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline) {
            while (inp.available() > 0) {
                val value = inp.read()
                if (value < 0) throw IOException("انقطع اتصال المحول")
                val character = value.toChar()
                if (character == '>') return response.toString().trim()
                if (character != '\r' && character != '\n') response.append(character)
            }
            Thread.sleep(20)
        }
        if (response.isEmpty()) throw IOException("لم تصل استجابة من المحول")
        return response.toString().trim()
    }

    private fun <T> runOperation(
        title: String,
        work: () -> T,
        render: (T) -> Unit = { showResult(title, it.toString()) }
    ) {
        if (!connected) {
            showResult("المحول غير متصل", "اتصل بمحول ELM327 أولاً.")
            return
        }
        if (!busy.compareAndSet(false, true)) return

        setStatus("● جارٍ $title...", Color.rgb(112, 157, 255))
        updateControls()
        thread {
            try {
                val value = work()
                runOnUiThread {
                    setStatus("● متصل", mint)
                    render(value)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    setStatus(
                        if (connected) "● متصل" else "● انقطع الاتصال",
                        if (connected) mint else Color.rgb(255, 125, 125)
                    )
                    showResult("تعذر $title", error.message ?: "تحقق من المحول وحاول مرة أخرى.")
                }
            } finally {
                busy.set(false)
                runOnUiThread { updateControls() }
            }
        }
    }

    private fun updateControls() {
        val available = !busy.get()
        refreshButton.isEnabled = available
        connectButton.isEnabled = available && !connected
        disconnectButton.isEnabled = available && connected
        operationButtons.forEach { it.isEnabled = available && connected }
        val alpha = if (available) 1f else 0.5f
        refreshButton.alpha = alpha
        connectButton.alpha = alpha
        disconnectButton.alpha = alpha
        operationButtons.forEach { it.alpha = alpha }
    }

    private fun readLive() {
        runOperation("قراءة البيانات", {
            val rpm = pidBytes(command("010C"), 0x0C, 2)
                ?.let { ((it[0] * 256 + it[1]) / 4).toString() } ?: "غير متاح"
            val speed = pidBytes(command("010D"), 0x0D, 1)
                ?.firstOrNull()?.toString() ?: "غير متاح"
            val coolant = pidBytes(command("0105"), 0x05, 1)
                ?.firstOrNull()?.minus(40)?.toString() ?: "غير متاح"
            val load = pidBytes(command("0104"), 0x04, 1)
                ?.firstOrNull()?.let { "%d".format(it * 100 / 255) } ?: "غير متاح"
            val throttle = pidBytes(command("0111"), 0x11, 1)
                ?.firstOrNull()?.let { "%d".format(it * 100 / 255) } ?: "غير متاح"
            val voltage = Regex("""\d+(?:\.\d+)?""")
                .find(command("ATRV"))?.value ?: "غير متاح"
            LiveValues(rpm, speed, coolant, load, throttle, voltage)
        }) { values ->
            metricViews["rpm"]?.text = values.rpm
            metricViews["speed"]?.text = values.speed
            metricViews["coolant"]?.text = values.coolant
            metricViews["load"]?.text = values.load
            metricViews["throttle"]?.text = values.throttle
            metricViews["voltage"]?.text = values.voltage
            result.text = "تم تحديث القراءات • ${timeNow()}\n\n" +
                "RPM: ${values.rpm}\n" +
                "السرعة: ${values.speed} كم/س\n" +
                "حرارة سائل التبريد: ${values.coolant} °C\n" +
                "حمل المحرك: ${values.load}%\n" +
                "فتحة الخانق: ${values.throttle}%\n" +
                "جهد المحول: ${values.voltage} V"
        }
    }

    private fun pidBytes(raw: String, pid: Int, count: Int): List<Int>? {
        val compact = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val marker = "41" + pid.toString(16).uppercase().padStart(2, '0')
        val start = compact.indexOf(marker)
        val dataStart = start + marker.length
        if (start < 0 || compact.length < dataStart + count * 2) return null
        return try {
            (0 until count).map { offset ->
                compact.substring(dataStart + offset * 2, dataStart + offset * 2 + 2).toInt(16)
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun readCodes() {
        runOperation("قراءة أكواد الأعطال", { command("03") }) { raw ->
            val codes = decodeDtc(raw)
            val detail = when {
                codes == null -> "الاستجابة:\n$raw"
                codes.isEmpty() -> "لم تُرجع وحدة المحرك أكواد أعطال مخزنة."
                else -> "الأكواد المخزنة:\n${codes.joinToString("\n")}"
            }
            showResult("أكواد المحرك • Mode 03", detail)
        }
    }

    private fun decodeDtc(raw: String): List<String>? {
        val compact = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf("43")
        if (start < 0) return null
        val data = compact.substring(start + 2)
        val families = charArrayOf('P', 'C', 'B', 'U')
        val codes = mutableListOf<String>()
        var index = 0
        while (index + 4 <= data.length) {
            val first = data.substring(index, index + 2).toIntOrNull(16) ?: break
            val second = data.substring(index + 2, index + 4).toIntOrNull(16) ?: break
            index += 4
            if (first == 0 && second == 0) continue
            val family = families[(first shr 6) and 0x03]
            val digit = (first shr 4) and 0x03
            val code = "$family$digit${first and 0x0F}${second.toString(16).uppercase().padStart(2, '0')}"
            codes.add(code)
        }
        return codes
    }

    private fun readReadiness() {
        runOperation("فحص الجاهزية", { command("0101") }) { raw ->
            val data = pidBytes(raw, 0x01, 4)
            val detail = if (data == null) {
                "استجابة وحدة المحرك:\n$raw"
            } else {
                val mil = if ((data[0] and 0x80) != 0) "مضاء" else "غير مضاء"
                val count = data[0] and 0x7F
                "لمبة فحص المحرك: $mil\nعدد الأكواد المبلّغ عنها: $count\n" +
                    "بيانات الجاهزية الخام: ${data.drop(1).joinToString(" ") { it.toString(16).uppercase().padStart(2, '0') }}"
            }
            showResult("جاهزية الانبعاثات • Mode 01", detail)
        }
    }

    private fun readVin() {
        runOperation("قراءة VIN", { command("0902") }) { raw ->
            val vin = decodeVin(raw)
            val detail = if (vin == null) {
                "تعذّر استخراج VIN تلقائيًا. الاستجابة الخام:\n$raw"
            } else {
                "رقم الهيكل:\n$vin"
            }
            showResult("رقم الهيكل • Mode 09", detail)
        }
    }

    private fun decodeVin(raw: String): String? {
        val compact = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val responseStart = compact.indexOf("4902")
        if (responseStart < 0) return null
        val payload = compact.substring(responseStart + 4)
        val ascii = payload.chunked(2).mapNotNull { byte ->
            if (byte.length != 2) null else byte.toIntOrNull(16)?.toChar()
        }.filter { it.code in 0x30..0x5A }
            .joinToString("")
        return Regex("[A-HJ-NPR-Z0-9]{17}").find(ascii)?.value
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("مسح أكواد المحرك")
            .setMessage(
                "سيُرسل أمر OBD-II القياسي لمسح أكواد المحرك وبيانات مرتبطة بها. " +
                    "احفظ الأكواد أولاً؛ المسح لا يصلح سبب العطل وقد يعيد ضبط اختبارات الانبعاثات."
            )
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("مسح الأكواد") { _, _ ->
                runOperation("مسح الأكواد", { command("04") }) { raw ->
                    showResult("استجابة المسح • Mode 04", raw)
                }
            }
            .show()
    }

    private fun showResult(title: String, detail: String) {
        result.text = "$title • ${timeNow()}\n\n$detail"
    }

    private fun setStatus(message: String, color: Int) {
        status.text = message
        status.setTextColor(color)
    }

    private fun timeNow() =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    override fun onDestroy() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        connected = false
        socket = null
        input = null
        output = null
        super.onDestroy()
    }
}
