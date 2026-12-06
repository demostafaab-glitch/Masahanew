package com.masahanew.dxfsurvey

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast

/** A point listed in the survey table. Angle and distance are null when there is no station/zero yet. */
private data class SurveyPoint(
    val name: String,
    val e: Double,
    val n: Double,
    val angleGon: Double?,
    val distance: Double?,
    val symbol: String = "◆"
)

class MainActivity : Activity() {

    private lateinit var dxfView: DxfView
    private lateinit var status: TextView
    private lateinit var infoLine: TextView
    private lateinit var surveyPanel: ScrollView
    private lateinit var stakeGroup: LinearLayout
    private lateinit var detailGroup: LinearLayout
    private lateinit var resultView: TextView
    private lateinit var pointsTable: TableLayout
    private lateinit var angleField: EditText
    private lateinit var distField: EditText
    private lateinit var stakeStation: PointRow
    private lateinit var stakeZero: PointRow
    private lateinit var stakeTarget: PointRow
    private lateinit var detailStation: PointRow
    private lateinit var detailZero: PointRow

    private val snapButtons = LinkedHashMap<SnapMode, Button>()
    private val surveyPoints = mutableListOf<SurveyPoint>()
    private val recentPrefs by lazy { getSharedPreferences("recent_files", MODE_PRIVATE) }
    private var pointNumber = 1
    private var targetCount = 0
    private var stationName: String? = null
    private var zeroName: String? = null
    private var model: DxfModel? = null

    private val reqOpen = 1
    private val reqSave = 2

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        dxfView = DxfView(this)
        status = TextView(this).apply {
            textSize = 14f
            setPadding(16, 8, 16, 8)
            text = "مساحة نيو v${BuildConfig.VERSION_NAME} — تصميم المهندس ${Contact.NAME}"
        }
        dxfView.onSelectionChanged = { e ->
            status.text = if (e != null) "محدد: ${e.type}" else "لا يوجد تحديد"
        }
        dxfView.onModelChanged = { status.text = "تم التعديل" }
        dxfView.onPickMiss = { toast("لا توجد نقطة قريبة من النوع المحدد") }

        // Main toolbar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun button(label: String, onClick: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label
                setOnClickListener { onClick() }
            })
        }
        button("مساحة") { toggleSurveyPanel() }
        button("فتح") { openFile() }
        button("الأخيرة") { showRecentFiles() }
        button("تراجع") { undo() }
        button("نص") { editText() }
        button("إحداثيات") { startCoordCapture() }
        button("نقطة بالإحداثيات") { showManualPointDialog() }
        button("إيقاف الالتقاط") { stopPicking() }
        button("حفظ كنسخة") { saveCopy() }
        button("+") { dxfView.zoomBy(1.25f) }
        button("-") { dxfView.zoomBy(0.8f) }

        // Snap type row
        val snapRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (mode in SnapMode.values()) {
            val b = Button(this)
            b.text = snapLabel(mode)
            b.setOnClickListener { setSnap(mode) }
            snapRow.addView(b)
            snapButtons[mode] = b
        }

        // Survey point rows
        stakeStation = PointRow("▲", Role.STATION, ::stationPicked)
        stakeZero = PointRow("■", Role.ZERO, ::zeroPicked)
        stakeTarget = PointRow("●", Role.TARGET, ::targetAdded)
        detailStation = PointRow("▲", Role.STATION)
        detailZero = PointRow("■", Role.ZERO)
        angleField = numField("الزاوية الأفقية (غ)", null)
        distField = numField("المسافة (م)", null)

        infoLine = TextView(this).apply {
            textSize = 15f
            setPadding(16, 8, 16, 8)
        }

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(Button(this@MainActivity).apply { text = "توقيع"; setOnClickListener { showMode(true) } })
            addView(Button(this@MainActivity).apply { text = "مسح تفصيلي"; setOnClickListener { showMode(false) } })
        }

        stakeGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(Button(this@MainActivity).apply {
                text = "ابدأ التوقيع (محطة ← تصفير ← أهداف)"
                setOnClickListener { startStakeSequence() }
            })
            addView(stakeStation.row)
            addView(stakeZero.row)
            addView(stakeTarget.row)
        }

        detailGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(detailStation.row)
            addView(detailZero.row)
            addView(Button(this@MainActivity).apply {
                text = "التقاط المحطة والتصفير"
                setOnClickListener { pickFor(detailStation) { pickFor(detailZero) } }
            })
            addView(angleField)
            addView(distField)
            addView(Button(this@MainActivity).apply {
                text = "احسب وأنشئ النقطة"
                setOnClickListener { createDetailPoint() }
            })
        }

        // Points table
        pointsTable = TableLayout(this).apply {
            addView(TableRow(this@MainActivity).apply {
                addView(cell("الاسم", 0))
                addView(cell("E", 1))
                addView(cell("N", 2))
                addView(cell("الزاوية (غ)", 3))
                addView(cell("المسافة (م)", 4))
            })
        }
        val clearButton = Button(this).apply {
            text = "مسح الجدول"
            setOnClickListener { clearTable() }
        }

        resultView = TextView(this).apply {
            textSize = 16f
            setPadding(16, 8, 16, 8)
        }

        val panelContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(infoLine)
            addView(modeRow)
            addView(snapRow)
            addView(stakeGroup)
            addView(detailGroup)
            addView(scaleSlider("حجم الرموز") { value ->
                dxfView.symbolScale = value
                dxfView.invalidate()
            })
            addView(scaleSlider("حجم النصوص") { value ->
                dxfView.textScale = value
                dxfView.invalidate()
            })
            addView(resultView)
            addView(clearButton)
            addView(pointsTable)
        }
        surveyPanel = ScrollView(this).apply {
            addView(panelContent)
            visibility = View.GONE
        }

        val panelHeight = (360 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(HorizontalScrollView(this@MainActivity).apply { addView(bar) })
            addView(dxfView, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(surveyPanel, LinearLayout.LayoutParams(-1, panelHeight))
            addView(status)
        }
        setContentView(root)
        setSnap(SnapMode.END)
        updateInfo()
        showWelcomeOnce()
    }

    /** Welcome message with the designer's contact details. Shown only on the first launch. */
    private fun showWelcomeOnce() {
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        if (prefs.getBoolean("welcomed", false)) return
        val lines = mutableListOf("مرحباً بك في مساحة نيو", "", Contact.NAME)
        if (Contact.EMAIL.isNotEmpty()) lines.add("البريد: ${Contact.EMAIL}")
        if (Contact.PHONE.isNotEmpty()) lines.add("الهاتف: ${Contact.PHONE}")
        AlertDialog.Builder(this)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("متابعة") { _, _ -> prefs.edit().putBoolean("welcomed", true).apply() }
            .setCancelable(false)
            .show()
    }

    private fun snapLabel(m: SnapMode): String = when (m) {
        SnapMode.START -> "بداية"
        SnapMode.MIDDLE -> "منتصف"
        SnapMode.END -> "نهاية"
        SnapMode.POINT -> "نقطة"
        SnapMode.ENTITY -> "عنصر"
    }

    private fun setSnap(mode: SnapMode) {
        dxfView.snapMode = mode
        for ((m, b) in snapButtons) b.isEnabled = m != mode
        status.text = "نوع الالتقاط: ${snapLabel(mode)}"
    }

    private fun toggleSurveyPanel() {
        surveyPanel.visibility = if (surveyPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    /** A labelled slider from 0.5x to 3.5x; [onChange] receives the chosen factor. */
    private fun scaleSlider(label: String, onChange: (Float) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply { text = label })
            addView(SeekBar(this@MainActivity).apply {
                max = 300
                progress = 50
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                        onChange(0.5f + value / 100f)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }

    private fun showMode(stake: Boolean) {
        stakeGroup.visibility = if (stake) View.VISIBLE else View.GONE
        detailGroup.visibility = if (stake) View.GONE else View.VISIBLE
        resultView.text = ""
    }

    private fun stopPicking() {
        dxfView.cancelPick()
        status.text = "تم إيقاف الالتقاط"
    }

    private fun updateInfo() {
        infoLine.text = "▲ ${stationName ?: "-"}    ■ ${zeroName ?: "-"}    ● $targetCount"
    }

    // ---------- Picking ----------

    /** Picks a point of [row] with the current snap type, then calls [onDone] with it. */
    private fun pickFor(row: PointRow, onDone: (Survey.Pt) -> Unit = {}) {
        dxfView.startPick { x, y ->
            val p = Survey.Pt(x, y)
            row.fill(p)
            dxfView.setMarker(row.role, x, y)
            onDone(p)
        }
        status.text = "اضغط على الشاشة لالتقاط ${row.label} (${snapLabel(dxfView.snapMode)})"
    }

    /** Station, then zero, then targets, one after another. */
    private fun startStakeSequence() {
        pickFor(stakeStation) { p ->
            stationPicked(p)
            pickFor(stakeZero) { q ->
                zeroPicked(q)
                armTarget()
            }
        }
    }

    /** Keeps picking targets until "إيقاف الالتقاط". */
    private fun armTarget() {
        pickFor(stakeTarget) { p ->
            targetAdded(p)
            armTarget()
        }
    }

    private fun stationPicked(p: Survey.Pt) {
        val name = nextName()
        stationName = name
        drawPoint(p, name)
        updateInfo()
        updateGuides()
    }

    private fun zeroPicked(p: Survey.Pt) {
        val name = nextName()
        zeroName = name
        drawPoint(p, name)
        updateInfo()
        updateGuides()
    }

    private fun targetAdded(p: Survey.Pt) {
        targetCount++
        lastTarget = p
        addPoint(p, withStake = true, symbol = "●")
        updateInfo()
        updateGuides()
    }

    /** Captures coordinates from the screen: the next tap shows its E and N. */
    private fun startCoordCapture() {
        dxfView.startPick(modes = setOf(SnapMode.START, SnapMode.END, SnapMode.ENTITY)) { x, y ->
            dxfView.setCaptureMarker(x, y)
            showCoordDialog(x, y)
        }
        status.text = "التقط بداية أو نهاية أو عنصر"
    }

    private fun showCoordDialog(x: Double, y: Double) {
        val eIn = numField("E (شرق)", x)
        val nIn = numField("N (شمال)", y)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 0)
            addView(eIn)
            addView(nIn)
        }
        AlertDialog.Builder(this)
            .setTitle("الإحداثيات الملتقطة")
            .setOnDismissListener { dxfView.clearCaptureMarker() }
            .setView(box)
            .setPositiveButton("إضافة كنقطة") { _, _ ->
                val p = pointFrom(eIn, nIn)
                if (p == null) toast("قيمة غير صالحة") else addPoint(p, withStake = true)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Adds a point by typing its coordinates. */
    private fun showManualPointDialog() {
        val eIn = numField("E (شرق)", null)
        val nIn = numField("N (شمال)", null)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 0)
            addView(eIn)
            addView(nIn)
        }
        AlertDialog.Builder(this)
            .setTitle("إنشاء نقطة بالإحداثيات")
            .setView(box)
            .setPositiveButton("إنشاء") { _, _ ->
                val p = pointFrom(eIn, nIn)
                if (p == null) toast("أدخل E وN") else addPoint(p, withStake = true)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun pointFrom(eIn: EditText, nIn: EditText): Survey.Pt? {
        val x = parseNum(eIn) ?: return null
        val y = parseNum(nIn) ?: return null
        return Survey.Pt(x, y)
    }

    /** Names the point, draws it, lists it. Angle and distance are added when station and zero exist. */
    private fun addPoint(p: Survey.Pt, withStake: Boolean, symbol: String = "◆"): String {
        val name = nextName()
        var angle: Double? = null
        var dist: Double? = null
        if (withStake) {
            val st = stakeStation.value()
            val z = stakeZero.value()
            if (st != null && z != null) {
                val r = Survey.compute(st, z, p)
                angle = r.horizontalGon
                dist = r.distance
            }
        }
        addSurveyPoint(SurveyPoint(name, p.e, p.n, angle, dist, symbol))
        drawPoint(p, name)
        return name
    }

    /** Detail survey: computes the point from station, zero, angle and distance, then creates it. */
    private fun createDetailPoint() {
        val st = detailStation.value()
        val z = detailZero.value()
        val ang = parseNum(angleField)
        val d = parseNum(distField)
        if (st == null || z == null || ang == null || d == null) {
            toast("أدخل المحطة والتصفير والزاوية والمسافة")
            return
        }
        val p = Survey.pointFromAngleDistance(st, z, ang, d)
        askPointName("P$pointNumber") { name ->
            useName(name)
            drawPoint(p, name)
            addSurveyPoint(SurveyPoint(name, p.e, p.n, ang, d))
            resultView.text = "تم إنشاء $name\nE = ${f4(p.e)}\nN = ${f4(p.n)}"
        }
    }

    private var lastTarget: Survey.Pt? = null

    private fun updateGuides() {
        dxfView.setGuides(stakeStation.value(), stakeZero.value(), lastTarget)
    }

    /** Asks the user for a point name. A name already used asks for confirmation. */
    private fun askPointName(defaultName: String, onNamed: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(defaultName)
            hint = "اسم النقطة"
        }
        AlertDialog.Builder(this)
            .setTitle("اسم النقطة")
            .setView(input)
            .setPositiveButton("موافق") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { defaultName }
                if (surveyPoints.any { it.name == name }) {
                    AlertDialog.Builder(this)
                        .setTitle("الاسم مستخدم")
                        .setMessage("الاسم $name موجود مسبقاً. هل تريد استخدامه؟")
                        .setPositiveButton("نعم") { _, _ -> onNamed(name) }
                        .setNegativeButton("لا", null)
                        .show()
                } else {
                    onNamed(name)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Keeps the automatic counter ahead of names typed by the user, such as P12. */
    private fun useName(name: String) {
        val n = Regex("P(\\d+)").matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
        if (n != null && n >= pointNumber) pointNumber = n + 1
    }

    private fun nextName(): String = "P${pointNumber++}"

    /** Draws a point with its name, as an undoable change. */
    private fun drawPoint(p: Survey.Pt, name: String) {
        val m = model ?: return
        m.snapshot()
        m.entities.add(pointEntity(p))
        m.entities.add(labelEntity(p, name))
        dxfView.refreshAll()
    }

    private fun addSurveyPoint(sp: SurveyPoint) {
        surveyPoints.add(sp)
        val rowIndex = surveyPoints.size - 1
        pointsTable.addView(TableRow(this).apply {
            setBackgroundColor(rowColors[rowIndex % rowColors.size])
            addView(cell("${sp.symbol} ${sp.name}", 0))
            addView(cell(f3(sp.e), 1))
            addView(cell(f3(sp.n), 2))
            addView(cell(sp.angleGon?.let { f4(it) } ?: "-", 3))
            addView(cell(sp.distance?.let { f3(it) } ?: "-", 4))
        })
    }

    private fun clearTable() {
        while (pointsTable.childCount > 1) pointsTable.removeViewAt(1)
        surveyPoints.clear()
        targetCount = 0
        lastTarget = null
        updateInfo()
        updateGuides()
    }

    /** Light background per table row, repeated in turn. */
    private val rowColors = intArrayOf(
        Color.rgb(227, 242, 253),
        Color.rgb(232, 245, 233),
        Color.rgb(255, 235, 238),
        Color.rgb(255, 243, 224),
        Color.rgb(243, 229, 245),
        Color.rgb(224, 247, 250)
    )

    private fun cell(text: String, col: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setPadding(12, 8, 12, 8)
    }

    private fun pointEntity(p: Survey.Pt): DxfEntity = DxfEntity(
        mutableListOf(
            DxfPair(0, "POINT"),
            DxfPair(8, "0"),
            DxfPair(10, DxfEntity.fmt(p.e)),
            DxfPair(20, DxfEntity.fmt(p.n))
        )
    )

    private fun labelEntity(p: Survey.Pt, name: String): DxfEntity = DxfEntity(
        mutableListOf(
            DxfPair(0, "TEXT"),
            DxfPair(8, "0"),
            DxfPair(10, DxfEntity.fmt(p.e)),
            DxfPair(20, DxfEntity.fmt(p.n)),
            DxfPair(40, "2.0"),
            DxfPair(1, name)
        )
    )

    // ---------- Files ----------

    private fun openFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        startActivityForResult(intent, reqOpen)
    }

    private fun saveCopy() {
        if (model == null) {
            toast("افتح ملفاً أولاً")
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "edited.dxf")
        startActivityForResult(intent, reqSave)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            reqOpen -> {
                rememberFile(uri)
                loadFile(uri)
            }
            reqSave -> {
                writeFile(uri)
                rememberFile(uri)
            }
        }
    }

    private fun loadFile(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("تعذّر قراءة الملف")
            val m = DxfModel.parse(text)
            model = m
            dxfView.cancelPick()
            dxfView.model = m
            val drawn = m.entities.count { it.isSupported() }
            status.text = "الكيانات: ${m.entities.size}، المرسومة: $drawn"
        } catch (e: Exception) {
            toast("خطأ في فتح الملف: ${e.message}")
        }
    }

    /** Writes the edited copy to a new file chosen by the user. The original is never touched. */
    private fun writeFile(uri: Uri) {
        val m = model ?: return
        try {
            contentResolver.openOutputStream(uri)?.use {
                it.write(m.serialize().toByteArray(Charsets.UTF_8))
            }
            toast("تم الحفظ كملف جديد")
        } catch (e: Exception) {
            toast("خطأ في الحفظ: ${e.message}")
        }
    }

    /** Keeps the last files opened, so they can be reopened later. */
    private fun rememberFile(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            // Permission could not be kept; the file can still be opened this session.
        }
        val entry = "$uri\t${displayName(uri)}"
        val rest = recentList().filter { it.first != uri.toString() }.map { "${it.first}\t${it.second}" }
        recentPrefs.edit().putString("list", (listOf(entry) + rest).take(10).joinToString("\n")).apply()
    }

    private fun recentList(): List<Pair<String, String>> =
        (recentPrefs.getString("list", "") ?: "")
            .lines()
            .filter { it.contains('\t') }
            .map {
                val parts = it.split('\t', limit = 2)
                parts[0] to parts[1]
            }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
        }
        return uri.lastPathSegment ?: "ملف DXF"
    }

    private fun showRecentFiles() {
        val list = recentList()
        if (list.isEmpty()) {
            toast("لا توجد ملفات سابقة")
            return
        }
        val names = list.map { it.second as CharSequence }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("الملفات الأخيرة")
            .setItems(names) { _, which -> loadFile(Uri.parse(list[which].first)) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun undo() {
        val m = model ?: return
        if (m.undo()) {
            dxfView.select(null)
            dxfView.refreshAll()
            toast("تم التراجع")
        } else {
            toast("لا يوجد ما يُتراجع عنه")
        }
    }

    private fun editText() {
        val m = model
        val e = dxfView.selected
        if (m == null || e == null || (e.type != "TEXT" && e.type != "MTEXT")) {
            toast("حدّد كياناً نصياً أولاً")
            return
        }
        val input = EditText(this).apply { setText(e.getStr(1) ?: "") }
        AlertDialog.Builder(this)
            .setTitle("تعديل النص")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                m.snapshot()
                e.setStr(1, input.text.toString())
                dxfView.refreshEntity(e)
                status.text = "تم تعديل النص"
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun numField(label: String, value: Double?): EditText =
        EditText(this).apply {
            hint = label
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(value?.let { DxfEntity.fmt(it) } ?: "")
        }

    private fun parseNum(f: EditText): Double? =
        f.text.toString().trim().replace(',', '.').toDoubleOrNull()

    private fun f4(v: Double): String = "%.4f".format(v)
    private fun f3(v: Double): String = "%.3f".format(v)

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    /** One point: East and North fields, plus a button to pick it from the drawing. */
    private inner class PointRow(
        val label: String,
        val role: Role,
        private val onPick: (Survey.Pt) -> Unit = {}
    ) {
        private val east = numField("$label E", null)
        private val north = numField("$label N", null)

        val row: LinearLayout = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply { text = label; setPadding(8, 0, 8, 0) })
            addView(east, LinearLayout.LayoutParams(0, -2, 1f))
            addView(north, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(this@MainActivity).apply {
                text = "التقاط"
                setOnClickListener { pickFor(this@PointRow, onPick) }
            })
        }

        fun fill(p: Survey.Pt) {
            east.setText(DxfEntity.fmt(p.e))
            north.setText(DxfEntity.fmt(p.n))
        }

        fun value(): Survey.Pt? {
            val x = parseNum(east)
            val y = parseNum(north)
            return if (x == null || y == null) null else Survey.Pt(x, y)
        }
    }
}
