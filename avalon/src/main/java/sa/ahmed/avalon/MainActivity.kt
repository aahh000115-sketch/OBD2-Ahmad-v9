package sa.ahmed.avalon

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

class MainActivity : Activity() {
    private enum class ConnectionStage(val label: String) {
        DISCONNECTED("غير متصل"),
        BLUETOOTH_CONNECTED("Bluetooth متصل"),
        ADAPTER_INITIALIZED("تمت تهيئة ELM327"),
        OBD_PROTOCOL_DETECTED("تم اكتشاف بروتوكول OBD"),
        ECU_CONNECTED("استجاب كمبيوتر السيارة"),
        LIVE_DATA_AVAILABLE("البيانات الحية متاحة"),
        ECU_NOT_RESPONDING("لا توجد استجابة ECU"),
        ADAPTER_ERROR("خطأ في المحول"),
        PROTOCOL_ERROR("خطأ في اكتشاف البروتوكول"),
        CONNECTION_TIMEOUT("انتهت مهلة الاتصال"),
        CONNECTION_FAILED("فشل الاتصال")
    }

    companion object {
        private const val REQUEST_SAVE_CSV = 44
    }

    private data class LiveValues(
        val rpm: String,
        val speed: String,
        val coolant: String,
        val atfTemp1: String,
        val atfTemp2: String,
        val shortFuelTrimB1: String,
        val longFuelTrimB1: String,
        val shortFuelTrimB2: String,
        val longFuelTrimB2: String,
        val oxygenSensor: String,
        val ignitionTiming: String,
        val load: String,
        val throttle: String,
        val voltage: String,
        val fuelPressure: String,
        val intakeTemp: String,
        val maf: String
    )

    private data class VehicleProfile(
        val id: String,
        val displayName: String,
        val engine: String,
        val market: String,
        val protocol: String
    )

    private val vehicleProfiles = listOf(
        VehicleProfile(
            "toyota-avalon-2015",
            "Toyota Avalon 2015",
            "2GR-FE • 3.5L V6",
            "عام",
            "CAN • auto ATSP0 • 2182/0142"
        ),
        VehicleProfile(
            "toyota-hilux-2015-gcc-27-petrol",
            "Toyota Hilux 2015 • الخليج",
            "2TR-FE • 2.7L بنزين",
            "الخليج",
            "OBD-II القياسي • CAN auto"
        )
    )

    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val busy = AtomicBoolean(false)
    private val commandQueueLock = ReentrantLock(true)
    private val logging = AtomicBoolean(false)
    private val logLock = Any()
    private val logRows = mutableListOf<String>()
    private val speedHistory = ArrayDeque<Float>()
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var connected = false
    @Volatile private var bluetoothConnected = false
    @Volatile private var adapterInitialized = false
    @Volatile private var adapterSupportsCanHeaders = false
    @Volatile private var obdProtocolDetected = false
    @Volatile private var liveDataAvailable = false
    @Volatile private var connectionStage = ConnectionStage.DISCONNECTED
    @Volatile private var detectedProtocol = "لم يُكتشف بعد"
    @Volatile private var supportedPids: Set<Int> = emptySet()
    @Volatile private var lastCommand = "—"
    @Volatile private var lastResponse = "—"
    @Volatile private var connectionFailure = "لم يبدأ الاتصال"
    @Volatile private var connectionAttempts = 0
    private var automaticReconnectUsed = false
    @Volatile private var reconnectAfterOperation = false
    private val rawConnectionLog = ArrayDeque<String>()
    private var pairedDevices: List<BluetoothDevice> = emptyList()

    private lateinit var status: TextView
    private lateinit var deviceSpinner: Spinner
    private lateinit var refreshButton: Button
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button
    private lateinit var loggingButton: Button
    private lateinit var exportButton: Button
    private lateinit var gpsButton: Button
    private lateinit var gpsSpeedDisplay: TextView
    private lateinit var vehicleSpinner: Spinner
    private lateinit var vehicleHeader: TextView
    private lateinit var vehicleDetails: TextView
    private lateinit var vehicleProtocol: TextView
    private lateinit var connectionDiagnostics: TextView
    private lateinit var rawLogView: TextView
    private lateinit var dashboardGrid: LinearLayout
    private lateinit var speedChart: SpeedChart
    private lateinit var screenHost: FrameLayout
    private val screenPages = mutableListOf<View>()
    private val navButtons = mutableListOf<TextView>()
    private val resultViews = mutableListOf<TextView>()
    private val operationButtons = mutableListOf<Button>()
    private val canHeaderOperationButtons = mutableSetOf<Button>()
    private val metricViews = mutableMapOf<String, TextView>()
    private val metricTiles = mutableMapOf<String, View>()
    private val gaugeViews = mutableMapOf<String, AnalogGauge>()
    private val selectedMetrics = linkedSetOf(
        "rpm", "speed", "coolant", "fuelPressure", "intakeTemp", "voltage"
    )
    private var locationManager: LocationManager? = null
    private var gpsListener: LocationListener? = null
    @Volatile private var gpsTracking = false
    @Volatile private var gpsSpeedKph: Float? = null
    private var selectedVehicle = vehicleProfiles.first()

    private val backgroundColor = Color.rgb(7, 14, 27)
    private val panelColor = Color.rgb(16, 27, 45)
    private val raisedColor = Color.rgb(25, 40, 64)
    private val blue = Color.rgb(46, 99, 233)
    private val mint = Color.rgb(86, 134, 255)
    private val muted = Color.rgb(153, 171, 187)
    private val white = Color.rgb(241, 247, 250)
    private val gold = Color.rgb(245, 197, 24)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        val savedVehicleId = getSharedPreferences("vehicle", MODE_PRIVATE)
            .getString("profile_id", vehicleProfiles.first().id)
        selectedVehicle = vehicleProfiles.firstOrNull { it.id == savedVehicleId }
            ?: vehicleProfiles.first()
        getSharedPreferences("dashboard", MODE_PRIVATE)
            .getStringSet("metrics", null)
            ?.let {
                selectedMetrics.clear()
                selectedMetrics.addAll(it)
            }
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
        setPadding(dp(17), dp(16), dp(17), dp(16))
        background = rounded(panelColor)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(14)
        }
    }

    private fun actionButton(
        label: String,
        primary: Boolean = false,
        action: () -> Unit
    ) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) Color.rgb(7, 31, 27) else white)
        background = RippleDrawable(
            ColorStateList.valueOf(Color.argb(36, 255, 255, 255)),
            rounded(if (primary) blue else raisedColor, 14),
            null
        )
        stateListAnimator = null
        setPadding(dp(14), dp(4), dp(14), dp(4))
        layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply {
            topMargin = dp(7)
        }
        setOnClickListener { action() }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(backgroundColor)
        }
        root.addView(buildHeader())

        screenHost = FrameLayout(this)
        root.addView(screenHost, LinearLayout.LayoutParams(-1, 0, 1f))
        screenPages.addAll(
            listOf(
                buildDashboardPage(),
                buildDiagnosticsPage(),
                buildConnectionPage()
            )
        )
        root.addView(buildBottomNavigation())
        setContentView(root)
        showScreen(0)
        updateControls()
        updateConnectionDiagnostics()
    }

    private fun buildHeader(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(2), dp(4), dp(2), dp(12))

        val appMark = text("A", 18f, white, true).apply {
            gravity = Gravity.CENTER
            background = rounded(blue, 15)
        }
        addView(appMark, LinearLayout.LayoutParams(dp(46), dp(46)))

        val titleColumn = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, dp(8), 0)
            addView(text("احمد حاضري obd2", 19f, white, true))
            vehicleHeader = text("OBD2", 10f, muted, true)
            addView(vehicleHeader)
            updateVehicleLabels()
        }
        addView(titleColumn, LinearLayout.LayoutParams(0, -2, 1f))

        status = text("غير متصل", 10f, Color.rgb(255, 193, 103), true).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(52, 43, 29), 18)
            setPadding(dp(11), dp(8), dp(11), dp(8))
        }
        addView(status)
    }

    private fun pageColumn() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(0, dp(4), 0, dp(14))
    }

    private fun scrollPage(content: View) = ScrollView(this).apply {
        clipToPadding = false
        isFillViewport = false
        addView(content)
    }

    private fun buildDashboardPage(): View {
        val page = pageColumn()

        val speedCard = card().apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(21, 54, 60), Color.rgb(19, 34, 47))
            ).apply { cornerRadius = dp(24).toFloat() }
        }
        speedCard.addView(text("عداد السرعة GPS", 13f, muted, true))
        gpsSpeedDisplay = text("—", 42f, mint, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        }
        speedCard.addView(gpsSpeedDisplay)
        speedCard.addView(text("كم/س  •  قراءة مستقلة عن المحول", 11f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(5))
        })
        gpsButton = actionButton("بدء عداد GPS") { toggleGpsTracking() }
        speedCard.addView(gpsButton)
        page.addView(speedCard)

        val liveCard = card()
        liveCard.addView(text("لوحة البيانات الحية", 16f, white, true))
        liveCard.addView(text("عدادات حقيقية — تظهر بعد القراءة من المحول", 11f, muted))
        val firstGaugeRow = gaugeRow(
            gauge("coolant", "سائل التبريد", "°C", 0f, 130f, mint),
            gauge("rpm", "دوران المحرك", "RPM", 0f, 7000f, Color.rgb(239, 68, 68))
        )
        val secondGaugeRow = gaugeRow(
            gauge("throttle", "وضعية الخانق", "%", 0f, 100f, Color.rgb(239, 68, 68)),
            gauge("voltage", "جهد وحدة التحكم", "V", 9f, 16f, gold)
        )
        liveCard.addView(firstGaugeRow)
        liveCard.addView(secondGaugeRow)
        liveCard.addView(text("بيانات إضافية", 13f, white, true).apply {
            setPadding(0, dp(12), 0, dp(2))
        })
        dashboardGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        metric("rpm", "دورات المحرك", "RPM")
        metric("speed", "سرعة السيارة", "كم/س")
        metric("coolant", "حرارة المحرك", "°C")
        metric("atf1", "زيت القير — حساس 1", "°C")
        metric("atf2", "زيت القير — المحول", "°C")
        metric("stftB1", "تصحيح وقود قصير B1", "%")
        metric("ltftB1", "تصحيح وقود طويل B1", "%")
        metric("stftB2", "تصحيح وقود قصير B2", "%")
        metric("ltftB2", "تصحيح وقود طويل B2", "%")
        metric("oxygen", "حساس الأكسجين B1S1", "V / %")
        metric("ignition", "توقيت الإشعال", "°")
        metric("load", "حمل المحرك", "%")
        metric("throttle", "فتحة الخانق", "%")
        metric("voltage", "جهد وحدة التحكم", "V")
        metric("fuelPressure", "ضغط الوقود", "kPa")
        metric("intakeTemp", "حرارة هواء السحب", "°C")
        metric("maf", "تدفق الهواء MAF", "g/s")
        metric("gpsSpeed", "سرعة GPS", "كم/س")
        renderDashboard()
        liveCard.addView(dashboardGrid)
        liveCard.addView(actionButton("تخصيص العدادات") { customizeDashboard() })
        page.addView(liveCard)

        val chartCard = card()
        chartCard.addView(text("اتجاه السرعة", 15f, white, true))
        chartCard.addView(text("آخر 30 قراءة", 11f, muted))
        speedChart = SpeedChart()
        chartCard.addView(speedChart, LinearLayout.LayoutParams(-1, dp(130)))
        page.addView(chartCard)

        val actions = card()
        actions.addView(text("إجراءات سريعة", 15f, white, true))
        val liveButton = actionButton("تحديث البيانات الحية", true) { readLive() }
        operationButtons.add(liveButton)
        actions.addView(liveButton)
        loggingButton = actionButton("بدء تسجيل البيانات") { toggleLogging() }
        actions.addView(loggingButton)
        exportButton = actionButton("تصدير سجل CSV") { exportLog() }
        actions.addView(exportButton)
        page.addView(actions)
        page.addView(resultPanel())

        return scrollPage(page)
    }

    private fun updateVehicleLabels() {
        if (::vehicleHeader.isInitialized) {
            vehicleHeader.text =
                "OBD2 • ${selectedVehicle.displayName} • ${selectedVehicle.market}"
        }
        if (::vehicleDetails.isInitialized) {
            vehicleDetails.text = selectedVehicle.engine
        }
        if (::vehicleProtocol.isInitialized) {
            vehicleProtocol.text = selectedVehicle.protocol
        }
    }

    private fun buildDiagnosticsPage(): View {
        val page = pageColumn()
        val intro = card()
        intro.addView(text("مركز الفحص", 20f, white, true))
        intro.addView(text("تشخيص OBD-II القياسي عبر ELM327", 12f, muted))
        page.addView(intro)

        val dtcCard = card()
        dtcCard.addView(text("الأكواد والأعطال", 15f, white, true))
        addOperationButton(dtcCard, "فحص الأكواد المخزنة", true, requiresCanHeader = true) {
            readCodes()
        }
        addOperationPair(
            dtcCard,
            "الأكواد المعلّقة",
            { readDtcMode("07", "47", "الأكواد المعلّقة") },
            "الأكواد الدائمة",
            { readDtcMode("0A", "4A", "الأكواد الدائمة") },
            requiresCanHeader = true
        )
        addOperationButton(dtcCard, "مسح أكواد المحرك", false, requiresCanHeader = true) {
            confirmClear()
        }
        if (selectedVehicle.id == "toyota-avalon-2015") {
            dtcCard.addView(text("Toyota Enhanced DTC • قراءة فقط", 12f, mint, true).apply {
                setPadding(0, dp(10), 0, dp(3))
            })
            addOperationPair(
                dtcCard,
                "المحرك 7E0",
                { readEnhancedDtc("ECM • المحرك", "7E0", "7E8", "1902AF") },
                "ABS / VSC",
                { readEnhancedDtc("ABS / VSC", "7B0", "7B8", "1902FF") },
                requiresCanHeader = true
            )
            addOperationPair(
                dtcCard,
                "SRS • الوسائد",
                { readEnhancedDtc("SRS • الوسائد", "780", "788", "1902FF") },
                "المكيف",
                { readEnhancedDtc("نظام التكييف", "7C4", "7CC", "1902FF") },
                requiresCanHeader = true
            )
        }
        page.addView(dtcCard)

        val testsCard = card()
        testsCard.addView(text("الفحوصات والمعلومات", 15f, white, true))
        addOperationPair(
            testsCard,
            "إطار التجميد",
            { readFreezeFrame() },
            "مراقبة الانبعاثات",
            { readMonitorTests() }
        )
        addOperationPair(
            testsCard,
            "جاهزية الانبعاثات",
            { readReadiness() },
            "رقم الهيكل VIN",
            { readVin() }
        )
        page.addView(testsCard)

        val systems = card()
        systems.addView(text("تغطية الأنظمة", 15f, white, true))
        systems.addView(text(
            "اكتشاف ECU يقتصر على الاستجابات الفعلية والعناوين الموثقة لهذا الملف.",
            11f,
            muted
        ))
        if (selectedVehicle.id == "toyota-avalon-2015") {
            addOperationButton(
                systems,
                "اكتشاف الوحدات ذات العناوين الموثقة",
                false,
                requiresCanHeader = true
            ) {
                discoverKnownEcus()
            }
            systems.addView(text(
                "المتاح للتحقق: ECM عبر 7E0/7E8، ABS/VSC وSRS والتكييف بالعناوين المدخلة. " +
                    "لن يُرسل أي طلب لوحدة لا يتوفر لها عنوان موثق.",
                11f,
                muted
            ))
        }
        systemRow(systems, "ECM • المحرك والانبعاثات", "مدعوم قياسيًا", mint)
        systemRow(systems, "ECT • ناقل الحركة", "العنوان غير موثق", muted)
        systemRow(systems, "ABS / VSC • الفرامل والثبات", "يتطلب تحقق استجابة", muted)
        systemRow(systems, "SRS • الوسائد الهوائية", "يتطلب تحقق استجابة", muted)
        systemRow(systems, "Body / A-C • البودي والمكيف", "المكيف فقط: يتطلب تحقق", muted)
        page.addView(systems)

        page.addView(resultPanel())
        return scrollPage(page)
    }

    private fun buildConnectionPage(): View {
        val page = pageColumn()
        val connection = card()
        connection.addView(text("الاتصال بالمحول", 20f, white, true))
        connection.addView(text("Bluetooth Classic  •  ELM327 SPP", 12f, muted))
        deviceSpinner = Spinner(this).apply {
            background = rounded(raisedColor, 13)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        connection.addView(deviceSpinner, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(12)
        })
        refreshButton = actionButton("تحديث الأجهزة المقترنة") { loadPairedDevices() }
        connectButton = actionButton("اتصال بالمحول", true) { connectSelected() }
        disconnectButton = actionButton("قطع الاتصال") { disconnect() }
        connection.addView(refreshButton)
        connection.addView(connectButton)
        connection.addView(disconnectButton)
        connection.addView(text("تشخيص الاتصال", 15f, white, true).apply {
            setPadding(0, dp(14), 0, dp(4))
        })
        connectionDiagnostics = text("", 11f, muted).apply { setTextIsSelectable(true) }
        connection.addView(connectionDiagnostics)
        rawLogView = text("لا يوجد سجل أوامر بعد.", 10f, muted).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            maxLines = 12
            ellipsize = android.text.TextUtils.TruncateAt.END
            background = rounded(Color.rgb(8, 14, 24), 12)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        connection.addView(rawLogView, LinearLayout.LayoutParams(-1, dp(160)).apply {
            topMargin = dp(8)
        })
        page.addView(connection)

        val vehicle = card()
        vehicle.addView(text("ملف المركبة", 15f, white, true))
        vehicleSpinner = Spinner(this).apply {
            background = rounded(raisedColor, 13)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                vehicleProfiles.map { it.displayName }
            )
            setSelection(vehicleProfiles.indexOf(selectedVehicle))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    val profile = vehicleProfiles.getOrNull(position) ?: return
                    if (selectedVehicle.id == profile.id) return
                    selectedVehicle = profile
                    getSharedPreferences("vehicle", MODE_PRIVATE).edit()
                        .putString("profile_id", profile.id)
                        .apply()
                    updateVehicleLabels()
                    showResult(
                        "ملف المركبة",
                        "${profile.displayName}\n${profile.engine}\n\n" +
                            "اختيار الملف لا يفعّل أنظمة أو بروتوكولات خاصة غير مدعومة."
                    )
                }
            }
        }
        vehicle.addView(vehicleSpinner, LinearLayout.LayoutParams(-1, dp(52)))
        vehicleDetails = text("", 12f, mint, true)
        vehicle.addView(vehicleDetails)
        vehicle.addView(text("تحديد الملف للعرض؛ الاتصال يستخدم اكتشاف بروتوكول OBD-II تلقائيًا.", 11f, muted))
        vehicleProtocol = text("", 11f, muted)
        vehicle.addView(vehicleProtocol)
        page.addView(vehicle)
        page.addView(resultPanel())

        page.addView(text(
            "الفحص القياسي لا يغطي كل وحدات تويوتا. احفظ الأكواد قبل مسحها، فالمسح لا يعالج سبب العطل.",
            11f,
            muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(12))
        })
        return scrollPage(page)
    }

    private fun resultPanel(): View {
        val panel = card()
        panel.addView(text("آخر نتيجة", 14f, white, true))
        val output = text("اتصل بالمحول ثم ابدأ الفحص.", 12f, muted).apply {
            setPadding(0, dp(8), 0, dp(2))
        }
        resultViews.add(output)
        panel.addView(output)
        return panel
    }

    private fun buildBottomNavigation(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        gravity = Gravity.CENTER
        background = rounded(panelColor, 19)
        setPadding(dp(5), dp(5), dp(5), dp(5))
        val items = listOf(
            Triple("⌂", "الرئيسية", 0),
            Triple("◉", "الفحص", 1),
            Triple("↔", "الاتصال", 2)
        )
        items.forEach { (icon, label, index) ->
            val item = text("$icon\n$label", 10f, muted, true).apply {
                gravity = Gravity.CENTER
                isSingleLine = false
                contentDescription = label
                background = rounded(Color.TRANSPARENT, 15)
                setOnClickListener { showScreen(index) }
            }
            navButtons.add(item)
            addView(item, LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
        }
    }

    private fun showScreen(index: Int) {
        if (index !in screenPages.indices) return
        screenHost.removeAllViews()
        screenHost.addView(
            screenPages[index],
            FrameLayout.LayoutParams(-1, -1)
        )
        navButtons.forEachIndexed { buttonIndex, button ->
            val active = buttonIndex == index
            button.setTextColor(if (active) mint else muted)
            button.background = rounded(
                if (active) Color.rgb(28, 52, 58) else Color.TRANSPARENT,
                15
            )
        }
        if (index == 2) updateConnectionDiagnostics()
    }

    private fun setConnectionStage(stage: ConnectionStage, failure: String? = null) {
        connectionStage = stage
        if (failure != null) connectionFailure = failure
        runOnUiThread {
            if (::status.isInitialized) {
                val color = when (stage) {
                    ConnectionStage.LIVE_DATA_AVAILABLE,
                    ConnectionStage.ECU_CONNECTED,
                    ConnectionStage.OBD_PROTOCOL_DETECTED,
                    ConnectionStage.ADAPTER_INITIALIZED -> mint
                    ConnectionStage.CONNECTION_FAILED -> Color.rgb(255, 125, 125)
                    ConnectionStage.ECU_NOT_RESPONDING,
                    ConnectionStage.ADAPTER_ERROR,
                    ConnectionStage.PROTOCOL_ERROR,
                    ConnectionStage.CONNECTION_TIMEOUT -> Color.rgb(255, 125, 125)
                    ConnectionStage.BLUETOOTH_CONNECTED -> Color.rgb(255, 193, 103)
                    ConnectionStage.DISCONNECTED -> Color.rgb(255, 193, 103)
                }
                setStatus("● ${stage.label}", color)
            }
            updateConnectionDiagnostics()
        }
    }

    private fun recordRawExchange(
        command: String,
        response: String,
        elapsedMs: Long = 0,
        promptReceived: Boolean = false
    ) {
        lastCommand = command
        lastResponse = response.ifBlank { "(لا يوجد رد)" }
        synchronized(rawConnectionLog) {
            rawConnectionLog.addLast(
                "[${timeNow()} • ${elapsedMs}ms] > $command\n" +
                    "${lastResponse.trim()}${if (promptReceived) "\n[ELM prompt >]" else ""}"
            )
            while (rawConnectionLog.size > 30) rawConnectionLog.removeFirst()
        }
        if (::connectionDiagnostics.isInitialized) {
            runOnUiThread { updateConnectionDiagnostics() }
        }
    }

    private fun updateConnectionDiagnostics() {
        if (!::connectionDiagnostics.isInitialized || !::rawLogView.isInitialized) return
        connectionDiagnostics.text = listOf(
            "الحالة: ${connectionStage.label}",
            "Bluetooth: ${if (bluetoothConnected) "متصل" else "غير متصل"}",
            "تهيئة ELM327: ${if (adapterInitialized) "مكتملة" else "غير مكتملة"}",
            "رؤوس CAN/مرشح الرد: ${
                if (adapterSupportsCanHeaders) "متاحة" else "غير متاحة أو لم تُثبت"
            }",
            "بروتوكول OBD: ${if (obdProtocolDetected) detectedProtocol else "لم يُكتشف"}",
            "استجابة ECU: ${if (connected) "تم التحقق من Mode 01 PID 00" else "غير متصلة"}",
            "بيانات حية: ${if (liveDataAvailable) "استجابة PID صالحة" else "لم تُتحقق بعد"}",
            "PIDs التي أعلن ECU دعمها: ${
                supportedPids.sorted().joinToString(", ") { "%02X".format(Locale.US, it) }
                    .ifBlank { "لم تُكتشف" }
            }",
            "التحقق من PID يسبق القراءة؛ NO DATA/الرد غير الصحيح لا يُحسب نجاحًا.",
            "محاولات الاتصال: $connectionAttempts",
            "آخر أمر: $lastCommand",
            "آخر رد خام: ${lastResponse.trim().ifBlank { "—" }}",
            "سبب الفشل: $connectionFailure"
        ).joinToString("\n")
        val log = synchronized(rawConnectionLog) {
            rawConnectionLog.toList().takeLast(12).joinToString("\n\n")
        }
        rawLogView.text = log.ifBlank { "لا يوجد سجل أوامر بعد." }
    }

    private fun addOperationPair(
        parent: LinearLayout,
        firstLabel: String,
        firstAction: () -> Unit,
        secondLabel: String,
        secondAction: () -> Unit,
        requiresCanHeader: Boolean = false
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        listOf(firstLabel to firstAction, secondLabel to secondAction)
            .forEachIndexed { index, (label, action) ->
                val button = actionButton(label, false, action).also {
                    operationButtons.add(it)
                    if (requiresCanHeader) canHeaderOperationButtons.add(it)
                    it.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                        topMargin = dp(7)
                        if (index == 0) marginEnd = dp(5) else marginStart = dp(5)
                    }
                }
                row.addView(button)
            }
        parent.addView(row)
    }

    private fun metric(key: String, title: String, unit: String): LinearLayout {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(10))
            background = rounded(raisedColor, 16)
        }
        tile.addView(text(title, 11f, muted))
        val value = text("—", 22f, mint, true).apply { tag = title }
        metricViews[key] = value
        tile.addView(value)
        tile.addView(text(unit, 10f, muted))
        metricTiles[key] = tile
        return tile
    }

    private fun gaugeRow(first: View, second: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        addView(first, LinearLayout.LayoutParams(0, dp(158), 1f).apply {
            marginEnd = dp(5)
            topMargin = dp(10)
        })
        addView(second, LinearLayout.LayoutParams(0, dp(158), 1f).apply {
            marginStart = dp(5)
            topMargin = dp(10)
        })
    }

    private fun gauge(
        key: String,
        title: String,
        unit: String,
        minimum: Float,
        maximum: Float,
        accent: Int
    ): View = AnalogGauge(title, unit, minimum, maximum, accent).also {
        gaugeViews[key] = it
        it.contentDescription = "$title، لا توجد قراءة بعد"
    }

    private inner class AnalogGauge(
        private val label: String,
        private val unit: String,
        private val minimum: Float,
        private val maximum: Float,
        private val accent: Int
    ) : View(this@MainActivity) {
        private var reading: Float? = null
        private val arcBounds = RectF()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(49, 50, 55)
            style = Paint.Style.STROKE
            strokeWidth = dp(5).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = white
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = dp(5).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
        }

        init {
            background = rounded(panelColor, 20)
        }

        fun setReading(value: Float?) {
            reading = value?.takeIf { it.isFinite() }
            contentDescription = "$label: ${formattedValue() ?: "غير متاح"} $unit"
            invalidate()
        }

        private fun formattedValue(): String? = reading?.let {
            if (unit == "V") "%.1f".format(Locale.US, it)
            else it.toInt().toString()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val centerX = width / 2f
            val centerY = height * 0.57f
            val radius = minOf(width * 0.31f, height * 0.31f)
            labelPaint.textSize = dp(11).toFloat()
            canvas.drawText(label, centerX, dp(20).toFloat(), labelPaint)
            arcBounds.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
            canvas.drawArc(arcBounds, 135f, 270f, false, trackPaint)

            reading?.let { value ->
                val normalized = ((value - minimum) / (maximum - minimum)).coerceIn(0f, 1f)
                canvas.drawArc(arcBounds, 135f, 270f * normalized, false, arcPaint)
                val angle = Math.toRadians((135f + 270f * normalized).toDouble())
                val needleLength = radius * 0.76f
                canvas.drawLine(
                    centerX,
                    centerY,
                    centerX + (kotlin.math.cos(angle) * needleLength).toFloat(),
                    centerY + (kotlin.math.sin(angle) * needleLength).toFloat(),
                    needlePaint
                )
            }

            canvas.drawCircle(centerX, centerY, dp(4).toFloat(), arcPaint)
            valuePaint.textSize = dp(18).toFloat()
            canvas.drawText(formattedValue() ?: "—", centerX, centerY + dp(28), valuePaint)
            labelPaint.textSize = dp(9).toFloat()
            canvas.drawText(unit, centerX, centerY + dp(44), labelPaint)
        }
    }

    private fun renderDashboard() {
        dashboardGrid.removeAllViews()
        metricTiles.values.forEach { tile ->
            (tile.parent as? ViewGroup)?.removeView(tile)
        }
        val visible = selectedMetrics.mapNotNull { metricTiles[it] }
        visible.chunked(2).forEach { row ->
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            row.forEachIndexed { index, tile ->
                container.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index == 0) marginEnd = dp(6) else marginStart = dp(6)
                    topMargin = dp(8)
                })
            }
            if (row.size == 1) {
                container.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            dashboardGrid.addView(container)
        }
    }

    @Synchronized
    private fun addSpeedSample(value: Float) {
        speedHistory.addLast(value)
        while (speedHistory.size > 30) speedHistory.removeFirst()
        if (::speedChart.isInitialized) speedChart.invalidate()
    }

    private inner class SpeedChart : View(this@MainActivity) {
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(56, 72, 101)
            strokeWidth = dp(1).toFloat()
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mint
            strokeWidth = dp(3).toFloat()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = dp(10).toFloat()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val left = dp(32).toFloat()
            val right = width - dp(8).toFloat()
            val top = dp(10).toFloat()
            val bottom = height - dp(18).toFloat()
            if (right <= left || bottom <= top) return

            for (step in 0..3) {
                val y = top + (bottom - top) * step / 3f
                canvas.drawLine(left, y, right, y, gridPaint)
            }

            val samples = synchronized(this@MainActivity) { speedHistory.toList() }
            if (samples.isEmpty()) {
                canvas.drawText("ابدأ قراءة البيانات أو سجل الرحلة لعرض الرسم", left, height / 2f, labelPaint)
                return
            }

            val maxSpeed = maxOf(40f, (samples.maxOrNull() ?: 40f) * 1.2f)
            canvas.drawText("${maxSpeed.toInt()} كم/س", 0f, top + dp(4), labelPaint)
            val path = Path()
            samples.forEachIndexed { index, speed ->
                val x = if (samples.size == 1) right else
                    left + (right - left) * index / (samples.size - 1).toFloat()
                val y = bottom - (speed.coerceIn(0f, maxSpeed) / maxSpeed) * (bottom - top)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)
        }
    }

    private fun customizeDashboard() {
        val keys = metricTiles.keys.toList()
        val labels = keys.map { key -> metricViews[key]?.tag as? String ?: key }.toTypedArray()
        val staged = selectedMetrics.toMutableSet()
        val checked = BooleanArray(keys.size) { staged.contains(keys[it]) }
        AlertDialog.Builder(this)
            .setTitle("اختر العدادات الظاهرة")
            .setMultiChoiceItems(labels, checked) { _, index, isChecked ->
                if (isChecked) staged.add(keys[index]) else staged.remove(keys[index])
            }
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ") { _, _ ->
                if (staged.isEmpty()) staged.add("speed")
                selectedMetrics.clear()
                selectedMetrics.addAll(staged)
                getSharedPreferences("dashboard", MODE_PRIVATE).edit()
                    .putStringSet("metrics", selectedMetrics.toSet())
                    .apply()
                renderDashboard()
            }
            .show()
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
        requiresCanHeader: Boolean = false,
        action: () -> Unit
    ) {
        val button = actionButton(label, primary, action)
        operationButtons.add(button)
        if (requiresCanHeader) canHeaderOperationButtons.add(button)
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
        } else if (requestCode == 8) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            ) {
                startGpsTracking()
            } else {
                showResult("عداد GPS", "يلزم السماح بصلاحية الموقع الدقيق لقياس السرعة.")
            }
        }
    }

    private fun toggleGpsTracking() {
        if (gpsTracking) {
            stopGpsTracking()
            return
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                8
            )
            return
        }
        startGpsTracking()
    }

    private fun startGpsTracking() {
        try {
            val manager = getSystemService(LOCATION_SERVICE) as LocationManager
            if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                showResult("عداد GPS", "فعّل خدمات الموقع وGPS من إعدادات الهاتف ثم حاول مجددًا.")
                return
            }
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (!location.hasSpeed()) return
                    val speed = (location.speed * 3.6f).coerceAtLeast(0f)
                    gpsSpeedKph = speed
                    metricViews["gpsSpeed"]?.text = "%.1f".format(Locale.getDefault(), speed)
                    gpsSpeedDisplay.text = "%.1f".format(Locale.getDefault(), speed)
                    addSpeedSample(speed)
                }

                @Deprecated("Deprecated in Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) {
                    runOnUiThread {
                        gpsSpeedDisplay.text = gpsSpeedKph
                            ?.let { "%.1f".format(Locale.getDefault(), it) } ?: "—"
                    }
                }
            }
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                1000L,
                0f,
                listener,
                mainLooper
            )
            locationManager = manager
            gpsListener = listener
            gpsTracking = true
            gpsButton.text = "إيقاف عداد سرعة GPS"
            showResult("عداد GPS", "بدأ قياس السرعة من GPS. استخدمه بأمان ولا تراقب الشاشة أثناء القيادة.")
        } catch (_: SecurityException) {
            showResult("عداد GPS", "تعذر الوصول للموقع. تحقق من صلاحيات التطبيق.")
        } catch (error: Exception) {
            showResult("عداد GPS", error.message ?: "تعذر بدء GPS.")
        }
    }

    private fun stopGpsTracking() {
        try {
            gpsListener?.let { locationManager?.removeUpdates(it) }
        } catch (_: SecurityException) {
        } finally {
            gpsListener = null
            locationManager = null
            gpsTracking = false
            gpsButton.text = "بدء عداد سرعة GPS"
            gpsSpeedDisplay.text = gpsSpeedKph
                ?.let { "%.1f".format(Locale.getDefault(), it) } ?: "—"
        }
    }

    // Keep GPS tracking active while a diagnostic operation runs.
    // The user can stop it explicitly with the same GPS button.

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

    private fun connectSelected(automatic: Boolean = false) {
        if (!hasBluetoothPermission()) return
        if (!automatic) automaticReconnectUsed = false
        if (bluetoothConnected) {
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

        connected = false
        bluetoothConnected = false
        adapterInitialized = false
        adapterSupportsCanHeaders = false
        obdProtocolDetected = false
        liveDataAvailable = false
        detectedProtocol = "لم يُكتشف بعد"
        supportedPids = emptySet()
        connectionFailure = "جارٍ بدء الاتصال"
        connectionAttempts = 0
        synchronized(rawConnectionLog) { rawConnectionLog.clear() }
        setStatus("● جارٍ الاتصال عبر Bluetooth...", Color.rgb(112, 157, 255))
        updateConnectionDiagnostics()
        updateControls()
        thread {
            var lastError: Exception? = null
            try {
                for (attempt in 1..2) {
                    connectionAttempts = attempt
                    runOnUiThread { updateConnectionDiagnostics() }
                    var newSocket: BluetoothSocket? = null
                    try {
                        newSocket = device.createRfcommSocketToServiceRecord(spp)
                        newSocket.connect()
                        socket = newSocket
                        input = newSocket.inputStream
                        output = newSocket.outputStream
                        bluetoothConnected = true
                        setConnectionStage(ConnectionStage.BLUETOOTH_CONNECTED)

                        initializeElm(if (attempt == 1) "0" else "6")
                        adapterInitialized = true
                        setConnectionStage(ConnectionStage.ADAPTER_INITIALIZED)

                        val supportedResponse = command("0100", 5000)
                        val pid00 = pidBytes(supportedResponse, 0x00, 4)
                        if (pid00 == null) {
                            throw IOException(
                                "المحول مهيأ لكن لم تصل استجابة ECU صحيحة لـ 0100: " +
                                    supportedResponse.trim()
                            )
                        }

                        discoverSupportedPids(supportedResponse)
                        val protocolName = command("ATDP", 2500).trim()
                        val protocolNumber = command("ATDPN", 2500).trim()
                        if (isElmFailure(protocolName) || isElmFailure(protocolNumber) ||
                            protocolNumber.isBlank() || protocolNumber == "A0" || protocolNumber == "0"
                        ) {
                            throw IOException(
                                "استجاب ECU لكن تعذر تحديد البروتوكول: " +
                                    "${protocolName.ifBlank { "بدون رد" }} / " +
                                    protocolNumber.ifBlank { "بدون رد" }
                            )
                        }
                        detectedProtocol =
                            "$protocolName • ${describeProtocol(protocolNumber)} (ATDPN $protocolNumber)"
                        obdProtocolDetected = true
                        setConnectionStage(ConnectionStage.OBD_PROTOCOL_DETECTED)

                        connected = true
                        setConnectionStage(ConnectionStage.ECU_CONNECTED)
                        val rpmOk = probeSupportedPid("010C", 0x0C, 2)
                        val speedOk = probeSupportedPid("010D", 0x0D, 1)
                        val coolantOk = probeSupportedPid("0105", 0x05, 1)
                        probeSupportedPid("0101", 0x01, 4)
                        probeSupportedPid("010F", 0x0F, 1)
                        probeSupportedPid("0110", 0x10, 2)
                        probeSupportedPid("0111", 0x11, 1)
                        if (0x42 in supportedPids) probeSupportedPid("0142", 0x42, 2)
                        liveDataAvailable = rpmOk || speedOk || coolantOk
                        if (automatic) automaticReconnectUsed = true
                        val unavailableTests = buildList {
                            if (!rpmOk) add("RPM")
                            if (!speedOk) add("السرعة")
                            if (!coolantOk) add("حرارة سائل التبريد")
                        }
                        connectionFailure = when {
                            unavailableTests.isEmpty() -> "لا يوجد"
                            liveDataAvailable -> "استجاب ECU؛ لم تتوفر بعض PIDs: ${unavailableTests.joinToString()}"
                            else -> "استجاب ECU لـ 0100 لكن لم تتوفر PIDs: ${unavailableTests.joinToString()}."
                        }
                        setConnectionStage(
                            if (liveDataAvailable) ConnectionStage.LIVE_DATA_AVAILABLE
                            else ConnectionStage.ECU_CONNECTED,
                            connectionFailure
                        )
                        runOnUiThread {
                            val tests = listOf(
                                "RPM ${if (rpmOk) "✓" else "غير مدعوم/لا رد"}",
                                "السرعة ${if (speedOk) "✓" else "غير مدعومة/لا رد"}",
                                "الحرارة ${if (coolantOk) "✓" else "غير مدعومة/لا رد"}"
                            ).joinToString("\n")
                            showResult(
                                "اتصال ECU تم التحقق منه",
                                "محول ELM327 جاهز؛ استجابة 0100 صحيحة.\n" +
                                    "البروتوكول: $detectedProtocol\n$tests"
                            )
                        }
                        return@thread
                    } catch (error: Exception) {
                        lastError = error
                        try {
                            newSocket?.close()
                        } catch (_: IOException) {
                        }
                        connected = false
                        bluetoothConnected = false
                        adapterInitialized = false
                        adapterSupportsCanHeaders = false
                        obdProtocolDetected = false
                        liveDataAvailable = false
                        socket = null
                        input = null
                        output = null
                        if (attempt < 2) Thread.sleep(350)
                    }
                }
            } catch (error: Exception) {
                lastError = error
            } finally {
                val message = lastError?.message ?: "تعذر فتح اتصال Bluetooth."
                connectionFailure = message
                if (!connected) {
                    val failedStage = when {
                        message.contains("مهلة", ignoreCase = true) ->
                            ConnectionStage.CONNECTION_TIMEOUT
                        message.contains("بروتوكول", ignoreCase = true) ->
                            ConnectionStage.PROTOCOL_ERROR
                        message.contains("تهيئة ELM", ignoreCase = true) ->
                            ConnectionStage.ADAPTER_ERROR
                        else -> ConnectionStage.ECU_NOT_RESPONDING
                    }
                    setConnectionStage(failedStage, message)
                }
                if (!connected) {
                    runOnUiThread {
                        showResult(
                            "فشل اتصال ECU",
                            "$message\n\nBluetooth وحده لا يعني اتصالًا بكمبيوتر السيارة. " +
                                "تحقق من المحول، وضع المفتاح، توافق البروتوكول، وجهد البطارية."
                        )
                    }
                }
                busy.set(false)
                runOnUiThread { updateControls() }
            }
        }
    }

    private fun disconnect() {
        if (!bluetoothConnected) return
        try {
            socket?.close()
        } catch (_: IOException) {
        } finally {
            connected = false
            bluetoothConnected = false
            adapterInitialized = false
            adapterSupportsCanHeaders = false
            obdProtocolDetected = false
            liveDataAvailable = false
            detectedProtocol = "لم يُكتشف بعد"
            supportedPids = emptySet()
            connectionFailure = "تم قطع الاتصال يدويًا"
            socket = null
            input = null
            output = null
            setConnectionStage(ConnectionStage.DISCONNECTED, connectionFailure)
            showResult("الاتصال", "تم قطع الاتصال بالمحول.")
            updateControls()
        }
    }

    private fun initializeElm(protocolPreset: String) {
        val initCommands = listOf(
            "ATZ", "ATE0", "ATL0", "ATS0", "ATH1",
            "ATAT2", "ATST64", "ATSP$protocolPreset", "ATDP", "ATDPN"
        )
        initCommands.forEachIndexed { index, cmd ->
            val response = command(cmd, if (index == 0) 5000 else 2000)
            val protocolStatusQuery = cmd == "ATDP" || cmd == "ATDPN"
            val searchingBeforeFirstEcuRequest =
                protocolStatusQuery &&
                    ElmResponseParser.classify(response) == ElmResponseStatus.SEARCHING
            if ((ElmResponseParser.isElmFailure(response) && !searchingBeforeFirstEcuRequest) ||
                response.isBlank()
            ) {
                throw IOException("فشل تهيئة ELM327 عند $cmd: ${response.ifBlank { "بدون رد" }}")
            }
            if (cmd in setOf(
                    "ATE0", "ATL0", "ATS0", "ATH1", "ATAT2", "ATST64",
                    "ATSP$protocolPreset"
                ) &&
                !response.contains("OK", ignoreCase = true)
            ) {
                throw IOException("لم يؤكد المحول الأمر $cmd: ${response.trim()}")
            }
        }
        val txHeaderProbe = command("ATSH7E0", 1800)
        if (!isElmFailure(txHeaderProbe) && txHeaderProbe.contains("OK", ignoreCase = true)) {
            val rxFilterProbe = command("ATCRA7E8", 1800)
            val clearFilter = command("ATCRA", 1800)
            adapterSupportsCanHeaders =
                !isElmFailure(rxFilterProbe) && rxFilterProbe.contains("OK", ignoreCase = true) &&
                    !isElmFailure(clearFilter) && clearFilter.contains("OK", ignoreCase = true)
        }
    }

    private fun discoverSupportedPids(initialResponse: String) {
        val discovered = mutableSetOf<Int>()
        var base = 0x00
        var response = initialResponse
        while (true) {
            val supported = ElmResponseParser.supportedPids(response, base) ?: break
            discovered.addAll(supported)
            val nextBase = base + 0x20
            if (nextBase !in supported) break
            response = command("%02X%02X".format(Locale.US, 0x01, nextBase), 3000)
            base = nextBase
        }
        supportedPids = discovered
    }

    private fun probeSupportedPid(cmd: String, pid: Int, byteCount: Int): Boolean {
        if (pid !in supportedPids) return false
        return pidBytes(command(cmd, 2500), pid, byteCount) != null
    }

    private fun markConnectionLost(reason: String) {
        connected = false
        liveDataAvailable = false
        connectionFailure = reason
        setConnectionStage(ConnectionStage.CONNECTION_FAILED, reason)
        if (bluetoothConnected && !automaticReconnectUsed) {
            automaticReconnectUsed = true
            reconnectAfterOperation = true
            try {
                socket?.close()
            } catch (_: IOException) {
            }
            socket = null
            input = null
            output = null
            bluetoothConnected = false
        }
    }

    private fun isElmFailure(raw: String): Boolean = ElmResponseParser.isElmFailure(raw)

    private fun describeProtocol(protocolNumber: String): String =
        when (protocolNumber.uppercase(Locale.US).removePrefix("A")) {
            "6" -> "ISO 15765-4 CAN 11-bit / 500 kbit/s"
            "7" -> "ISO 15765-4 CAN 29-bit / 500 kbit/s"
            "8" -> "ISO 15765-4 CAN 11-bit / 250 kbit/s"
            "9" -> "ISO 15765-4 CAN 29-bit / 250 kbit/s"
            else -> "بروتوكول تم اكتشافه تلقائيًا"
        }

    @Throws(IOException::class, InterruptedException::class)
    private fun command(cmd: String): String = command(cmd, 3000)

    @Throws(IOException::class, InterruptedException::class)
    private fun command(cmd: String, timeoutMs: Int): String = commandQueueLock.withLock {
        val out = output ?: throw IOException("محول Bluetooth غير متصل.")
        val inp = input ?: throw IOException("محول Bluetooth غير متصل.")
        val command = cmd.trim().uppercase(Locale.US)
        val response = StringBuilder()
        val startedAt = System.nanoTime()
        try {
            out.write((command + "\r").toByteArray(Charsets.US_ASCII))
            out.flush()
            val deadline = System.currentTimeMillis() + timeoutMs
            var promptReceived = false
            while (System.currentTimeMillis() < deadline) {
                while (inp.available() > 0) {
                    val value = inp.read()
                    if (value < 0) throw IOException("انقطع اتصال المحول أثناء قراءة الرد.")
                    val character = value.toChar()
                    if (character == '>') {
                        promptReceived = true
                        break
                    }
                    response.append(character)
                }
                if (promptReceived) break
                Thread.sleep(10)
            }
            val raw = response.toString()
            if (!promptReceived) {
                throw java.net.SocketTimeoutException(
                    "انتهت مهلة الأمر $command. الرد الجزئي: ${raw.trim().ifBlank { "بدون رد" }}"
                )
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            recordRawExchange(command, raw, elapsedMs, promptReceived)
            raw
        } catch (error: Exception) {
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            recordRawExchange(command, response.toString() + "\n[${error.message}]", elapsedMs)
            throw error
        }
    }

    private fun <T> runOperation(
        title: String,
        work: () -> T,
        render: (T) -> Unit = { showResult(title, it.toString()) }
    ) {
        if (!connected) {
            showResult(
                "كمبيوتر السيارة غير متصل",
                "اتصال Bluetooth بالمحول وحده لا يكفي. اتصل بالمحول وانتظر التحقق من استجابة ECU."
            )
            return
        }
        if (!busy.compareAndSet(false, true)) return

        setStatus("● جارٍ $title...", Color.rgb(112, 157, 255))
        updateControls()
        thread {
            try {
                val value = work()
                runOnUiThread {
                    setStatus("● ${connectionStage.label}", mint)
                    render(value)
                }
            } catch (error: Exception) {
                if (error is IOException) {
                    markConnectionLost(error.message ?: "انتهت مهلة اتصال ECU.")
                }
                runOnUiThread {
                    setStatus(
                        if (connected) "● ${connectionStage.label}" else "● انقطع الاتصال",
                        if (connected) mint else Color.rgb(255, 125, 125)
                    )
                    showResult("تعذر $title", error.message ?: "تحقق من المحول وحاول مرة أخرى.")
                }
            } finally {
                busy.set(false)
                runOnUiThread {
                    updateControls()
                    if (reconnectAfterOperation) {
                        reconnectAfterOperation = false
                        connectSelected(automatic = true)
                    }
                }
            }
        }
    }

    private fun updateControls() {
        val available = !busy.get()
        refreshButton.isEnabled = available
        if (::vehicleSpinner.isInitialized) vehicleSpinner.isEnabled = available && !bluetoothConnected
        connectButton.isEnabled = available && !bluetoothConnected
        disconnectButton.isEnabled = available && bluetoothConnected
        operationButtons.forEach { button ->
            button.isEnabled = available && connected &&
                (button !in canHeaderOperationButtons || adapterSupportsCanHeaders)
            button.alpha = if (button.isEnabled) 1f else 0.5f
        }
        loggingButton.isEnabled = connected && (!busy.get() || logging.get())
        exportButton.isEnabled = !busy.get() && synchronized(logLock) { logRows.size > 1 }
        val alpha = if (available) 1f else 0.5f
        refreshButton.alpha = alpha
        connectButton.alpha = alpha
        disconnectButton.alpha = alpha
        loggingButton.alpha = if (loggingButton.isEnabled) 1f else 0.5f
        exportButton.alpha = if (exportButton.isEnabled) 1f else 0.5f
    }

    private fun readLive() {
        runOperation("قراءة البيانات", { readLiveValues() }) { values ->
            renderLiveValues(values)
            showResult("البيانات الحية", liveSummary(values))
        }
    }

    private fun readLiveValues(): LiveValues {
        val rpmData = readSupportedPid(0x0C, 2)
        val rpm = rpmData
            ?.let { ((it[0] * 256 + it[1]) / 4).toString() } ?: "غير متاح"
        val speedData = readSupportedPid(0x0D, 1)
        val speed = speedData
            ?.firstOrNull()?.toString() ?: "غير متاح"
        val coolantData = readSupportedPid(0x05, 1)
        val coolant = coolantData
            ?.firstOrNull()?.minus(40)?.toString() ?: "غير متاح"
        val atfData = if (
            selectedVehicle.id == "toyota-avalon-2015" && adapterSupportsCanHeaders
        ) {
            enhancedPidBytes(enhancedHeaderCommand("7E0", "2182"), "6182", 4)
        } else {
            null
        }
        val atfTemp1 = atfData?.let {
            "%.1f".format(Locale.US, (((it[0] * 256) + it[1]) * 0.01) - 40.0)
        } ?: "غير متاح"
        val atfTemp2 = atfData?.let {
            "%.1f".format(Locale.US, (((it[2] * 256) + it[3]) * 0.01) - 40.0)
        } ?: "غير متاح"
        val shortFuelTrimB1 = readSupportedPid(0x06, 1)?.firstOrNull()
            ?.let(::fuelTrimPercent) ?: "غير متاح"
        val longFuelTrimB1 = readSupportedPid(0x07, 1)?.firstOrNull()
            ?.let(::fuelTrimPercent) ?: "غير متاح"
        val shortFuelTrimB2 = readSupportedPid(0x08, 1)?.firstOrNull()
            ?.let(::fuelTrimPercent) ?: "غير متاح"
        val longFuelTrimB2 = readSupportedPid(0x09, 1)?.firstOrNull()
            ?.let(::fuelTrimPercent) ?: "غير متاح"
        val oxygenBytes = readSupportedPid(0x14, 2)
        val oxygenSensor = oxygenBytes?.let {
            "%.3f V / %.1f%%".format(
                Locale.US,
                it[0] * 0.005,
                fuelTrimPercent(it[1]).toDouble()
            )
        } ?: "غير متاح"
        val ignitionTiming = readSupportedPid(0x0E, 1)
            ?.firstOrNull()?.let { "%.1f".format(Locale.US, it / 2.0 - 64.0) } ?: "غير متاح"
        val load = readSupportedPid(0x04, 1)
            ?.firstOrNull()?.let { "%d".format(Locale.US, it * 100 / 255) } ?: "غير متاح"
        val throttle = readSupportedPid(0x11, 1)
            ?.firstOrNull()?.let { "%d".format(Locale.US, it * 100 / 255) } ?: "غير متاح"
        val maf = readSupportedPid(0x10, 2)
            ?.let { "%.2f".format(Locale.US, (it[0] * 256 + it[1]) / 100.0) }
            ?: "غير متاح"
        val fuelPressure = readSupportedPid(0x0A, 1)
            ?.firstOrNull()?.let { (it * 3).toString() } ?: "غير متاح"
        val intakeTemp = readSupportedPid(0x0F, 1)
            ?.firstOrNull()?.minus(40)?.toString() ?: "غير متاح"
        val battery = readSupportedPid(0x42, 2)
            ?.let { "%.2f".format(Locale.US, (it[0] * 256 + it[1]) / 1000.0) }
        val voltage = battery ?: "غير متاح"
        liveDataAvailable = rpmData != null || speedData != null || coolantData != null
        if (liveDataAvailable) {
            connectionFailure = "لا يوجد"
            setConnectionStage(ConnectionStage.LIVE_DATA_AVAILABLE)
        } else if (connected) {
            connectionFailure = "لم تصل استجابة PID صالحة لـ RPM/السرعة/الحرارة بعد انتهاء المهلة."
            setConnectionStage(ConnectionStage.ECU_CONNECTED, connectionFailure)
        } else {
            setConnectionStage(ConnectionStage.CONNECTION_FAILED, connectionFailure)
        }
        return LiveValues(
            rpm,
            speed,
            coolant,
            atfTemp1,
            atfTemp2,
            shortFuelTrimB1,
            longFuelTrimB1,
            shortFuelTrimB2,
            longFuelTrimB2,
            oxygenSensor,
            ignitionTiming,
            load,
            throttle,
            voltage,
            fuelPressure,
            intakeTemp,
            maf
        )
    }

    private fun readSupportedPid(pid: Int, byteCount: Int): List<Int>? {
        if (pid !in supportedPids) return null
        val command = "01%02X".format(Locale.US, pid)
        return pidBytes(fastCommand(command), pid, byteCount)
    }

    private fun fuelTrimPercent(value: Int): String =
        "%.1f".format(Locale.US, value * 100.0 / 128.0 - 100.0)

    private fun fastCommand(cmd: String): String =
        if (!connected) {
            "ECU_DISCONNECTED"
        } else {
            try {
                command(cmd, 1800).also { response ->
                    if (isElmFailure(response)) {
                        connectionFailure = "$cmd: ${response.trim()}"
                    }
                }
            } catch (error: Exception) {
                val reason = "$cmd: ${error.message ?: "تعذر استلام رد"}"
                if (error is java.net.SocketTimeoutException || error is IOException) {
                    markConnectionLost(reason)
                } else {
                    connectionFailure = reason
                }
                "TIMEOUT: ${error.message ?: "تعذر استلام رد"}"
            }
        }

    private fun renderLiveValues(values: LiveValues) {
        metricViews["rpm"]?.text = values.rpm
        metricViews["speed"]?.text = values.speed
        metricViews["coolant"]?.text = values.coolant
        metricViews["atf1"]?.text = values.atfTemp1
        metricViews["atf2"]?.text = values.atfTemp2
        metricViews["stftB1"]?.text = values.shortFuelTrimB1
        metricViews["ltftB1"]?.text = values.longFuelTrimB1
        metricViews["stftB2"]?.text = values.shortFuelTrimB2
        metricViews["ltftB2"]?.text = values.longFuelTrimB2
        metricViews["oxygen"]?.text = values.oxygenSensor
        metricViews["ignition"]?.text = values.ignitionTiming
        metricViews["load"]?.text = values.load
        metricViews["throttle"]?.text = values.throttle
        metricViews["voltage"]?.text = values.voltage
        metricViews["fuelPressure"]?.text = values.fuelPressure
        metricViews["intakeTemp"]?.text = values.intakeTemp
        metricViews["maf"]?.text = values.maf
        gaugeViews["rpm"]?.setReading(values.rpm.toFloatOrNull())
        gaugeViews["coolant"]?.setReading(values.coolant.toFloatOrNull())
        gaugeViews["throttle"]?.setReading(values.throttle.toFloatOrNull())
        gaugeViews["voltage"]?.setReading(values.voltage.toFloatOrNull())
        values.speed.toFloatOrNull()?.let { addSpeedSample(it) }
    }

    private fun liveSummary(values: LiveValues) =
        "RPM: ${values.rpm}\n" +
            "سرعة OBD-II: ${values.speed} كم/س\n" +
            "سرعة GPS: ${gpsSpeedKph?.let { "%.1f كم/س".format(Locale.getDefault(), it) } ?: "غير متاحة"}\n" +
            "حرارة سائل التبريد: ${values.coolant} °C\n" +
            "حرارة زيت القير (حساس 1): ${values.atfTemp1} °C\n" +
            "حرارة زيت القير (حساس المحول): ${values.atfTemp2} °C\n" +
            "تصحيح الوقود قصير B1: ${values.shortFuelTrimB1}%\n" +
            "تصحيح الوقود طويل B1: ${values.longFuelTrimB1}%\n" +
            "تصحيح الوقود قصير B2: ${values.shortFuelTrimB2}%\n" +
            "تصحيح الوقود طويل B2: ${values.longFuelTrimB2}%\n" +
            "الأكسجين B1S1: ${values.oxygenSensor}\n" +
            "توقيت الإشعال: ${values.ignitionTiming}°\n" +
            "حرارة هواء السحب: ${values.intakeTemp} °C\n" +
            "تدفق الهواء MAF: ${values.maf} g/s\n" +
            "ضغط الوقود (PID 0A): ${values.fuelPressure} kPa\n" +
            "حمل المحرك: ${values.load}%\n" +
            "فتحة الخانق: ${values.throttle}%\n" +
            "جهد وحدة التحكم (PID 42): ${values.voltage} V"

    private fun toggleLogging() {
        if (logging.get()) {
            logging.set(false)
            loggingButton.text = "جارٍ إيقاف التسجيل..."
            return
        }
        if (!connected) {
            showResult("تسجيل البيانات", "اتصل بمحول ELM327 أولاً.")
            return
        }
        if (!busy.compareAndSet(false, true)) return

        logging.set(true)
        synchronized(logLock) {
            if (logRows.isEmpty()) {
                logRows.add(
                    "timestamp,rpm,obd_speed_kmh,gps_speed_kmh,coolant_c,atf1_c,atf2_c," +
                        "stft_b1_pct,ltft_b1_pct,stft_b2_pct,ltft_b2_pct,oxygen_b1s1," +
                        "ignition_timing_deg,intake_c,maf_g_s,fuel_pressure_kpa," +
                        "engine_load_pct,throttle_pct,control_module_voltage_v"
                )
            }
        }
        loggingButton.text = "إيقاف تسجيل البيانات"
        setStatus("● جارٍ تسجيل البيانات", Color.rgb(112, 157, 255))
        updateControls()
        thread {
            try {
                while (logging.get() && connected) {
                    val values = readLiveValues()
                    val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    val gps = gpsSpeedKph?.let { "%.1f".format(Locale.US, it) } ?: ""
                    val csvRow = listOf(
                        timestamp,
                        values.rpm,
                        values.speed,
                        gps,
                        values.coolant,
                        values.atfTemp1,
                        values.atfTemp2,
                        values.shortFuelTrimB1,
                        values.longFuelTrimB1,
                        values.shortFuelTrimB2,
                        values.longFuelTrimB2,
                        values.oxygenSensor,
                        values.ignitionTiming,
                        values.intakeTemp,
                        values.maf,
                        values.fuelPressure,
                        values.load,
                        values.throttle,
                        values.voltage
                    ).joinToString(",")
                    synchronized(logLock) { logRows.add(csvRow) }
                    runOnUiThread {
                        renderLiveValues(values)
                        val content = "تسجيل حي • $timestamp\n\n${liveSummary(values)}"
                        resultViews.forEach { it.text = content }
                        exportButton.isEnabled = true
                        exportButton.alpha = 1f
                    }
                    Thread.sleep(1000)
                }
            } catch (error: Exception) {
                logging.set(false)
                runOnUiThread {
                    showResult("توقف تسجيل البيانات", error.message ?: "انقطع الاتصال بالمحول.")
                }
            } finally {
                logging.set(false)
                busy.set(false)
                runOnUiThread {
                    loggingButton.text = "بدء تسجيل البيانات"
                    setStatus(if (connected) "● متصل" else "● انقطع الاتصال",
                        if (connected) mint else Color.rgb(255, 125, 125))
                    updateControls()
                    if (reconnectAfterOperation) {
                        reconnectAfterOperation = false
                        connectSelected(automatic = true)
                    }
                }
            }
        }
    }

    private fun exportLog() {
        val snapshot = synchronized(logLock) { logRows.toList() }
        if (snapshot.size <= 1) {
            showResult("تصدير السجل", "لا توجد قراءات مسجلة بعد.")
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "obd2-ahmad-${System.currentTimeMillis()}.csv")
        }
        pendingCsv = snapshot.joinToString("\n") + "\n"
        startActivityForResult(intent, REQUEST_SAVE_CSV)
    }

    private var pendingCsv: String? = null

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SAVE_CSV) return
        val csv = pendingCsv
        pendingCsv = null
        if (resultCode != RESULT_OK || data?.data == null || csv == null) return
        try {
            contentResolver.openOutputStream(data.data!!)?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(csv)
            } ?: throw IOException("تعذر فتح ملف التصدير")
            showResult("تصدير السجل", "تم حفظ ملف CSV بنجاح.")
        } catch (error: Exception) {
            showResult("فشل تصدير السجل", error.message ?: "تعذر كتابة الملف.")
        }
    }

    private fun pidBytes(raw: String, pid: Int, count: Int): List<Int>? {
        val marker = "41" + pid.toString(16).uppercase().padStart(2, '0')
        return ElmResponseParser.responseBytes(raw, marker, count)
    }

    private fun enhancedPidBytes(raw: String, marker: String, count: Int): List<Int>? {
        return ElmResponseParser.responseBytes(raw, marker, count)
    }

    private fun enhancedHeaderCommand(header: String, commandText: String): String =
        withCanTarget(header, null) { command(commandText, 2500) }

    private fun withCanTarget(
        txHeader: String,
        rxFilter: String?,
        request: () -> String
    ): String {
        val txSetup = command("ATSH$txHeader", 1800)
        if (isElmFailure(txSetup) || !txSetup.contains("OK", ignoreCase = true)) {
            throw IOException("تعذر تهيئة CAN TX $txHeader: ${txSetup.trim()}")
        }
        if (rxFilter != null) {
            val rxSetup = command("ATCRA$rxFilter", 1800)
            if (isElmFailure(rxSetup) || !rxSetup.contains("OK", ignoreCase = true)) {
                try {
                    command("ATSH7E0", 1800)
                } finally {
                    command("ATCRA", 1800)
                }
                throw IOException("تعذر تهيئة CAN RX $rxFilter: ${rxSetup.trim()}")
            }
        }

        var requestCompleted = false
        try {
            return request().also { requestCompleted = true }
        } catch (error: IOException) {
            markConnectionLost(error.message ?: "انقطع اتصال المحول أثناء الأمر.")
            throw error
        } finally {
            if (requestCompleted) {
                val txReset = command("ATSH7E0", 1800)
                val rxReset = command("ATCRA", 1800)
                if (isElmFailure(txReset) || isElmFailure(rxReset) ||
                    !txReset.contains("OK", ignoreCase = true) ||
                    !rxReset.contains("OK", ignoreCase = true)
                ) {
                    throw IOException("تعذر استعادة إعدادات CAN الافتراضية للمحرك.")
                }
            }
        }
    }

    private fun discoverKnownEcus() {
        if (selectedVehicle.id != "toyota-avalon-2015") {
            showResult("اكتشاف ECU", "لا توجد عناوين وحدات موثقة للملف المحدد.")
            return
        }
        val targets = listOf(
            KnownEcuTarget("ECM", "وحدة المحرك", "7E0", "7E8", "0100")
        ) + ToyotaAvalon2015Targets.userProvidedAddresses
        runOperation("اكتشاف الوحدات", {
            val findings = targets.map { target ->
                val raw = withCanTarget(target.txHeader, target.rxHeader) {
                    command(target.readCommand, 5000)
                }
                val normalized = raw.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
                val hasExpectedHeader = normalized.contains(target.rxHeader)
                val isPositiveOrNegativeUds = "59" in normalized || "7F" in normalized
                val isEnginePid = target.id == "ECM" &&
                    ElmResponseParser.responseBytes(raw, "4100", 4) != null
                val responded = hasExpectedHeader && (isPositiveOrNegativeUds || isEnginePid)
                "${target.nameAr} (${target.txHeader}/${target.rxHeader}): " +
                    "${if (responded) "استجابة ECU فعلية" else "لم يتم التحقق"}\n" +
                    "الأمر: ${target.readCommand}\nالرد الخام: ${raw.trim().ifBlank { "بدون رد" }}"
            }
            val notProbed =
                "ECT/القير، EPS، BCM، Body، Smart Key، Immobilizer، TPMS، Meter، Gateway: " +
                    "لم تُفحص؛ لا تتوفر عناوين موثقة لهذا الملف."
            (findings + notProbed).joinToString("\n\n")
        }) { result ->
            showResult("اكتشاف الوحدات • عناوين موثقة فقط", result)
        }
    }

    private fun readCodes() {
        readDtcMode("03", "43", "الأكواد المخزنة")
    }

    private fun readDtcMode(mode: String, positiveResponse: String, title: String) {
        runOperation("قراءة $title", {
            withCanTarget("7DF", "7E8") { command(mode, 5000) }
        }) { raw ->
            val codes = decodeDtc(raw, positiveResponse)
            val detail = when {
                codes == null -> "الاستجابة:\n$raw"
                codes.isEmpty() -> "لا توجد أكواد في هذه الفئة، أو أن وحدة التحكم لا تدعمها."
                else -> codes.joinToString("\n\n") { code ->
                    "$code — ${dtcDescription(code)}"
                }
            }
            showResult("$title • Mode $mode", detail)
        }
    }

    private fun readEnhancedDtc(name: String, txHeader: String, rxHeader: String, readCommand: String) {
        if (selectedVehicle.id != "toyota-avalon-2015") {
            showResult("Toyota Enhanced DTC", "هذا المسار موثق فقط لملف Toyota Avalon 2015.")
            return
        }
        runOperation("قراءة $name", {
            withCanTarget(txHeader, rxHeader) { command(readCommand, 5000) }
        }) { raw ->
            val codes = decodeEnhancedDtc(raw)
            val detail = when {
                codes == null -> "لم يُفهم رد UDS هذا تلقائيًا.\nTX=$txHeader • RX=$rxHeader\nرد المحول:\n$raw"
                codes.isEmpty() -> "لا توجد أكواد معززة واضحة؛ أو أن الوحدة لم تدعم الأمر.\nTX=$txHeader • RX=$rxHeader"
                else -> codes.joinToString("\n\n") { "$it — رمز Toyota معزّز؛ يلزم مرجع Toyota لتفسيره" }
            }
            showResult("$name • UDS $readCommand", detail)
        }
    }

    private fun decodeEnhancedDtc(raw: String): List<String>? {
        val compact = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf("5902")
        if (start < 0) return null
        val payload = compact.substring(start + 4)
        if (payload.length < 2) return emptyList()
        val codes = linkedSetOf<String>()
        var index = 2
        while (index + 8 <= payload.length) {
            val dtc = payload.substring(index, index + 6)
            if (dtc != "000000") codes.add(dtc.chunked(2).joinToString("-"))
            index += 8
        }
        return codes.toList()
    }

    private fun decodeDtc(raw: String, responseCode: String): List<String>? {
        val codes = linkedSetOf<String>()

        raw.lines()
            .map { it.trim().uppercase().replace(">", "").trim() }
            .filter { line ->
                line.replace(" ", "").startsWith(responseCode)
            }
            .forEach { line ->
                val compactLine = line.replace(Regex("[^0-9A-F]"), "")
                var payload = compactLine
                if (payload.startsWith(responseCode)) payload = payload.removePrefix(responseCode)
                var index = 0
                while (index + 4 <= payload.length) {
                    val first = payload.substring(index, index + 2).toIntOrNull(16) ?: break
                    val second = payload.substring(index + 2, index + 4).toIntOrNull(16) ?: break
                    index += 4
                    if (first != 0 || second != 0) {
                        val family = charArrayOf('P', 'C', 'B', 'U')[(first shr 6) and 0x03]
                        val digit = (first shr 4) and 0x03
                        codes.add(
                            "$family$digit${(first and 0x0F).toString(16).uppercase()}" +
                                second.toString(16).uppercase().padStart(2, '0')
                        )
                    }
                }
            }

        if (codes.isNotEmpty()) return codes.toList()

        val compact = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf(responseCode)
        if (start < 0) return null
        val data = compact.substring(start + responseCode.length)
        val families = charArrayOf('P', 'C', 'B', 'U')
        var index = 0
        while (index + 4 <= data.length) {
            val first = data.substring(index, index + 2).toIntOrNull(16) ?: break
            val second = data.substring(index + 2, index + 4).toIntOrNull(16) ?: break
            index += 4
            if (first == 0 && second == 0) continue
            val family = families[(first shr 6) and 0x03]
            val digit = (first shr 4) and 0x03
            val code = "$family$digit${(first and 0x0F).toString(16).uppercase()}" +
                second.toString(16).uppercase().padStart(2, '0')
            codes.add(code)
        }
        return codes.toList()
    }

    private fun dtcDescription(code: String): String {
        val description = when (code) {
            "P0100" -> "خلل في دائرة قياس تدفق الهواء"
            "P0047" -> "جهد منخفض بدائرة التحكم بضغط الشحن (يرتبط غالبًا بمحركات مزودة بشاحن)"
            "P0105" -> "خلل في دائرة حساس ضغط مجمع السحب"
            "P0106" -> "قراءة ضغط مجمع السحب خارج النطاق المتوقع"
            "P0107" -> "جهد منخفض في دائرة حساس ضغط مجمع السحب"
            "P0108" -> "جهد مرتفع في دائرة حساس ضغط مجمع السحب"
            "P0110" -> "خلل في دائرة حساس حرارة هواء السحب"
            "P0113" -> "جهد مرتفع غير طبيعي في حساس حرارة هواء السحب"
            "P0115" -> "خلل في دائرة حساس حرارة سائل التبريد"
            "P0116" -> "نطاق أداء حساس حرارة سائل التبريد غير صحيح"
            "P0117" -> "جهد منخفض في حساس حرارة سائل التبريد"
            "P0118" -> "جهد مرتفع في حساس حرارة سائل التبريد"
            "P0120" -> "خلل في دائرة حساس موضع الخانق"
            "P0128" -> "حرارة سائل التبريد أقل من درجة التحكّم؛ افحص الثرموستات"
            "P0130" -> "خلل في دائرة حساس الأكسجين"
            "P0133" -> "استجابة بطيئة لحساس الأكسجين في البنك 1"
            "P0135" -> "خلل في التسخين الخاص بحساس الأكسجين للبنك 1"
            "P0141" -> "خلل في تسخين حساس الأكسجين للبنك 1 الحساس الثاني"
            "P0171" -> "خليط الوقود والهواء فقير في البنك 1"
            "P0172" -> "خليط الوقود والهواء غني في البنك 1"
            "P0174" -> "خليط الوقود والهواء فقير في البنك 2"
            "P0221" -> "خلل في نطاق أو أداء حساس الخانق"
            "P0300" -> "اكتشاف اختلال احتراق عشوائي أو متعدد"
            "P0301" -> "اختلال احتراق في الأسطوانة 1"
            "P0302" -> "اختلال احتراق في الأسطوانة 2"
            "P0303" -> "اختلال احتراق في الأسطوانة 3"
            "P0304" -> "اختلال احتراق في الأسطوانة 4"
            "P0305" -> "اختلال احتراق في الأسطوانة 5"
            "P0306" -> "اختلال احتراق في الأسطوانة 6"
            "P0420" -> "كفاءة المحول الحفاز أقل من الحد في البنك 1"
            "P0430" -> "كفاءة المحول الحفاز أقل من الحد في البنك 2"
            "P0440" -> "خلل في نظام التحكم بأبخرة الوقود"
            "P0441" -> "تدفق تطهير أبخرة الوقود غير صحيح"
            "P0442" -> "تسرّب صغير في نظام أبخرة الوقود"
            "P0455" -> "تسرّب كبير في نظام أبخرة الوقود"
            "P0500" -> "خلل في إشارة حساس سرعة السيارة"
            "P0504" -> "خلل في توصيل مفتاح فرامل القدمين"
            "P0606" -> "خلل داخلي في وحدة ECM/PCM"
            "P0617" -> "جهد بدء التشغيل مرتفع جدًا؛ افحص دائرة المفتاح/الاستارت"
            "P0657" -> "خلل في مصدر الجهد المرجعي للوحدة"
            "P0700" -> "وحدة ناقل الحركة تطلب فحصًا؛ يلزم جهاز يدعم TCM لقراءة التفاصيل"
            else -> null
        }
        return description ?: "لا يتوفر شرح محلي لهذا الرمز؛ تحقّق من مرجع صيانة موثوق."
    }

    private fun readFreezeFrame() {
        runOperation("قراءة إطار التجميد", {
            val rpm = framePidBytes(command("020C00", 900), 0x0C, 2)
                ?.let { ((it[0] * 256 + it[1]) / 4).toString() } ?: "غير متاح"
            val speed = framePidBytes(command("020D00", 900), 0x0D, 1)
                ?.firstOrNull()?.toString() ?: "غير متاح"
            val coolant = framePidBytes(command("020500", 900), 0x05, 1)
                ?.firstOrNull()?.minus(40)?.toString() ?: "غير متاح"
            val intake = framePidBytes(command("020F00", 900), 0x0F, 1)
                ?.firstOrNull()?.minus(40)?.toString() ?: "غير متاح"
            listOf(
                "RPM عند تسجيل العطل: $rpm",
                "السرعة: $speed كم/س",
                "حرارة سائل التبريد: $coolant °C",
                "حرارة هواء السحب: $intake °C"
            ).joinToString("\n")
        }) { details ->
            showResult(
                "إطار التجميد • Frame 00",
                "$details\n\nقد لا تدعم السيارة أو محول ELM327 كل عناصر الإطار."
            )
        }
    }

    private fun readMonitorTests() {
        runOperation("قراءة نتائج المراقبة", { command("06", 1500) }) { raw ->
            val cleaned = raw.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("06", ignoreCase = true) }
                .distinct()
                .joinToString("\n")
            showResult(
                "نتائج مراقبة الانبعاثات • Mode 06",
                if (cleaned.isBlank()) {
                    "لم تُرجع وحدة المحرك نتائج مدعومة."
                } else {
                    "استجابة المحول:\n$cleaned\n\n" +
                        "هذه الاستجابة الخام؛ يختلف تعريف واختبار كل Monitor حسب السيارة. " +
                        "لم تُرسل أوامر تحكم إلى وحدة المحرك."
                }
            )
        }
    }

    private fun framePidBytes(raw: String, pid: Int, count: Int): List<Int>? {
        val compact = raw.uppercase().replace(Regex("[^0-9A-F]"), "")
        val marker = "42" + pid.toString(16).uppercase().padStart(2, '0') + "00"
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

    private fun readReadiness() {
        if (0x01 !in supportedPids) {
            showResult("جاهزية الانبعاثات", "ECU لم يعلن دعم Mode 01 PID 01؛ لم يُرسل الطلب.")
            return
        }
        runOperation("فحص الجاهزية", { command("0101") }) { raw ->
            val data = pidBytes(raw, 0x01, 4)
            val detail = if (data == null) {
                "استجابة وحدة المحرك:\n$raw"
            } else {
                val mil = if ((data[0] and 0x80) != 0) "مضاء" else "غير مضاء"
                val count = data[0] and 0x7F
                data class ReadinessMonitor(
                    val name: String,
                    val supportedByte: Int?,
                    val supportedBit: Int,
                    val readyByte: Int,
                    val readyBit: Int
                )
                val monitors = listOf(
                    ReadinessMonitor("مراقبة الاختلال", null, 0, 1, 4),
                    ReadinessMonitor("نظام الوقود", null, 0, 1, 5),
                    ReadinessMonitor("المكونات الشاملة", null, 0, 1, 6),
                    ReadinessMonitor("المحول الحفاز", 2, 0, 3, 0),
                    ReadinessMonitor("المحول الحفاز المدفأ", 2, 1, 3, 1),
                    ReadinessMonitor("نظام أبخرة الوقود", 2, 2, 3, 2),
                    ReadinessMonitor("الهواء الثانوي", 2, 3, 3, 3),
                    ReadinessMonitor("مكيف الهواء", 2, 4, 3, 4),
                    ReadinessMonitor("حساس الأكسجين", 2, 5, 3, 5),
                    ReadinessMonitor("سخان حساس الأكسجين", 2, 6, 3, 6),
                    ReadinessMonitor("EGR / VVT", 2, 7, 3, 7)
                )
                val monitorDetails = monitors.map { monitor ->
                    val supported = monitor.supportedByte?.let { byte ->
                        (data[byte] and (1 shl monitor.supportedBit)) != 0
                    } ?: true
                    if (!supported) {
                        "${monitor.name}: غير مدعوم"
                    } else {
                        val incomplete = (data[monitor.readyByte] and (1 shl monitor.readyBit)) != 0
                        "${monitor.name}: ${if (incomplete) "غير مكتمل" else "جاهز"}"
                    }
                }.joinToString("\n").ifBlank { "لم تُرجع الوحدة بيانات مراقبة مدعومة." }
                "لمبة فحص المحرك: $mil\nعدد الأكواد المبلّغ عنها: $count\n\n$monitorDetails"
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
                runOperation("مسح الأكواد", {
                    withCanTarget("7DF", "7E8") { command("04") }
                }) { raw ->
                    showResult("استجابة المسح • Mode 04", raw)
                }
            }
            .show()
    }

    private fun showResult(title: String, detail: String) {
        val content = "$title • ${timeNow()}\n\n$detail"
        resultViews.forEach { it.text = content }
    }

    private fun setStatus(message: String, color: Int) {
        status.text = message
        status.setTextColor(color)
        val backgroundColor = when {
            color == mint -> Color.rgb(24, 57, 48)
            Color.red(color) > 200 && Color.green(color) < 170 -> Color.rgb(61, 35, 38)
            else -> Color.rgb(55, 47, 33)
        }
        status.background = rounded(backgroundColor, 18)
    }

    private fun timeNow() =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    override fun onDestroy() {
        if (gpsTracking) stopGpsTracking()
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        connected = false
        bluetoothConnected = false
        adapterInitialized = false
        obdProtocolDetected = false
        liveDataAvailable = false
        socket = null
        input = null
        output = null
        super.onDestroy()
    }
}
