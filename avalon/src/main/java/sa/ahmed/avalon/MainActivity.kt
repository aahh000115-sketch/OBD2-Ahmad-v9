package sa.ahmed.avalon

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
    private var devices: List<BluetoothDevice> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), 7)
        }
        buildUi()
        loadPairedDevices()
    }

    private fun buildUi() {
        val navy = 0xFF0B1530.toInt()
        val blue = 0xFF2457D6.toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 34, 22, 22)
            setBackgroundColor(navy)
        }
        fun label(s: String, size: Float = 16f) = TextView(this).apply {
            text = s; textSize = size; setTextColor(-1); setPadding(0, 10, 0, 10)
        }
        layout.addView(label("أحمد صغير فحص", 26f))
        layout.addView(label("TOYOTA AVALON 2015  •  2GR-FE"))
        status = label("الحالة: غير متصل")
        layout.addView(status)
        deviceSpinner = Spinner(this)
        layout.addView(deviceSpinner)
        fun button(s: String, action: () -> Unit) {
            layout.addView(Button(this).apply {
                text = s; setTextColor(-1); setBackgroundColor(blue); setOnClickListener { action() }
            })
        }
        button("تحديث أجهزة البلوتوث") { loadPairedDevices() }
        button("اتصال بالجهاز المحدد") { connectSelected() }
        button("فحص أكواد المحرك") { runCommand("03", "أكواد المحرك (Mode 03)") }
        button("قراءة البيانات الحية") { readLive() }
        button("قراءة رقم الهيكل VIN") { runCommand("0902", "رقم الهيكل") }
        button("مسح أكواد المحرك") {
            AlertDialog.Builder(this).setTitle("تأكيد المسح")
                .setMessage("سيتم إرسال أمر مسح أكواد OBD-II القياسية وقد يمسح بيانات مرتبطة بها.")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("مسح") { _, _ -> runCommand("04", "نتيجة مسح الأكواد") }.show()
        }
        result = label("النتائج ستظهر هنا")
        layout.addView(ScrollView(this).apply { addView(result) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(layout)
    }

    private fun loadPairedDevices() {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) { status.text = "الجهاز لا يدعم Bluetooth"; return }
            devices = adapter.bondedDevices.toList()
            val names = devices.map { "${it.name ?: "جهاز"}  •  ${it.address}" }
            deviceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
            status.text = "الأجهزة المقترنة: ${devices.size}"
        } catch (_: SecurityException) {
            status.text = "اسمح بصلاحية البلوتوث ثم حدّث الأجهزة"
        }
    }

    private fun connectSelected() {
        if (devices.isEmpty()) { status.text = "اقرن ELM327 من إعدادات البلوتوث أولاً"; return }
        val d = devices.getOrNull(deviceSpinner.selectedItemPosition) ?: return
        status.text = "جارٍ الاتصال..."
        thread {
            try {
                val s = d.createRfcommSocketToServiceRecord(spp)
                s.connect(); socket = s; input = s.inputStream; output = s.outputStream
                val init = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")
                init.forEach { command(it) }
                runOnUiThread { status.text = "متصل: ${d.name ?: d.address}" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "فشل الاتصال: ${e.message ?: "تحقق من الجهاز"}" }
            }
        }
    }

    private fun command(cmd: String): String {
        val out = output ?: throw IllegalStateException("غير متصل")
        val inp = input ?: throw IllegalStateException("غير متصل")
        out.write((cmd + "\r").toByteArray())
        out.flush()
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

    private fun runCommand(cmd: String, title: String) {
        thread {
            try {
                val answer = command(cmd)
                runOnUiThread { result.text = "$title\n\n$answer\n\nملاحظة: هذه قراءة OBD-II قياسية للمحرك، وليست فحصاً مضموناً لكل وحدات تويوتا." }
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
                    result.text = "البيانات الحية\nRPM: $rpm\nالسرعة: $speed\nحرارة سائل التبريد: $coolant\nجهد المحول: $volts\n\nالقيم الخام من المحول؛ يلزم محلل استجابات OBD لعرض القياسات رقمياً بدقة."
                }
            } catch (e: Exception) {
                runOnUiThread { result.text = "تعذر قراءة البيانات: ${e.message}" }
            }
        }
    }

    override fun onDestroy() {
        try { socket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
