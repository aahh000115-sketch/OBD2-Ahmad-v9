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
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private lateinit var status: TextView
    private lateinit var result: TextView
    private lateinit var deviceSpinner: Spinner
    private lateinit var connectButton: Button
    private lateinit var root: LinearLayout
    private var devices: List<BluetoothDevice> = emptyList()

    private val bg = Color.rgb(8, 15, 32)
    private val panel = Color.rgb(17, 28, 53)
    private val blue = Color.rgb(42, 91, 220)
    private val muted = Color.rgb(157, 174, 204)
    private val white = Color.WHITE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), 7)
        }
        buildUi()
        loadPairedDevices()
    }

    private fun tv(text: String, size: Float, color: Int = white, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 3, 0, 3)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(18, 16, 18, 16)
        setBackgroundColor(panel)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = 14
        layoutParams = lp
    }

    private fun actionButton(text: String, primary: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setTextColor(white)
            setBackgroundColor(if (primary) blue else Color.rgb(35, 48, 76))
            setOnClickListener { action() }
        }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 28, 18, 14)
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(tv("أحمد صغير فحص", 25f, white, true))
        titleCol.addView(tv("منصة تشخيص أفالون 2015", 13f, muted))
        header.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(tv("AVALON", 12f, Color.rgb(112, 157, 255), true))
        root.addView(header)

        val vehicle = card()
        vehicle.addView(tv("TOYOTA  AVALON  2015", 17f, white, true))
        vehicle.addView(tv("المحرك 2GR-FE  •  3.5L V6", 13f, muted))
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 12, 0, 2)
        }
        status = tv("● غير متصل", 14f, Color.rgb(255, 190, 90), true)
        statusRow.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        statusRow.addView(tv("Bluetooth ELM327", 12f, muted))
        vehicle.addView(statusRow)
        root.addView(vehicle)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val connection = card()
        connection.addView(tv("الاتصال بجهاز الفحص", 17f, white, true))
        connection.addView(tv("اختر محول ELM327 المقترن بجوالك", 12f, muted))
        deviceSpinner = Spinner(this)
        connection.addView(deviceSpinner)
        connectButton = actionButton("تحديث الأجهزة", true) { loadPairedDevices() }
        connection.addView(connectButton)
        connection.addView(actionButton("اتصال بالمحول", false) { connectSelected() })
        body.addView(connection)

        val quick = card()
        quick.addView(tv("الفحص السريع", 17f, white, true))
        quick.addView(tv("أوامر OBD-II القياسية للمحرك", 12f, muted))
        quick.addView(actionButton("قراءة أكواد الأعطال", true) { runCommand("03", "أكواد الأعطال") })
        quick.addView(actionButton("البيانات الحية", false) { readLive() })
        quick.addView(actionButton("رقم الهيكل VIN", false) { runCommand("0902", "رقم الهيكل") })
        quick.addView(actionButton("مسح الأكواد", false) { confirmClear() })
        body.addView(quick)

        val systems = card()
        systems.addView(tv("أنظمة السيارة", 17f, white, true))
        systems.addView(tv("تظهر حالة التوافق بعد تطوير بروتوكولات تويوتا واختبارها بمحول مناسب.", 12f, muted))
        listOf("ECM  •  كمبيوتر المحرك", "ECT  •  ناقل الحركة", "ABS / VSC  •  الفرامل والثبات", "SRS  •  الوسائد الهوائية", "Body / A-C  •  البودي والمكيف").forEach {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 9, 0, 9)
            }
            row.addView(tv(it, 13f, white), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(tv("غير مفعّل", 11f, muted))
            systems.addView(row)
        }
        body.addView(systems)

        val outputCard = card()
        outputCard.addView(tv("نتائج الفحص", 17f, white, true))
        result = tv("ابدأ الاتصال ثم اختر نوع الفحص.", 13f, muted)
        result.setPadding(0, 12, 0, 8)
        outputCard.addView(result)
        body.addView(outputCard)

        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(tv("الإصدار 2.0  •  OBD-II Standard", 10f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 0)
        })
        setContentView(root)
    }

    private fun loadPairedDevices() {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) { status.text = "● البلوتوث غير مدعوم"; return }
            devices = adapter.bondedDevices.toList()
            val names = if (devices.isEmpty()) listOf("لا توجد أجهزة مقترنة") else
                devices.map { "${it.name ?: "جهاز Bluetooth"}  •  ${it.address}" }
            deviceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
            status.text = "● جاهز للاتصال"
        } catch (_: SecurityException) {
            status.text = "● يلزم السماح بصلاحية البلوتوث"
        }
    }

    private fun connectSelected() {
        if (devices.isEmpty()) { result.text = "اقرن محول ELM327 من إعدادات البلوتوث أولاً."; return }
        val d = devices.getOrNull(deviceSpinner.selectedItemPosition) ?: return
        status.text = "● جارٍ الاتصال..."
        thread {
            try {
                val s = d.createRfcommSocketToServiceRecord(spp)
                s.connect()
                socket = s; input = s.inputStream; output = s.outputStream
                listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { command(it) }
                runOnUiThread { status.text = "● متصل: ${d.name ?: d.address}" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "● فشل الاتصال"; result.text = e.message ?: "تحقق من المحول" }
            }
        }
    }

    private fun command(cmd: String): String {
        val out = output ?: throw IllegalStateException("غير متصل")
        val inp = input ?: throw IllegalStateException("غير متصل")
        out.write((cmd + "\r").toByteArray()); out.flush()
        val b = StringBuilder()
        val end = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < end) {
            while (inp.available() > 0) {
                val c = inp.read()
                if (c >= 0) b.append(c.toChar())
            }
            if (b.contains(">")) break
            Thread.sleep(40)
        }
        return b.toString().replace(">", "").trim()
    }

    private fun showResult(title: String, value: String) {
        result.text = "$title\n\n$value\n\nتنبيه: الاستجابة الخام من ELM327. هذا الإصدار لا يؤكد دعم وحدات ABS أو SRS أو بقية أنظمة تويوتا."
    }

    private fun runCommand(cmd: String, title: String) {
        thread {
            try {
                val answer = command(cmd)
                runOnUiThread { showResult(title, answer) }
            } catch (e: Exception) {
                runOnUiThread { result.text = "تعذر التنفيذ: ${e.message}" }
            }
        }
    }

    private fun readLive() {
        thread {
            try {
                val rpm = command("010C")
                val speed = command("010D")
                val coolant = command("0105")
                val volts = command("ATRV")
                runOnUiThread {
                    showResult("البيانات الحية", "RPM: $rpm\nالسرعة: $speed\nحرارة سائل التبريد: $coolant\nجهد المحول: $volts")
                }
            } catch (e: Exception) {
                runOnUiThread { result.text = "تعذرت قراءة البيانات: ${e.message}" }
            }
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("مسح أكواد المحرك")
            .setMessage("سيتم إرسال أمر مسح أكواد OBD-II القياسية.")
            .setNegativeButton("رجوع", null)
            .setPositiveButton("تأكيد المسح") { _, _ -> runCommand("04", "نتيجة مسح الأكواد") }
            .show()
    }

    override fun onDestroy() {
        try { socket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
