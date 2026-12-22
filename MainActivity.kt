package com.ahmedsagheer.fahs

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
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
    private lateinit var log: TextView
    private lateinit var devices: Spinner
    private lateinit var listAdapter: ArrayAdapter<String>
    private val paired = mutableListOf<BluetoothDevice>()
    private val live = linkedMapOf<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); ui(); permission() }

    private fun ui() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(22, 24, 22, 18); setBackgroundColor(0xFF0B1220.toInt())
        }
        fun txt(s: String, size: Float = 15f) = TextView(this).apply {
            text = s; textSize = size; setTextColor(0xFFF4F7FB.toInt()); setPadding(0, 7, 0, 7)
        }
        page.addView(txt("أحمد صغير فحص", 25f).apply { gravity = Gravity.CENTER })
        page.addView(txt("فحص OBD2 عبر Bluetooth ELM327", 13f).apply { gravity = Gravity.CENTER; setTextColor(0xFF9FB0C5.toInt()) })
        status = txt("الحالة: غير متصل").apply { setTextColor(0xFFFFC857.toInt()) }; page.addView(status)
        devices = Spinner(this)
        listAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, mutableListOf("حدّث الأجهزة أولاً"))
        devices.adapter = listAdapter; page.addView(devices)
        fun btn(s: String, action: () -> Unit) { page.addView(Button(this).apply { text = s; setOnClickListener { action() } }) }
        btn("تحديث أجهزة البلوتوث") { loadPaired() }
        btn("اتصال بالجهاز المحدد") { connect() }
        btn("قراءة البيانات الحية") { liveData() }
        btn("قراءة أكواد الأعطال") { readCodes() }
        btn("مسح أكواد الأعطال") { confirmClear() }
        listOf("RPM", "سرعة السيارة", "حرارة المحرك", "جهد البطارية").forEach { k ->
            live[k] = txt("$k: —").apply { setTextColor(0xFF70E0C5.toInt()) }; page.addView(live[k])
        }
        page.addView(txt("سجل الفحص", 18f))
        log = txt("لم يبدأ الفحص بعد.", 13f).apply { setTextColor(0xFFD6E0EB.toInt()) }
        page.addView(ScrollView(this).apply { addView(log) }, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(txt("تنبيه: هذه نسخة تأسيسية لأوامر OBD-II القياسية. لا تضمن فحص ABS أو SRS أو جميع وحدات تويوتا ولكزس؛ ذلك يعتمد على السيارة والمحول والبروتوكولات المدعومة.", 11f).apply { setTextColor(0xFF9FB0C5.toInt()) })
        setContentView(page)
    }

    private fun permission() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), 9)
    }
    private fun allowed() = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    private fun say(s: String) { log.text = s }

    private fun loadPaired() {
        if (!allowed()) { permission(); say("امنح صلاحية الأجهزة القريبة."); return }
        val bt = BluetoothAdapter.getDefaultAdapter()
        if (bt == null || !bt.isEnabled) { say("فعّل البلوتوث أولاً."); return }
        try {
            paired.clear(); paired.addAll(bt.bondedDevices.sortedBy { it.name ?: it.address })
            listAdapter.clear()
            paired.forEach { listAdapter.add("${it.name ?: "جهاز"} — ${it.address}") }
            if (paired.isEmpty()) listAdapter.add("لا توجد أجهزة مقترنة؛ اربط ELM327 من إعدادات البلوتوث.")
            say("الأجهزة المقترنة: ${paired.size}. اختر محول ELM327.")
        } catch (_: SecurityException) { say("تعذر الوصول لأجهزة البلوتوث.") }
    }

    private fun connect() {
        if (!allowed()) { permission(); return }
        val i = devices.selectedItemPosition
        if (i !in paired.indices) { say("اختر محول ELM327 بعد تحديث القائمة."); return }
        val d = paired[i]; status.text = "الحالة: جارٍ الاتصال..."
        thread {
            try {
                socket?.close()
                val s = d.createRfcommSocketToServiceRecord(spp); s.connect()
                socket = s; input = s.inputStream; output = s.outputStream
                val response = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").joinToString("\n") { command(it) }
                runOnUiThread { status.text = "الحالة: متصل"; say("تم الاتصال بالمحول.\n$response") }
            } catch (e: Exception) { runOnUiThread { status.text = "الحالة: فشل الاتصال"; say("تعذر الاتصال: ${e.message}\nتأكد من اقتران المحول وأنه Bluetooth Classic.") } }
        }
    }

    @Synchronized private fun command(cmd: String): String {
        val out = output ?: error("غير متصل"); val ins = input ?: error("غير متصل")
        out.write((cmd + "\r").toByteArray()); out.flush()
        val b = StringBuilder(); val end = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < end) {
            while (ins.available() > 0) {
                val c = ins.read().toChar()
                if (c == '>') return b.toString().trim()
                if (c != '\r' && c != '\n') b.append(c)
            }
            Thread.sleep(20)
        }
        return b.toString().trim()
    }

    private fun liveData() = thread {
        try {
            val r = command("010C"); val s = command("010D"); val t = command("0105"); val v = command("ATRV")
            val rpm = pair(r, "410C", true)?.let { (it[0] * 256 + it[1]) / 4 }?.toString() ?: "غير متاح"
            val speed = pair(s, "410D")?.get(0)?.toString() ?: "غير متاح"
            val temp = pair(t, "4105")?.get(0)?.minus(40)?.toString() ?: "غير متاح"
            runOnUiThread {
                live["RPM"]?.text = "RPM: $rpm"
                live["سرعة السيارة"]?.text = "سرعة السيارة: $speed كم/س"
                live["حرارة المحرك"]?.text = "حرارة المحرك: $temp °C"
                live["جهد البطارية"]?.text = "جهد البطارية: $v"
                say("البيانات الحية:\nRPM: $rpm\nالسرعة: $speed كم/س\nحرارة المحرك: $temp °C\nالجهد: $v")
            }
        } catch (e: Exception) { runOnUiThread { say("فشل قراءة البيانات: ${e.message}") } }
    }

    private fun pair(raw: String, header: String, two: Boolean = false): List<Int>? {
        val x = raw.uppercase().replace(Regex("[^0-9A-F]"), ""); val p = x.indexOf(header)
        if (p < 0 || x.length < p + header.length + if (two) 4 else 2) return null
        return try {
            val a = x.substring(p + header.length, p + header.length + 2).toInt(16)
            if (two) listOf(a, x.substring(p + header.length + 2, p + header.length + 4).toInt(16)) else listOf(a)
        } catch (_: Exception) { null }
    }

    private fun readCodes() = thread {
        try { val r = command("03"); runOnUiThread { say("أكواد المحرك OBD-II (Mode 03):\n$r\n\nهذه القراءة لا تعني فحص ABS أو SRS أو جميع الوحدات.") } }
        catch (e: Exception) { runOnUiThread { say("تعذرت قراءة الأكواد: ${e.message}") } }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setTitle("مسح أكواد الأعطال")
            .setMessage("احفظ الأكواد أولاً وعالج السبب. المسح قد يحذف بيانات مهمة ويعيد ضبط جاهزية اختبارات الانبعاثات. هل تريد المتابعة؟")
            .setNegativeButton("إلغاء", null).setPositiveButton("مسح") { _, _ ->
                thread { try { val r = command("04"); runOnUiThread { say("استجابة المسح:\n$r") } }
                    catch (e: Exception) { runOnUiThread { say("تعذر المسح: ${e.message}") } } }
            }.show()
    }
    override fun onDestroy() { try { socket?.close() } catch (_: Exception) {}; super.onDestroy() }
}
