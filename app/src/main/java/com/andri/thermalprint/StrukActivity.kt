package com.andri.thermalprint

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class StrukActivity : AppCompatActivity() {

    companion object {
        const val TEXT = 0
        const val IMAGE = 3
        const val SPECIAL = 14
        const val LINE = 15
        const val TWO = 16
        const val MAX = 15
    }

    private class Sz(val name: String, val w: Int, val h: Int, val fontB: Boolean)

    private class Line(
        var kind: Int,
        var text: String = "",
        var right: String = "",
        var bold: Boolean = false,
        var under: Boolean = false,
        var ital: Boolean = false,
        var size: Int = 1,
        var align: Int = 0,
        var rbold: Boolean = false,
        var runder: Boolean = false,
        var rsize: Int = 1,
        var font: String = "sys:sans-serif",
        var justify: Boolean = true,
        var dither: Boolean = false
    ) {
        fun dup() = Line(kind, text, right, bold, under, ital, size, align, rbold, runder, rsize, font, justify, dither)
    }

    private class Tpl(var name: String, val items: MutableList<Line>)
    private class Sheet(val dlg: Dialog, val body: LinearLayout)

    private val sizes = listOf(
        Sz("S", 1, 1, true), Sz("N", 1, 1, false), Sz("DW", 2, 1, false), Sz("DH", 1, 2, false),
        Sz("M", 2, 2, false), Sz("L", 3, 3, false), Sz("XL", 4, 4, false)
    )

    private val sysFonts = listOf(
        "Sans" to "sans-serif", "Sans medium" to "sans-serif-medium", "Sans ringan" to "sans-serif-light",
        "Sans tipis" to "sans-serif-thin", "Sans tebal" to "sans-serif-black", "Condensed" to "sans-serif-condensed",
        "Serif" to "serif", "Mesin tik" to "serif-monospace", "Monospace" to "monospace",
        "Casual" to "casual", "Cursive" to "cursive", "Small caps" to "sans-serif-smallcaps"
    )

    private val kindIcon = mapOf(1 to "📄", 2 to "📕", 3 to "📗", 4 to "🗄", 5 to "📝", 6 to "🧾", 7 to "🖼")
    private val kindName = mapOf(1 to "Word", 2 to "PDF", 3 to "Excel", 4 to "Database", 5 to "Teks", 6 to "Struk", 7 to "Foto")

    private val blue = 0xFF0B73FF.toInt()
    private var dark = true
    private var themeMode = 1
    private var uiFontKey = "sys:sans-serif"
    private var autoConnect = true

    private val barColor get() = if (dark) 0xFF0D3B8A.toInt() else blue
    private val bg get() = if (dark) 0xFF151922.toInt() else 0xFFF1F4FA.toInt()
    private val surf get() = if (dark) 0xFF232936.toInt() else Color.WHITE
    private val tileBg get() = if (dark) 0xFF2B3240.toInt() else Color.WHITE
    private val txt get() = if (dark) 0xFFEEF1F6.toInt() else 0xFF1A1D24.toInt()
    private val sub get() = if (dark) 0xFF9AA3B2.toInt() else 0xFF6B7280.toInt()
    private val divider get() = if (dark) 0xFF313846.toInt() else 0xFFE3E6EC.toInt()
    private val soft get() = if (dark) 0xFF2F3644.toInt() else 0xFFEEF0F4.toInt()
    private val softOn get() = if (dark) 0xFF1F3A66.toInt() else 0xFFD6E6FF.toInt()
    private val segSel get() = if (dark) 0xFF3A4252.toInt() else Color.WHITE
    private val accent get() = if (dark) 0xFF5B9DFF.toInt() else blue
    private val boxStroke get() = if (dark) 0xFF4A5260.toInt() else 0xFFBBBFC8.toInt()
    private val infoBg get() = if (dark) 0xFF1E2C4A.toInt() else 0xFFE8F0FE.toInt()

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private val library = mutableListOf<Tpl>()
    private var cur = -1
    private var screen = 0
    private var tab = 0
    private var lines: MutableList<Line> = mutableListOf()
    private var devices: List<BluetoothDevice> = emptyList()
    private var printerIdx = 0
    private var widthIdx = 0
    private var cutPaper = false

    private var sock: BluetoothSocket? = null
    private val sockLock = Any()
    private var connState = 0
    private var statusTv: TextView? = null
    private var statusSub: TextView? = null

    private var recentQuery = ""
    private var recentFilter = 0
    private var recentSort = 0
    private var lastPickedUri: Uri? = null

    private var onFontAdded: (() -> Unit)? = null
    private var onImagePicked: ((String) -> Unit)? = null
    private val tfCache = HashMap<String, Typeface>()

    private lateinit var root: LinearLayout
    private lateinit var container: LinearLayout
    private lateinit var listBox: LinearLayout

    private val dbFile get() = File(cacheDir, "struk.db")
    private val fontsDir get() = File(filesDir, "fonts")
    private val imagesDir get() = File(filesDir, "images")

    private val pickDb = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importDb(uri)
    }
    private val createDb = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) exportDb(uri)
    }
    private val pickFont = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addFont(uri)
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            persist(uri)
            lastPickedUri = uri
            saveImage(uri)
        }
    }
    private val pickAny = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onAnyPicked(uri)
    }
    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else openPermSettings()
    }

    private fun openPermSettings() {
        alert()
            .setTitle("Izin Bluetooth diperlukan")
            .setMessage("Aktifkan izin \"Perangkat sekitar\" (Nearby devices) untuk aplikasi ini agar printer terdeteksi.")
            .setPositiveButton("Buka Pengaturan") { _, _ ->
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        themeMode = prefs.getInt("theme2", 1)
        dark = when (themeMode) {
            1 -> true
            2 -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        setTheme(
            if (dark) androidx.appcompat.R.style.Theme_AppCompat_NoActionBar
            else androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar
        )
        super.onCreate(savedInstanceState)
        title = "Thermal Print"
        widthIdx = prefs.getInt("width", 0)
        cutPaper = prefs.getBoolean("cut", false)
        autoConnect = prefs.getBoolean("auto", true)
        uiFontKey = prefs.getString("uifont", "sys:sans-serif") ?: "sys:sans-serif"

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        setContentView(root)
        loadLibrary()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (screen) {
                    2 -> { saveLibrary(); showLibrary() }
                    1 -> showMain(0)
                    else -> if (tab != 0) showMain(0) else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        showMain(0)
        if (hasBtPermission()) loadPrinters() else askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
        handleIncoming()
    }

    override fun onStart() {
        super.onStart()
        if (devices.isNotEmpty()) connectAuto()
    }

    override fun onStop() {
        super.onStop()
        closeSock()
    }

    override fun onPause() {
        super.onPause()
        saveLibrary()
    }

    override fun onResume() {
        super.onResume()
        if (hasBtPermission() && devices.isEmpty()) loadPrinters()
        if (screen == 0 && ::root.isInitialized) showMain(tab)
    }

    private fun setBars(mainScreen: Boolean) {
        window.statusBarColor = if (mainScreen && dark) bg else barColor
        if (dark) window.navigationBarColor = bg
    }

    // ---------- Font ----------

    private fun customFonts(): List<String> = (fontsDir.listFiles()?.map { it.name } ?: emptyList()).sorted()

    private fun fontKeys(): List<String> = sysFonts.map { "sys:" + it.second } + customFonts().map { "ttf:$it" }

    private fun fontLabel(key: String): String =
        if (key.startsWith("sys:")) sysFonts.firstOrNull { "sys:" + it.second == key }?.first ?: "Sans"
        else key.removePrefix("ttf:").substringBeforeLast('.')

    private fun typefaceFor(key: String, bold: Boolean = false, ital: Boolean = false): Typeface {
        val ck = "$key|$bold|$ital"
        tfCache[ck]?.let { return it }
        val style = when {
            bold && ital -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            ital -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val base: Typeface = try {
            if (key.startsWith("ttf:")) Typeface.createFromFile(File(fontsDir, key.removePrefix("ttf:")))
            else Typeface.create(key.removePrefix("sys:").ifEmpty { "sans-serif" }, Typeface.NORMAL)
        } catch (e: Exception) {
            Typeface.SANS_SERIF
        }
        val tf = Typeface.create(base, style)
        tfCache[ck] = tf
        return tf
    }

    private fun addFont(uri: Uri) {
        try {
            val n = displayName(uri).replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (!n.lowercase().endsWith(".ttf") && !n.lowercase().endsWith(".otf")) {
                toast("Pilih file font .ttf atau .otf")
                return
            }
            fontsDir.mkdirs()
            contentResolver.openInputStream(uri)!!.use { input ->
                File(fontsDir, n).outputStream().use { input.copyTo(it) }
            }
            tfCache.clear()
            toast("Font ditambahkan: $n")
            onFontAdded?.invoke()
        } catch (e: Exception) {
            toast("Gagal menambah font: ${e.message}")
        }
    }

    // ---------- File, gambar, dan berbagi ----------

    private fun persist(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }

    private fun displayName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Exception) {
        }
        return name ?: (uri.lastPathSegment ?: "file")
    }

    private fun guessKind(uri: Uri): Int {
        val n = displayName(uri).lowercase()
        val m = contentResolver.getType(uri) ?: ""
        return when {
            n.endsWith(".docx") || m.contains("wordprocessingml") -> 1
            n.endsWith(".pdf") || m == "application/pdf" -> 2
            n.endsWith(".xlsx") || m.contains("spreadsheetml") -> 3
            n.endsWith(".db") || n.endsWith(".sqlite") -> 4
            else -> 5
        }
    }

    private fun isImage(uri: Uri): Boolean {
        val n = displayName(uri).lowercase()
        val m = contentResolver.getType(uri) ?: ""
        return m.startsWith("image/") || n.endsWith(".jpg") || n.endsWith(".jpeg") ||
            n.endsWith(".png") || n.endsWith(".webp")
    }

    private fun onAnyPicked(uri: Uri) {
        persist(uri)
        if (isImage(uri)) {
            lastPickedUri = uri
            quickPhoto(uri)
        } else {
            openDoc(uri, 0)
        }
    }

    private fun openDoc(uri: Uri, kind: Int) {
        val k = if (kind != 0) kind else guessKind(uri)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra("open_uri", uri.toString())
                .putExtra("open_kind", k)
        )
    }

    private fun handleIncoming() {
        val i = intent ?: return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> i.data
            else -> null
        }
        if (uri != null && (i.type ?: "").startsWith("image/")) {
            lastPickedUri = uri
            quickPhoto(uri)
        }
    }

    private fun saveImage(uri: Uri) {
        try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / sample > 1200) sample *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o2) }
                ?: throw Exception("Gambar tidak terbaca")
            if (bmp.width > 576) {
                bmp = Bitmap.createScaledBitmap(bmp, 576, (bmp.height * 576f / bmp.width).toInt().coerceAtLeast(1), true)
            }
            imagesDir.mkdirs()
            val name = "img-" + System.currentTimeMillis() + ".png"
            File(imagesDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            onImagePicked?.invoke(name)
        } catch (e: Exception) {
            toast("Gagal memuat gambar: ${e.message}")
        }
    }

    private fun quickPhoto(uri: Uri?) {
        onImagePicked = { name -> makeQuick(name) }
        if (uri == null) pickImage.launch(arrayOf("image/*")) else saveImage(uri)
    }

    private fun makeQuick(name: String) {
        var idx = library.indexOfFirst { it.name == "Foto cepat" }
        val ln = Line(IMAGE, text = name, size = 100, align = 1, dither = true)
        if (idx < 0) {
            if (library.size >= MAX) { toast("Daftar struk penuh. Hapus satu dulu."); return }
            library.add(Tpl("Foto cepat", mutableListOf(ln)))
            idx = library.size - 1
        } else {
            library[idx].items.clear()
            library[idx].items.add(ln)
        }
        lastPickedUri?.let { Recents.add(this, 7, displayName(it), it.toString()) }
        saveLibrary()
        onImagePicked = null
        showEditor(idx)
    }

    // ---------- Util tampilan ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    private fun lpTop(top: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }

    private fun rounded(color: Int, r: Int, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun alert() = AlertDialog.Builder(this)

    private fun tv(text: String, size: Float = 14f, color: Int? = null, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color ?: txt)
            typeface = typefaceFor(uiFontKey, bold, false)
        }

    private fun field(hint: String, text: String, multi: Boolean = false) = EditText(this).apply {
        this.hint = hint
        inputType = if (multi) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        else InputType.TYPE_CLASS_TEXT
        setText(text)
        setTextColor(txt)
        setHintTextColor(sub)
        typeface = typefaceFor(uiFontKey)
    }

    private fun boxField(hint: String, text: String, multi: Boolean = false): EditText =
        field(hint, text, multi).apply {
            background = rounded(surf, 16, boxStroke)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

    private fun Spinner.items(list: List<String>) {
        adapter = ArrayAdapter(this@StrukActivity, android.R.layout.simple_spinner_dropdown_item, list)
    }

    private fun EditText.onChange(f: (String) -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { f(s.toString()) }
        })
    }

    private fun titleSpan(title: String, suffix: String, suffixColor: Int): SpannableStringBuilder {
        val sb = SpannableStringBuilder(title)
        if (suffix.isNotEmpty()) {
            val st = sb.length
            sb.append("  ").append(suffix)
            sb.setSpan(RelativeSizeSpan(0.55f), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.NORMAL), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(suffixColor), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun topBar(
        left: String, onLeft: () -> Unit, title: String, suffix: String, right: String, onRight: () -> Unit
    ): LinearLayout {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barColor)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        b.addView(tv(left, 24f, Color.WHITE).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onLeft() }
        })
        b.addView(tv("", 20f, Color.WHITE, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = titleSpan(title, suffix, 0xAAFFFFFF.toInt())
        }, lp(0, WRAP, 1f))
        b.addView(tv(right, 24f, Color.WHITE).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onRight() }
        })
        return b
    }

    private fun chip(text: String, onClick: () -> Unit): TextView =
        tv(text, 15f, sub).apply {
            background = rounded(Color.TRANSPARENT, 20, boxStroke)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener { onClick() }
        }

    private fun toggle(label: String, init: Boolean, padH: Int = 22, onChange: (Boolean) -> Unit): TextView {
        var on = init
        val t = tv(label, 16f, accent, true)
        fun paint() {
            t.background = rounded(if (on) softOn else soft, 14)
            t.setTextColor(if (on) accent else sub)
        }
        t.gravity = Gravity.CENTER
        t.setPadding(dp(padH), dp(12), dp(padH), dp(12))
        paint()
        t.setOnClickListener { on = !on; paint(); onChange(on) }
        return t
    }

    private fun segmented(
        opts: List<String>, selected: Int, textSize: Float = 15f, scroll: Boolean = false, onSelect: (Int) -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(soft, 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val views = mutableListOf<TextView>()
        var sel = selected
        fun paint() {
            views.forEachIndexed { k, t ->
                t.background = if (k == sel) rounded(segSel, 12) else null
                t.setTextColor(if (k == sel) accent else sub)
            }
        }
        opts.forEachIndexed { k, name ->
            val t = tv(name, textSize, accent, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(if (scroll) 14 else 6), dp(10), dp(if (scroll) 14 else 6), dp(10))
                setOnClickListener { sel = k; paint(); onSelect(k) }
            }
            views.add(t)
            if (scroll) box.addView(t, lp(WRAP, WRAP)) else box.addView(t, lp(0, WRAP, 1f))
        }
        paint()
        if (!scroll) return box
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(box)
        }
    }

    private fun seek(min: Int, max: Int, value: Int, label: String, suffix: String, onChange: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val vt = tv("$value$suffix", 16f, accent, true)
        head.addView(tv(label, 14f, sub, true), lp(0, WRAP, 1f))
        head.addView(vt)
        val bar = SeekBar(this)
        bar.max = max - min
        bar.progress = (value - min).coerceIn(0, max - min)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + min
                vt.text = "$v$suffix"
                onChange(v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        box.addView(head)
        box.addView(bar)
        return box
    }

    private fun tileView(icon: String, color: Int, title: String, desc: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tileBg, 24)
            elevation = dp(3).toFloat()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            setOnClickListener { onClick() }
            addView(tv(icon, 22f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                background = rounded(color, 16)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }, LinearLayout.LayoutParams(WRAP, WRAP))
            addView(tv(title, 18f, null, true), lpTop(12))
            addView(tv(desc, 12.5f, sub), lpTop(4))
        }

    private fun addGrid(body: LinearLayout, tiles: List<View>) {
        var i = 0
        while (i < tiles.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(tiles[i], LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginEnd = dp(6) })
            if (i + 1 < tiles.size) {
                row.addView(tiles[i + 1], LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = dp(6) })
            } else {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
            }
            body.addView(row, lpTop(12))
            i += 2
        }
    }

    private fun settingRow(icon: String, color: Int, title: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            setOnClickListener { onClick() }
            addView(tv(icon, 18f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                background = rounded(color, 12)
                setPadding(dp(10), dp(6), dp(10), dp(6))
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(14) })
            addView(tv(title, 16f), lp(0, WRAP, 1f))
            addView(tv("›", 22f, sub))
        }

    private fun groupCard(vararg rows: View): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tileBg, 22)
            elevation = dp(2).toFloat()
        }
        rows.forEachIndexed { i, r ->
            if (i > 0) {
                c.addView(View(this).apply { setBackgroundColor(divider) },
                    LinearLayout.LayoutParams(MATCH, dp(1)).apply { marginStart = dp(60) })
            }
            c.addView(r, lp(MATCH, WRAP))
        }
        return c
    }

    private fun navBar(sel: Int): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(if (dark) 0xFF1B2030.toInt() else Color.WHITE)
            elevation = dp(8).toFloat()
            setPadding(0, dp(6), 0, dp(6))
        }
        val items = listOf("🖨" to "Printer", "🕘" to "Riwayat", "⚙" to "Pengaturan")
        items.forEachIndexed { i, p ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                setOnClickListener { showMain(i) }
            }
            col.addView(tv(p.first, 20f).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(4), dp(20), dp(4))
                background = if (i == sel) rounded(softOn, 16) else null
            })
            col.addView(tv(p.second, 12f, if (i == sel) accent else sub, i == sel))
            bar.addView(col, lp(0, WRAP, 1f))
        }
        return bar
    }

    // ---------- Layar utama (3 tab) ----------

    private fun showMain(t: Int) {
        tab = t
        screen = 0
        cur = -1
        setBars(true)
        statusTv = null
        statusSub = null
        root.removeAllViews()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        when (t) {
            0 -> buildPrinterTab(body)
            1 -> buildRecentsTab(body)
            else -> buildSettingsTab(body)
        }
        val sv = ScrollView(this)
        sv.addView(body)
        root.addView(sv, lp(MATCH, 0, 1f))
        root.addView(navBar(t), lp(MATCH, WRAP))
    }

    private fun buildPrinterTab(body: LinearLayout) {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(tv("🖨", 22f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = rounded(blue, 14)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        })
        head.addView(tv("", 22f, null, true).apply {
            text = titleSpan("Thermal Print", "by andrian", sub)
            setPadding(dp(12), 0, 0, 0)
        }, lp(0, WRAP, 1f))
        head.addView(tv("?", 18f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = rounded(soft, 14)
            setTextColor(txt)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener { helpDialog() }
        })
        body.addView(head, lp(MATCH, WRAP))

        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF1E5BD8.toInt(), 0xFF5B3FD0.toInt())
            ).apply { cornerRadius = dp(24).toFloat() }
            setPadding(dp(20), dp(18), dp(20), dp(18))
            isClickable = true
            setOnClickListener {
                when {
                    !hasBtPermission() -> askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    devices.isEmpty() -> { loadPrinters(); if (devices.isEmpty()) helpConnect() }
                    connState != 1 -> connectAuto(true)
                }
            }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv("Printer", 13f, 0xCCFFFFFF.toInt()))
        statusTv = tv("", 20f, Color.WHITE, true)
        statusSub = tv("", 13f, 0xCCFFFFFF.toInt())
        col.addView(statusTv)
        col.addView(statusSub, lpTop(2))
        banner.addView(col, lp(0, WRAP, 1f))
        banner.addView(tv("🖨", 44f))
        body.addView(banner, lpTop(16))
        refreshStatus()

        body.addView(tv("Apa yang mau dicetak?", 18f, sub, true), lpTop(20))
        addGrid(body, listOf(
            tileView("📄", 0xFFF59E0B.toInt(), "Dokumen", "Word, PDF, Excel, database & teks") {
                startActivity(Intent(this, MainActivity::class.java))
            },
            tileView("🧾", 0xFF3B82F6.toInt(), "Struk & Template", "Edit baris per baris, maks. $MAX struk") {
                showLibrary()
            },
            tileView("🛒", 0xFF22C55E.toInt(), "Nota Penjualan", "Daftar barang & total otomatis") {
                startActivity(Intent(this, NotaActivity::class.java))
            },
            tileView("🖼", 0xFF14B8A6.toInt(), "Foto & Gambar", "Cetak foto dari galeri") {
                quickPhoto(null)
            },
            tileView("☁", 0xFFEF6B6B.toInt(), "Cloud Drives", "Google Drive, OneDrive, Dropbox") {
                cloudDialog()
            },
            tileView("✉", 0xFF2F80ED.toInt(), "Email & Chat", "Bagikan lampiran ke aplikasi ini") {
                shareHelp()
            },
            tileView("📝", 0xFFE5B800.toInt(), "Catatan", "Ketik atau tempel teks lalu cetak") {
                notesDialog()
            },
            tileView("🧪", 0xFF8B5CF6.toInt(), "Tes Cetak", "Pastikan printer & kertas sudah benar") {
                testPrint()
            }
        ))
    }

    @SuppressLint("MissingPermission")
    private fun refreshStatus() {
        val a = statusTv ?: return
        val s = statusSub ?: return
        val d = devices.getOrNull(printerIdx)
        a.text = if (d != null && hasBtPermission()) (d.name ?: d.address) else "Belum ada printer"
        s.text = when {
            !hasBtPermission() -> "Izin Bluetooth belum diberikan. Ketuk untuk mengatur."
            d == null -> "Pair printer di Pengaturan HP → Bluetooth"
            connState == 1 -> "Menghubungkan…"
            connState == 2 -> "● Terhubung"
            connState == 3 -> "○ Tidak terhubung. Ketuk untuk coba lagi."
            autoConnect -> "Siap"
            else -> "Sambung otomatis nonaktif. Tersambung saat mencetak."
        }
    }

    private fun buildRecentsTab(body: LinearLayout) {
        body.addView(tv("Riwayat", 28f, null, true))

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(tileBg, 22)
            elevation = dp(2).toFloat()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        fun stat(label: String, n: Int): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(n.toString(), 26f, accent, true))
            addView(tv(label, 13f, sub))
        }
        stats.addView(stat("Cetak 7 hari terakhir", Recents.printedSince(this, 7)), lp(0, WRAP, 1f))
        stats.addView(stat("Cetak 30 hari terakhir", Recents.printedSince(this, 30)), lp(0, WRAP, 1f))
        body.addView(stats, lpTop(14))

        fun small(icon: String, color: Int, label: String, onClick: () -> Unit): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rounded(tileBg, 20)
                elevation = dp(2).toFloat()
                setPadding(dp(8), dp(14), dp(8), dp(12))
                isClickable = true
                setOnClickListener { onClick() }
                addView(tv(icon, 22f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    background = rounded(color, 14)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                })
                addView(tv("Impor dari:", 11f, sub), lpTop(8))
                addView(tv(label, 14f, null, true))
            }

        val imp = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        imp.addView(small("📁", 0xFFF59E0B.toInt(), "File") { pickAny.launch(arrayOf("*/*")) },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(5) })
        imp.addView(small("🖼", 0xFF14B8A6.toInt(), "Foto") { quickPhoto(null) },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(5); marginEnd = dp(5) })
        imp.addView(small("☁", 0xFF22C55E.toInt(), "Drive") { cloudDialog() },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(5) })
        body.addView(imp, lpTop(14))

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val search = boxField("Cari file atau struk", recentQuery).apply {
            background = rounded(surf, 28, boxStroke)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        body.addView(search, lpTop(16))

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chipViews = mutableListOf<TextView>()
        fun paintChips() {
            chipViews.forEachIndexed { k, c ->
                c.background = if (k == recentFilter) rounded(softOn, 20, accent) else rounded(Color.TRANSPARENT, 20, boxStroke)
                c.setTextColor(if (k == recentFilter) accent else sub)
            }
        }
        listOf("Semua", "Dokumen", "Struk", "Foto").forEachIndexed { k, name ->
            val c = chip(name) { recentFilter = k; paintChips(); fillRecents(box) }
            chipViews.add(c)
            chips.addView(c, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
        paintChips()
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(chips)
        body.addView(hs, lpTop(12))

        val sortLabels = listOf("Terbaru", "Terlama", "Nama A-Z")
        val sortTv = tv("↕ ${sortLabels[recentSort]}", 14f, accent, true)
        sortTv.setOnClickListener {
            recentSort = (recentSort + 1) % 3
            sortTv.text = "↕ ${sortLabels[recentSort]}"
            fillRecents(box)
        }
        sortTv.setPadding(0, dp(10), 0, dp(4))
        body.addView(sortTv)

        body.addView(box, lp(MATCH, WRAP))
        fillRecents(box)
        search.onChange { recentQuery = it; fillRecents(box) }
    }

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60000
        return when {
            m < 1 -> "baru saja"
            m < 60 -> "$m menit lalu"
            m < 1440 -> "${m / 60} jam lalu"
            else -> "${m / 1440} hari lalu"
        }
    }

    private fun fillRecents(box: LinearLayout) {
        box.removeAllViews()
        var list = Recents.list(this).filter { r ->
            (recentQuery.isBlank() || r.name.contains(recentQuery, true)) &&
                when (recentFilter) {
                    1 -> r.kind in 1..5
                    2 -> r.kind == 6
                    3 -> r.kind == 7
                    else -> true
                }
        }
        list = when (recentSort) {
            1 -> list.sortedBy { it.time }
            2 -> list.sortedBy { it.name.lowercase() }
            else -> list.sortedByDescending { it.time }
        }
        if (list.isEmpty()) {
            box.addView(tv("Belum ada riwayat.\nFile yang dibuka dan struk yang dicetak muncul di sini.", 14f, sub)
                .apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(28), dp(8), dp(28)) })
            return
        }
        for (r in list) box.addView(recentRow(r, box), lpTop(8))
    }

    private fun recentRow(r: Recents.Item, box: LinearLayout): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(tileBg, 18)
            setPadding(dp(14), dp(12), dp(8), dp(12))
            isClickable = true
            setOnClickListener { openRecent(r) }
        }
        row.addView(tv(kindIcon[r.kind] ?: "📄", 22f).apply {
            gravity = Gravity.CENTER
            background = rounded(soft, 14)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(12) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(r.name, 16f).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(tv("${kindName[r.kind] ?: "File"} • ${ago(r.time)}", 12f, sub))
        row.addView(col, lp(0, WRAP, 1f))
        row.addView(tv("⋮", 22f, sub, true).apply {
            setPadding(dp(14), dp(6), dp(10), dp(6))
            setOnClickListener {
                alert().setItems(arrayOf("Buka", "Hapus dari riwayat")) { _, w ->
                    if (w == 0) openRecent(r) else { Recents.remove(this@StrukActivity, r); fillRecents(box) }
                }.show()
            }
        })
        return row
    }

    private fun openRecent(r: Recents.Item) {
        when (r.kind) {
            6 -> {
                val idx = library.indexOfFirst { it.name == r.name }
                if (idx >= 0) showEditor(idx) else toast("Struk ini sudah dihapus")
            }
            7 -> {
                val u = Uri.parse(r.uri)
                lastPickedUri = u
                quickPhoto(u)
            }
            else -> openDoc(Uri.parse(r.uri), r.kind)
        }
    }

    private fun buildSettingsTab(body: LinearLayout) {
        body.addView(tv("Pengaturan", 28f, null, true))
        body.addView(groupCard(
            settingRow("?", 0xFF3B82F6.toInt(), "Cara menyambungkan printer") { helpConnect() },
            settingRow("🖨", 0xFF6366F1.toInt(), "Printer yang didukung") { helpSupported() },
            settingRow("🧪", 0xFF8B5CF6.toInt(), "Tes cetak") { testPrint() }
        ), lpTop(16))
        body.addView(groupCard(
            settingRow("⚙", 0xFF64748B.toInt(), "Printer, kertas, tema & font") { settingsDialog() },
            settingRow("⬇", 0xFF14B8A6.toInt(), "Impor struk (.db)") { pickDb.launch(arrayOf("*/*")) },
            settingRow("⬆", 0xFF22C55E.toInt(), "Ekspor struk (.db)") { exportClick() }
        ), lpTop(12))
        body.addView(groupCard(
            settingRow("🗑", 0xFFEF4444.toInt(), "Hapus riwayat") {
                alert().setMessage("Hapus semua riwayat?")
                    .setPositiveButton("Ya") { _, _ -> Recents.clear(this); showMain(1) }
                    .setNegativeButton("Batal", null).show()
            },
            settingRow("ℹ", 0xFFF59E0B.toInt(), "Tentang") { aboutDialog() }
        ), lpTop(12))
        body.addView(tv("Versi 2.0 • by andrian", 13f, sub).apply { gravity = Gravity.CENTER }, lpTop(18))
    }

    private fun helpConnect() {
        alert()
            .setTitle("Cara menyambungkan printer")
            .setMessage(
                "1. Nyalakan printer thermal.\n" +
                    "2. Buka Pengaturan HP → Bluetooth, lalu pair printer (PIN biasanya 0000 atau 1234).\n" +
                    "3. Izinkan akses \"Perangkat sekitar\" untuk aplikasi ini.\n" +
                    "4. Buka tab Printer. Banner harus menampilkan \"Terhubung\".\n" +
                    "5. Jika gagal: matikan lalu nyalakan printer, dan pastikan tidak tersambung ke aplikasi lain."
            )
            .setPositiveButton("OK", null)
            .setNeutralButton("Buka Bluetooth HP") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .show()
    }

    private fun helpSupported() {
        alert()
            .setTitle("Printer yang didukung")
            .setMessage(
                "Printer thermal ESC/POS ukuran 58 mm dan 80 mm.\n\n" +
                    "• Bluetooth (semua layar)\n• WiFi/LAN port 9100 (layar Dokumen)\n\n" +
                    "Contoh: RPP02N, Rongta, Xprinter, Epson TM, dan sejenisnya. " +
                    "Printer inkjet atau laser tidak didukung."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun aboutDialog() {
        alert()
            .setTitle("Thermal Print")
            .setMessage("Versi 2.0\nby andrian\n\nCetak dokumen, nota, dan struk ke printer thermal.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareHelp() {
        alert()
            .setTitle("Email & Chat")
            .setMessage(
                "Buka lampiran di Gmail, WhatsApp, atau aplikasi lain, lalu pilih Bagikan → Thermal Print.\n\n" +
                    "File Word, PDF, Excel, teks, dan gambar akan langsung terbuka di sini."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun cloudDialog() {
        alert()
            .setTitle("Cloud Drives")
            .setMessage(
                "Di pemilih file yang terbuka, tekan menu ☰ di kiri atas lalu pilih Google Drive, OneDrive, atau Dropbox (jika aplikasinya terpasang)."
            )
            .setPositiveButton("Pilih file") { _, _ -> pickAny.launch(arrayOf("*/*")) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun notesDialog() {
        alert()
            .setTitle("Catatan")
            .setItems(arrayOf("Tulis catatan baru", "Tempel dari clipboard")) { _, w ->
                if (w == 0) {
                    startActivity(Intent(this, MainActivity::class.java).putExtra("note", ""))
                } else {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
                    if (t.isBlank()) toast("Clipboard kosong")
                    else startActivity(Intent(this, MainActivity::class.java).putExtra("note", t))
                }
            }
            .show()
    }

    private fun testLines(): List<Line> = listOf(
        Line(SPECIAL, text = "THERMAL PRINT", size = 14, align = 1, bold = true, font = "sys:sans-serif-black"),
        Line(TEXT, text = "by andrian", align = 1),
        Line(LINE, text = "-"),
        Line(TWO, text = "Lebar kertas", right = if (widthIdx == 0) "58 mm" else "80 mm"),
        Line(TWO, text = "Status", right = "OK", bold = true),
        Line(TEXT, text = "Teks normal"),
        Line(TEXT, text = "Tebal & garis bawah", bold = true, under = true),
        Line(TEXT, text = "Tinggi ganda", size = 3),
        Line(TEXT, text = "BESAR", size = 4, align = 1, bold = true),
        Line(LINE, text = "-"),
        Line(TEXT, text = "#date2#  #time24#", align = 1),
        Line(TEXT, text = "Tes cetak berhasil", align = 1)
    )

    private fun testPrint() {
        val no = getSharedPreferences("struk", MODE_PRIVATE).getInt("myno", 1)
        val data = try {
            buildJob(no, testLines())
        } catch (e: Exception) {
            toast("Gagal menyusun tes: ${e.message}")
            return
        }
        sendToPrinter(data, "Tes cetak terkirim")
    }

    // ---------- Daftar struk ----------

    private fun showLibrary() {
        screen = 1
        cur = -1
        setBars(false)
        root.removeAllViews()
        root.addView(topBar("←", { showMain(0) }, "Struk & Template", "", "?", { helpDialog() }), lp(MATCH, WRAP))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(chip("Impor .db") { pickDb.launch(arrayOf("*/*")) },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        chips.addView(chip("Ekspor .db") { exportClick() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        chips.addView(chip("+ Baru") { newTemplate() })
        body.addView(chips)
        body.addView(tv("Struk tersimpan: ${library.size}/$MAX", 13f, sub), lpTop(10))
        val search = boxField("Pencarian", "").apply {
            background = rounded(surf, 28, boxStroke)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        body.addView(search, lpTop(10))
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox, lpTop(6))
        fillList("")
        search.onChange { fillList(it) }

        val sv = ScrollView(this)
        sv.addView(body)
        root.addView(sv, lp(MATCH, 0, 1f))
    }

    private fun fillList(q: String) {
        listBox.removeAllViews()
        var shown = 0
        library.forEachIndexed { i, t ->
            if (q.isBlank() || t.name.contains(q, true)) {
                listBox.addView(libRow(i, t), lpTop(8))
                shown++
            }
        }
        if (shown == 0) {
            listBox.addView(
                tv(
                    if (library.isEmpty()) "Belum ada struk.\nTekan Impor .db atau + Baru." else "Tidak ditemukan",
                    15f, sub
                ).apply { setPadding(dp(8), dp(24), dp(8), dp(24)) }
            )
        }
    }

    private fun libRow(i: Int, t: Tpl): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(tileBg, 18)
            setPadding(dp(14), dp(12), dp(6), dp(12))
            isClickable = true
            setOnClickListener { showEditor(i) }
        }
        row.addView(tv("🧾", 22f).apply {
            gravity = Gravity.CENTER
            background = rounded(soft, 14)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(12) })
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(tv(t.name, 17f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        info.addView(tv("${t.items.size} baris", 12f, sub))
        row.addView(info, lp(0, WRAP, 1f))
        row.addView(tv("🖨", 24f).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { printTemplate(t) }
        })
        row.addView(tv("⋮", 24f, sub, true).apply {
            setPadding(dp(12), dp(8), dp(10), dp(8))
            setOnClickListener { templateMenu(i) }
        })
        return row
    }

    private fun exportClick() {
        if (library.isEmpty()) toast("Belum ada struk untuk diekspor")
        else createDb.launch("struk-template.db")
    }

    private fun helpDialog() {
        alert()
            .setTitle("Bantuan")
            .setMessage(
                "• Struk & Template: ketuk struk untuk membuka, ketuk baris untuk mengubah isinya.\n" +
                    "• + Entri: Teks, Gambar, Teks Khusus (font bebas), Garis, Kiri-Kanan.\n" +
                    "• Ikon 🖨 mencetak, ⋮ untuk Edit Judul, Clone, Hapus.\n" +
                    "• Impor/Ekspor .db: pindahkan struk antar HP (maks. $MAX struk).\n" +
                    "• Kode otomatis: #date2# tanggal, #time12# / #time24# jam, #myno# nomor urut."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun templateMenu(i: Int) {
        val t = library[i]
        alert()
            .setTitle(t.name)
            .setItems(arrayOf("Edit Judul", "Clone Struk", "Hapus Struk")) { _, which ->
                when (which) {
                    0 -> renameDialog(i) { showLibrary() }
                    1 -> cloneTemplate(i)
                    else -> deleteTemplate(i)
                }
            }
            .show()
    }

    private fun deleteTemplate(i: Int) {
        alert()
            .setMessage("Hapus struk \"${library[i].name}\"?")
            .setPositiveButton("Ya") { _, _ ->
                library.removeAt(i)
                saveLibrary()
                showLibrary()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun renameDialog(i: Int, after: () -> Unit) {
        val e = field("Judul struk", library[i].name)
        val body = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        body.addView(e, lp(MATCH, WRAP))
        alert()
            .setTitle("Edit Judul")
            .setView(body)
            .setPositiveButton("Simpan") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty()) library[i].name = n
                saveLibrary()
                after()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun cloneTemplate(i: Int) {
        if (library.size >= MAX) { toast("Maksimal $MAX struk. Hapus dulu salah satu."); return }
        val t = library[i]
        library.add(i + 1, Tpl(t.name + " (salinan)", t.items.map { it.dup() }.toMutableList()))
        saveLibrary()
        showLibrary()
        toast("Struk disalin")
    }

    private fun newTemplate() {
        if (library.size >= MAX) { toast("Maksimal $MAX struk. Hapus dulu salah satu."); return }
        library.add(Tpl("Struk ${library.size + 1}", mutableListOf()))
        saveLibrary()
        showEditor(library.size - 1)
    }

    // ---------- Layar edit ----------

    private fun showEditor(i: Int) {
        cur = i
        screen = 2
        setBars(false)
        lines = library[i].items
        root.removeAllViews()

        root.addView(
            topBar("←", { saveLibrary(); showLibrary() }, library[i].name, "", "⋮", { editorMenu(i) }),
            lp(MATCH, WRAP)
        )

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        actions.addView(chip("↗  Bagikan") { shareText() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        actions.addView(chip("Masukkan Kertas") { feedPaper() })
        root.addView(actions, lp(MATCH, WRAP))

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.WHITE, 6)
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        val paper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(16))
        }
        paper.addView(container, lp(MATCH, WRAP))
        val scroll = ScrollView(this)
        scroll.addView(paper)
        root.addView(scroll, lp(MATCH, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        bar.addView(tv("＋  Entri", 16f, Color.WHITE, true).apply {
            background = rounded(barColor, 28)
            setPadding(dp(24), dp(14), dp(24), dp(14))
            elevation = dp(4).toFloat()
            setOnClickListener { entriDialog() }
        })
        bar.addView(View(this), lp(0, 1, 1f))
        bar.addView(tv("🖨", 24f, Color.WHITE).apply {
            background = rounded(barColor, 24)
            setPadding(dp(22), dp(14), dp(22), dp(14))
            elevation = dp(4).toFloat()
            setOnClickListener { printTemplate(library[i]) }
        })
        root.addView(bar, lp(MATCH, WRAP))

        rebuild()
    }

    private fun editorMenu(i: Int) {
        alert()
            .setTitle("Pilih Aksi")
            .setItems(arrayOf("Edit Judul", "Clone Struk", "Hapus Struk", "Pengaturan")) { _, w ->
                when (w) {
                    0 -> renameDialog(i) { showEditor(i) }
                    1 -> cloneTemplate(i)
                    2 -> deleteTemplate(i)
                    else -> settingsDialog()
                }
            }
            .show()
    }

    private fun rebuild() {
        container.removeAllViews()
        if (lines.isEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = "Belum ada baris.\nTekan + Entri untuk menambah."
                    setTextColor(0xFF777777.toInt())
                    setPadding(dp(12), dp(16), dp(12), dp(16))
                }
            )
        } else {
            lines.forEachIndexed { i, ln ->
                container.addView(rowView(i, ln))
                container.addView(
                    View(this).apply { setBackgroundColor(0xFFEEEEEE.toInt()) },
                    lp(MATCH, dp(1))
                )
            }
        }
        saveLibrary()
    }

    private fun gravOf(align: Int) = when (align) {
        1 -> Gravity.CENTER_HORIZONTAL
        2 -> Gravity.END
        else -> Gravity.START
    }

    private fun pv(text: String, bold: Boolean, under: Boolean, sizeIdx: Int, g: Int): TextView =
        TextView(this).apply {
            this.text = if (text.isEmpty()) " " else text
            setTypeface(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
            val sz = sizes[sizeIdx.coerceIn(0, sizes.size - 1)]
            textSize = when (sz.name) {
                "S" -> 11f; "N" -> 14f; "DW" -> 14f; "DH" -> 20f; "M" -> 22f; "L" -> 30f; else -> 38f
            }
            if (sz.name == "DW") textScaleX = 1.6f
            if (under) paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setTextColor(Color.BLACK)
            gravity = g
        }

    private fun rowView(i: Int, ln: Line): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(4), dp(10))
            isClickable = true
            setOnClickListener { editSheet(i) }
        }
        row.addView(TextView(this).apply {
            text = (i + 1).toString().padStart(2, '0')
            textSize = 11f
            setTextColor(0xFF888888.toInt())
            minWidth = dp(30)
        })
        val content: View = when (ln.kind) {
            LINE -> pv(repeatTo(ln.text, 32), false, false, 1, Gravity.START).apply { maxLines = 1 }
            TWO -> LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(pv(ln.text, ln.bold, ln.under, ln.size, Gravity.START), lp(0, WRAP, 1f))
                addView(pv(ln.right, ln.rbold, ln.runder, ln.rsize, Gravity.END), lp(WRAP, WRAP))
            }
            SPECIAL -> TextView(this).apply {
                text = if (ln.text.isEmpty()) " " else ln.text
                typeface = typefaceFor(ln.font, ln.bold, ln.ital)
                textSize = ln.size.coerceIn(6, 60) * 1.8f
                if (ln.under) paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                setTextColor(Color.BLACK)
                gravity = gravOf(ln.align)
            }
            IMAGE -> LinearLayout(this).apply {
                gravity = gravOf(ln.align)
                addView(ImageView(this@StrukActivity).apply {
                    val bmp = BitmapFactory.decodeFile(File(imagesDir, ln.text).path)
                    if (bmp != null) setImageBitmap(bmp) else setImageResource(android.R.drawable.ic_menu_gallery)
                    adjustViewBounds = true
                    maxWidth = (resources.displayMetrics.widthPixels * 0.8 * ln.size.coerceIn(10, 100) / 100).toInt()
                }, lp(WRAP, WRAP))
            }
            else -> pv(ln.text, ln.bold, ln.under, ln.size, gravOf(ln.align))
        }
        row.addView(content, lp(0, WRAP, 1f))
        row.addView(tv("☰", 22f, 0xFF999999.toInt()).apply {
            setPadding(dp(14), dp(6), dp(10), dp(6))
            setOnClickListener { rowMenu(i) }
        })
        return row
    }

    private fun rowMenu(i: Int) {
        alert()
            .setItems(arrayOf("Pindah ke atas", "Pindah ke bawah", "Duplikat baris", "Hapus baris")) { _, w ->
                when (w) {
                    0 -> if (i > 0) lines.add(i - 1, lines.removeAt(i))
                    1 -> if (i < lines.size - 1) lines.add(i + 1, lines.removeAt(i))
                    2 -> lines.add(i + 1, lines[i].dup())
                    else -> lines.removeAt(i)
                }
                rebuild()
            }
            .show()
    }

    private fun addLine(l: Line) {
        lines.add(l)
        rebuild()
        editSheet(lines.size - 1)
    }

    private fun entriDialog() {
        val items = arrayOf(
            "Teks", "Gambar (galeri)", "Teks Khusus (font bebas)", "Garis Horizontal",
            "Teks Kiri Kanan", "Hapus semua baris"
        )
        alert()
            .setTitle("Tambah Entri")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> addLine(Line(TEXT))
                    1 -> {
                        onImagePicked = { n -> addLine(Line(IMAGE, text = n, size = 60, align = 1)) }
                        pickImage.launch(arrayOf("image/*"))
                    }
                    2 -> addLine(Line(SPECIAL, size = 12, align = 1, bold = true, font = "sys:sans-serif-black"))
                    3 -> addLine(Line(LINE, text = "-"))
                    4 -> addLine(Line(TWO))
                    else -> alert()
                        .setMessage("Hapus semua baris?")
                        .setPositiveButton("Ya") { _, _ -> lines.clear(); rebuild() }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            .show()
    }

    private fun dynamicDialog(onPick: (String) -> Unit) {
        val names = arrayOf("Tanggal (#date2#)", "Jam 12 (#time12#)", "Jam 24 (#time24#)", "Nomor urut (#myno#)")
        val codes = arrayOf("#date2#", "#time12#", "#time24#", "#myno#")
        alert()
            .setTitle("Dynamic Fields")
            .setItems(names) { _, w -> onPick(codes[w]) }
            .show()
    }

    private fun fontGrid(current: () -> String, onSelect: (String) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun refill() {
            box.removeAllViews()
            val keys = fontKeys() + "+"
            var row: LinearLayout? = null
            keys.forEachIndexed { k, key ->
                if (k % 4 == 0) {
                    row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    box.addView(row, lpTop(8))
                }
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(10), dp(4), dp(6))
                    background = if (key == current()) rounded(softOn, 14, accent) else rounded(soft, 14)
                }
                if (key == "+") {
                    cell.addView(tv("+", 22f, accent, true).apply { gravity = Gravity.CENTER })
                    cell.addView(tv(".ttf", 10f, sub).apply { gravity = Gravity.CENTER })
                    cell.setOnClickListener { pickFont.launch(arrayOf("*/*")) }
                } else {
                    cell.addView(TextView(this).apply {
                        text = "Abc"
                        textSize = 22f
                        setTextColor(txt)
                        gravity = Gravity.CENTER
                        typeface = typefaceFor(key)
                    })
                    cell.addView(tv(fontLabel(key), 10f, sub).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                    })
                    cell.setOnClickListener { onSelect(key); refill() }
                }
                row!!.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    marginStart = dp(4); marginEnd = dp(4)
                })
            }
            val rem = keys.size % 4
            if (rem != 0) {
                repeat(4 - rem) {
                    row!!.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = dp(4); marginEnd = dp(4)
                    })
                }
            }
        }
        refill()
        onFontAdded = { refill() }
        return box
    }

    private fun makeSheet(title: String, icon: String, onDismiss: () -> Unit): Sheet {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(surf)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        head.addView(tv(icon, 22f, sub, true).apply { setPadding(0, 0, dp(12), 0) })
        head.addView(tv(title, 20f, null, true), lp(0, WRAP, 1f))
        head.addView(tv("Selesai", 16f, Color.WHITE, true).apply {
            background = rounded(barColor, 20)
            setPadding(dp(22), dp(10), dp(22), dp(10))
            setOnClickListener { dlg.dismiss() }
        })
        sheet.addView(head)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(16))
        }
        val sc = ScrollView(this)
        sc.addView(body)
        sheet.addView(sc, lp(MATCH, WRAP))
        dlg.setContentView(sheet)
        dlg.window?.apply {
            setLayout(MATCH, WRAP)
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dlg.setOnDismissListener { onDismiss() }
        return Sheet(dlg, body)
    }

    private fun editSheet(i: Int) {
        val ln = lines[i]
        var structural = false
        var commit: () -> Unit = {}
        var focused: EditText? = null
        var mainEdit: EditText? = null

        val title = when (ln.kind) {
            TWO -> "Teks Kiri Kanan"; LINE -> "Garis Horizontal"; SPECIAL -> "Teks Khusus"
            IMAGE -> "Gambar"; else -> "Teks"
        }
        val icon = when (ln.kind) { TWO -> "↔"; LINE -> "≡"; IMAGE -> "🖼"; else -> "T" }
        val sh = makeSheet(title, icon) {
            onFontAdded = null
            onImagePicked = null
            if (!structural) commit()
            rebuild()
        }
        val dlg = sh.dlg
        val body = sh.body

        fun lbl(t: String) = tv(t, 14f, sub, true).apply { setPadding(0, dp(14), 0, dp(4)) }

        fun track(e: EditText) {
            e.setOnFocusChangeListener { v, has -> if (has) focused = v as EditText }
        }

        when (ln.kind) {
            TWO -> {
                var lb = ln.bold; var lu = ln.under; var ls = ln.size
                var rb = ln.rbold; var ru = ln.runder; var rs = ln.rsize
                var just = ln.justify
                val e1 = boxField("Kiri", ln.text)
                val e2 = boxField("Kanan", ln.right)
                track(e1); track(e2)
                mainEdit = e1
                focused = e1

                fun col(
                    label: String, e: EditText, b: Boolean, u: Boolean, s: Int,
                    onB: (Boolean) -> Unit, onU: (Boolean) -> Unit, onS: (Int) -> Unit
                ): LinearLayout {
                    val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    c.addView(tv(label, 14f, sub, true))
                    c.addView(e, lpTop(6))
                    val tg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    tg.addView(toggle("B", b, 18, onB), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
                    tg.addView(toggle("U", u, 18, onU))
                    c.addView(tg, lpTop(10))
                    c.addView(segmented(sizes.map { it.name }, s, 13f, true, onS), lpTop(10))
                    return c
                }

                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(
                    col("Kiri", e1, lb, lu, ls, { lb = it }, { lu = it }, { ls = it }),
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(6) }
                )
                row.addView(
                    col("Kanan", e2, rb, ru, rs, { rb = it }, { ru = it }, { rs = it }),
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(6) }
                )
                body.addView(row, lpTop(8))
                body.addView(toggle("≡  Ratakan kanan", just, 16) { just = it }.apply {
                    layoutParams = lpTop(14)
                })
                commit = {
                    ln.text = e1.text.toString(); ln.right = e2.text.toString()
                    ln.bold = lb; ln.under = lu; ln.size = ls
                    ln.rbold = rb; ln.runder = ru; ln.rsize = rs
                    ln.justify = just
                }
            }
            LINE -> {
                val e = boxField("Karakter garis", ln.text)
                mainEdit = e
                body.addView(e, lpTop(8))
                val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (ch in listOf("-", "=", "*", "_", ".", "~", "#")) {
                    chips.addView(
                        chip(ch) { e.setText(ch) },
                        LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) }
                    )
                }
                val hs = HorizontalScrollView(this)
                hs.addView(chips)
                body.addView(hs, lpTop(12))
                commit = { ln.text = e.text.toString().ifEmpty { "-" } }
            }
            IMAGE -> {
                var pct = ln.size.coerceIn(10, 100)
                var align = ln.align
                var dither = ln.dither
                var name = ln.text
                val img = ImageView(this).apply {
                    setBackgroundColor(Color.WHITE)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }
                fun showImg() {
                    val bmp = BitmapFactory.decodeFile(File(imagesDir, name).path)
                    if (bmp != null) img.setImageBitmap(bmp) else img.setImageResource(android.R.drawable.ic_menu_gallery)
                }
                showImg()
                body.addView(img, lp(MATCH, dp(160)).apply { topMargin = dp(8) })
                body.addView(chip("Ganti gambar") {
                    onImagePicked = { n -> name = n; ln.text = n; showImg() }
                    pickImage.launch(arrayOf("image/*"))
                }, lpTop(10))
                body.addView(seek(10, 100, pct, "Lebar gambar", "%") { pct = it }, lpTop(12))
                body.addView(lbl("Perataan"))
                body.addView(segmented(listOf("Kiri", "Tengah", "Kanan"), align) { align = it })
                body.addView(toggle("Dithering (untuk foto)", dither, 16) { dither = it }.apply {
                    layoutParams = lpTop(14)
                })
                commit = { ln.size = pct; ln.align = align; ln.dither = dither; ln.text = name }
            }
            SPECIAL -> {
                var bold = ln.bold; var under = ln.under; var ital = ln.ital
                var align = ln.align; var size = ln.size.coerceIn(6, 60); var font = ln.font
                val e = boxField("Teks", ln.text, true)
                track(e)
                mainEdit = e
                focused = e
                body.addView(e, lpTop(8))
                val tg = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                tg.addView(toggle("B", bold, 16) { bold = it }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
                tg.addView(toggle("U", under, 16) { under = it }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
                tg.addView(toggle("I", ital, 16) { ital = it }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(12) })
                tg.addView(segmented(listOf("Kiri", "Tengah", "Kanan"), align, 13f) { align = it }, lp(0, WRAP, 1f))
                body.addView(tg, lpTop(12))
                body.addView(seek(6, 60, size, "Ukuran", "") { size = it }, lpTop(12))
                body.addView(lbl("Font"))
                body.addView(fontGrid({ font }) { font = it })
                commit = {
                    ln.text = e.text.toString()
                    ln.bold = bold; ln.under = under; ln.ital = ital
                    ln.align = align; ln.size = size; ln.font = font
                }
            }
            else -> {
                var bold = ln.bold; var under = ln.under; var align = ln.align; var size = ln.size
                val e = boxField("Teks", ln.text, true)
                track(e)
                mainEdit = e
                focused = e
                body.addView(e, lpTop(8))
                body.addView(lbl("Format"))
                val tg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                tg.addView(toggle("B", bold, 22) { bold = it }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(10) })
                tg.addView(toggle("U", under, 22) { under = it })
                body.addView(tg)
                body.addView(lbl("Perataan"))
                body.addView(segmented(listOf("Kiri", "Tengah", "Kanan"), align) { align = it })
                body.addView(lbl("Ukuran"))
                body.addView(segmented(sizes.map { it.name }, size, 14f) { size = it })
                commit = {
                    ln.text = e.text.toString()
                    ln.bold = bold; ln.under = under; ln.align = align; ln.size = size
                }
            }
        }

        val hasDyn = ln.kind == TEXT || ln.kind == TWO || ln.kind == SPECIAL
        if (hasDyn) {
            body.addView(
                tv("Sisipkan tanggal, waktu & nomor urut dengan kolom dinamis", 15f).apply {
                    background = rounded(infoBg, 16)
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                },
                lpTop(16)
            )
        }
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        if (hasDyn) {
            tools.addView(tv("⚡  Dynamic Fields", 16f, null, true).apply {
                background = rounded(soft, 16)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener {
                    dynamicDialog { code ->
                        val t = focused ?: mainEdit
                        if (t != null) t.text.insert(t.selectionStart.coerceAtLeast(0), code)
                    }
                }
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(10) })
        }
        tools.addView(tv("⋮", 22f, null, true).apply {
            background = rounded(soft, 16)
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(12), dp(22), dp(12))
            setOnClickListener {
                alert()
                    .setItems(arrayOf("Pindah ke atas", "Pindah ke bawah", "Hapus baris")) { _, w ->
                        when (w) {
                            0 -> { commit(); if (i > 0) lines.add(i - 1, lines.removeAt(i)) }
                            1 -> { commit(); if (i < lines.size - 1) lines.add(i + 1, lines.removeAt(i)) }
                            else -> lines.removeAt(i)
                        }
                        structural = true
                        dlg.dismiss()
                    }
                    .show()
            }
        })
        body.addView(tools, lpTop(12))
        dlg.show()
    }

    // ---------- Pengaturan lengkap ----------

    @SuppressLint("MissingPermission")
    private fun settingsDialog() {
        if (hasBtPermission() && devices.isEmpty()) loadPrinters()
        var dlg: AlertDialog? = null
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        fun lbl(t: String) = tv(t, 14f, sub, true).apply { setPadding(0, dp(12), 0, dp(2)) }

        val names = if (devices.isEmpty()) listOf("(belum ada printer ter-pair)")
        else devices.map { it.name ?: it.address }
        val sp1 = Spinner(this)
        sp1.items(names)
        sp1.setSelection(printerIdx.coerceIn(0, maxOf(names.size - 1, 0)))
        val sp2 = Spinner(this)
        sp2.items(listOf("58 mm", "80 mm"))
        sp2.setSelection(widthIdx)
        val cb = CheckBox(this).apply {
            text = "Potong kertas setelah cetak"
            isChecked = cutPaper
            setTextColor(txt)
        }
        val sw = SwitchCompat(this).apply {
            text = "Hubungkan otomatis printer terakhir"
            isChecked = autoConnect
            setTextColor(txt)
        }
        val spTheme = Spinner(this)
        spTheme.items(listOf("Terang", "Gelap", "Ikuti sistem"))
        spTheme.setSelection(themeMode)
        val keys = fontKeys()
        val spFont = Spinner(this)
        spFont.items(keys.map { fontLabel(it) })
        spFont.setSelection(keys.indexOf(uiFontKey).coerceAtLeast(0))

        body.addView(lbl("Printer Bluetooth"))
        body.addView(sp1)
        val info = when {
            !hasBtPermission() -> "Izin Bluetooth belum diberikan, jadi daftar printer kosong."
            btAdapter()?.isEnabled != true -> "Bluetooth sedang mati."
            devices.isEmpty() -> "Belum ada printer ter-pair. Pair dulu di Pengaturan HP → Bluetooth."
            else -> "${devices.size} printer ter-pair ditemukan."
        }
        body.addView(tv(info, 13f, sub), lpTop(4))
        if (!hasBtPermission()) {
            body.addView(chip("Izinkan akses Bluetooth") {
                dlg?.dismiss()
                askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }, lpTop(8))
        } else {
            if (btAdapter()?.isEnabled != true) {
                body.addView(chip("Nyalakan Bluetooth") {
                    startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }, lpTop(8))
            }
            body.addView(chip("Muat ulang daftar printer") {
                dlg?.dismiss()
                loadPrinters()
                settingsDialog()
            }, lpTop(8))
            body.addView(chip("Buka pengaturan Bluetooth HP") {
                startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            }, lpTop(8))
        }
        body.addView(lbl("Lebar kertas"))
        body.addView(sp2)
        body.addView(cb, lpTop(8))
        body.addView(sw, lpTop(8))
        body.addView(lbl("Tema"))
        body.addView(spTheme)
        body.addView(lbl("Font aplikasi"))
        body.addView(spFont)
        body.addView(chip("+ Tambah font (.ttf)") { pickFont.launch(arrayOf("*/*")) }, lpTop(10))

        val sv = ScrollView(this)
        sv.addView(body)
        dlg = alert()
            .setTitle("Pengaturan")
            .setView(sv)
            .setPositiveButton("OK") { _, _ ->
                printerIdx = sp1.selectedItemPosition
                widthIdx = sp2.selectedItemPosition
                cutPaper = cb.isChecked
                val newAuto = sw.isChecked
                val newTheme = spTheme.selectedItemPosition
                val newFont = keys.getOrElse(spFont.selectedItemPosition) { uiFontKey }
                val needRecreate = newTheme != themeMode || newFont != uiFontKey
                autoConnect = newAuto
                themeMode = newTheme
                uiFontKey = newFont
                saveLibrary()
                if (autoConnect) connectAuto() else closeSock()
                if (needRecreate) recreate() else if (screen == 0) showMain(tab)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- Simpan / muat ----------

    private fun lineToJson(ln: Line) = JSONObject().put("k", ln.kind).put("x", ln.text).put("r", ln.right)
        .put("b", ln.bold).put("u", ln.under).put("i", ln.ital).put("s", ln.size).put("a", ln.align)
        .put("rb", ln.rbold).put("ru", ln.runder).put("rs", ln.rsize).put("f", ln.font)
        .put("j", ln.justify).put("d", ln.dither)

    private fun jsonToLine(o: JSONObject): Line {
        val size = if (o.has("s")) o.optInt("s", 1) else if (o.optBoolean("g")) 4 else 1
        return Line(
            o.optInt("k", TEXT), o.optString("x"), o.optString("r"), o.optBoolean("b"), o.optBoolean("u"),
            o.optBoolean("i"), size, o.optInt("a"), o.optBoolean("rb"), o.optBoolean("ru"), o.optInt("rs", 1),
            o.optString("f", "sys:sans-serif"), o.optBoolean("j", true), o.optBoolean("d")
        )
    }

    private fun parseLines(a: JSONArray): MutableList<Line> {
        val out = mutableListOf<Line>()
        for (i in 0 until a.length()) out.add(jsonToLine(a.getJSONObject(i)))
        return out
    }

    private fun loadLibrary() {
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        try {
            val s = prefs.getString("library", null)
            if (s != null) {
                val arr = JSONArray(s)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    library.add(Tpl(o.optString("n", "Struk"), parseLines(o.getJSONArray("l"))))
                }
            } else {
                val d = prefs.getString("draft", null)
                if (d != null) library.add(Tpl("Struk 1", parseLines(JSONArray(d))))
            }
        } catch (_: Exception) {
        }
    }

    private fun saveLibrary() {
        val arr = JSONArray()
        for (t in library) {
            val ls = JSONArray()
            for (ln in t.items) ls.put(lineToJson(ln))
            arr.put(JSONObject().put("n", t.name).put("l", ls))
        }
        val ed = getSharedPreferences("struk", MODE_PRIVATE).edit()
            .putString("library", arr.toString())
            .putInt("width", widthIdx)
            .putBoolean("cut", cutPaper)
            .putBoolean("auto", autoConnect)
            .putInt("theme2", themeMode)
            .putString("uifont", uiFontKey)
        val addr = devices.getOrNull(printerIdx)?.address
        if (addr != null) ed.putString("btAddr", addr)
        ed.apply()
    }

    // ---------- Impor / ekspor .db ----------

    private fun importDb(uri: Uri) {
        val free = MAX - library.size
        if (free <= 0) { toast("Sudah $MAX struk. Hapus dulu salah satu."); return }
        try {
            contentResolver.openInputStream(uri)!!.use { input ->
                dbFile.outputStream().use { input.copyTo(it) }
            }
            val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            val ids = mutableListOf<Long>()
            val names = mutableListOf<String>()
            db.rawQuery("SELECT _id, name FROM savedlist ORDER BY _id", null).use { c ->
                while (c.moveToNext()) {
                    ids.add(c.getLong(0))
                    names.add(c.getString(1) ?: "(tanpa nama)")
                }
            }
            db.close()
            if (ids.isEmpty()) { toast("Tidak ada struk di file ini"); return }

            val checked = BooleanArray(names.size) { it < free }
            alert()
                .setTitle("Pilih struk (sisa slot: $free)")
                .setMultiChoiceItems(names.toTypedArray(), checked) { d, which, isChecked ->
                    if (isChecked && checked.count { it } > free) {
                        checked[which] = false
                        (d as AlertDialog).listView.setItemChecked(which, false)
                        toast("Sisa slot hanya $free")
                    }
                }
                .setPositiveButton("Impor") { _, _ ->
                    var n = 0
                    for (k in ids.indices) {
                        if (checked[k] && library.size < MAX) {
                            library.add(Tpl(names[k], readTemplate(ids[k]).toMutableList()))
                            n++
                        }
                    }
                    saveLibrary()
                    showLibrary()
                    toast("$n struk diimpor")
                }
                .setNegativeButton("Batal", null)
                .show()
        } catch (e: Exception) {
            toast("Gagal membuka file: ${e.message}")
        }
    }

    // Asumsi pemetaan ukuran Thermer (kolom subtype): 0=N, 1=DW, 2=DH, 3=M, 4=S
    private fun subToSize(sub: Int) = when (sub) { 1 -> 2; 2 -> 3; 3 -> 4; 4 -> 0; else -> 1 }
    private fun sizeToSub(s: Int) = when (s) { 0 -> 4; 1 -> 0; 2 -> 1; 3 -> 2; else -> 3 }

    private fun readTemplate(listId: Long): List<Line> {
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        val out = mutableListOf<Line>()
        db.rawQuery(
            "SELECT type, boldstatus, underlinestatus, align, content, subtype, htmlcontent, imgcontent " +
                "FROM savedentries WHERE savedlistid=? ORDER BY sort, _id",
            arrayOf(listId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(0)
                val bold = c.getInt(1) == 1
                val under = c.getInt(2) == 1
                val align = c.getInt(3).coerceIn(0, 2)
                val content = c.getString(4) ?: ""
                val sub = c.getInt(5)
                val html = c.getString(6) ?: ""
                val img = c.getString(7) ?: ""
                when (type) {
                    3 -> {
                        if (img.isNotEmpty()) {
                            try {
                                val bytes = Base64.decode(img, Base64.DEFAULT)
                                imagesDir.mkdirs()
                                val name = "img-" + System.nanoTime() + ".png"
                                File(imagesDir, name).writeBytes(bytes)
                                val pct = try { JSONObject(content).optInt("0", 60) } catch (e: Exception) { 60 }
                                out.add(Line(IMAGE, text = name, size = pct.coerceIn(10, 100), align = if (align == 0) 1 else align))
                            } catch (e: Exception) {
                            }
                        }
                    }
                    14 -> {
                        var size = 12
                        try { size = JSONObject(html).optInt("1", 12) } catch (e: Exception) {}
                        out.add(
                            Line(
                                SPECIAL, content, bold = bold, under = under, size = size.coerceIn(6, 60),
                                align = align, font = "sys:sans-serif-black"
                            )
                        )
                    }
                    15 -> out.add(Line(LINE, content.ifEmpty { "-" }))
                    16 -> {
                        try {
                            val j = JSONObject(content)
                            out.add(
                                Line(
                                    TWO, j.optString("ltext"), j.optString("rtext"),
                                    bold = j.optInt("lbold") == 1, under = j.optInt("lunderline") == 1,
                                    size = if (j.optInt("ltextsize") == 1) 3 else 1,
                                    rbold = j.optInt("rbold") == 1, runder = j.optInt("runderline") == 1,
                                    rsize = if (j.optInt("rtextsize") == 1) 3 else 1,
                                    justify = j.optInt("justified", 1) == 1
                                )
                            )
                        } catch (e: Exception) {
                            out.add(Line(TEXT, content, bold = bold, align = align))
                        }
                    }
                    else -> out.add(
                        Line(TEXT, content, bold = bold, under = under, size = subToSize(sub), align = align)
                    )
                }
            }
        }
        db.close()
        return out
    }

    private fun entryValues(listId: Long, sort: Int, ln: Line): ContentValues {
        val v = ContentValues()
        v.put("savedlistid", listId)
        v.put("sort", sort)
        v.put("subtype", 0)
        v.put("underlinestatus", 0)
        when (ln.kind) {
            LINE -> {
                v.put("type", 15); v.put("boldstatus", 0); v.put("align", 0)
                v.put("content", ln.text.ifEmpty { "-" })
            }
            TWO -> {
                v.put("type", 16); v.put("boldstatus", 0); v.put("align", 0)
                v.put(
                    "content",
                    JSONObject().put("ltextsize", if (ln.size >= 3) 1 else 0)
                        .put("rtextsize", if (ln.rsize >= 3) 1 else 0)
                        .put("justified", if (ln.justify) 1 else 0)
                        .put("ltext", ln.text).put("lbold", if (ln.bold) 1 else 0)
                        .put("lunderline", if (ln.under) 1 else 0)
                        .put("rtext", ln.right).put("rbold", if (ln.rbold) 1 else 0)
                        .put("runderline", if (ln.runder) 1 else 0).toString()
                )
            }
            SPECIAL -> {
                v.put("type", 14)
                v.put("boldstatus", if (ln.bold) 1 else 0)
                v.put("underlinestatus", if (ln.under) 1 else 0)
                v.put("align", ln.align.coerceIn(0, 2))
                v.put("content", ln.text)
                v.put("htmlcontent", JSONObject().put("0", 0).put("1", ln.size).put("2", fontLabel(ln.font)).toString())
                v.put("textspecialttributes", "{\"tspecialmxchars\":32}")
            }
            IMAGE -> {
                v.put("type", 3); v.put("boldstatus", 0)
                v.put("align", ln.align.coerceIn(0, 2))
                v.put("content", JSONObject().put("0", ln.size).put("1", 100).put("2", 1).put("3", 100).toString())
                v.put("filepath", ln.text)
                val f = File(imagesDir, ln.text)
                if (f.exists()) v.put("imgcontent", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
            }
            else -> {
                v.put("type", 0)
                v.put("boldstatus", if (ln.bold) 1 else 0)
                v.put("underlinestatus", if (ln.under) 1 else 0)
                v.put("align", ln.align.coerceIn(0, 2))
                v.put("subtype", sizeToSub(ln.size))
                v.put("content", ln.text)
            }
        }
        return v
    }

    private fun exportDb(uri: Uri) {
        try {
            val f = File(cacheDir, "export.db")
            for (s in listOf("", "-journal", "-wal", "-shm")) File(cacheDir, "export.db$s").delete()
            val db = SQLiteDatabase.openOrCreateDatabase(f, null)
            db.disableWriteAheadLogging()
            db.execSQL(
                "CREATE TABLE savedlist (_id integer PRIMARY KEY AUTOINCREMENT, name VARCHAR, icontype integer, " +
                    "iconfilepath VARCHAR, entriescount integer, sort integer, categoryid integer, type integer, source integer)"
            )
            db.execSQL(
                "CREATE TABLE savedentries (_id integer PRIMARY KEY AUTOINCREMENT, savedlistid integer, " +
                    "boldstatus integer, underlinestatus integer, type integer, content text, htmlcontent text, " +
                    "htmlcontentpresent integer, align integer, qrsize integer, filepath text, sort integer, " +
                    "codepagenumber integer, enocding VARCHAR, isrtl integer, textspecialttributes VARCHAR, " +
                    "imgcontent text, htmleditable integer, subtype INTEGER DEFAULT 0, " +
                    "FOREIGN KEY(savedlistid) REFERENCES savedlist(_id) ON DELETE CASCADE)"
            )
            db.beginTransaction()
            try {
                for (t in library.take(MAX)) {
                    val lv = ContentValues()
                    lv.put("name", t.name)
                    lv.put("entriescount", t.items.size)
                    lv.put("type", 0)
                    val lid = db.insert("savedlist", null, lv)
                    t.items.forEachIndexed { j, ln ->
                        db.insert("savedentries", null, entryValues(lid, j + 1, ln))
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.execSQL("PRAGMA user_version = 41")
            db.close()
            contentResolver.openOutputStream(uri, "wt")!!.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
            toast("Berhasil diekspor: ${minOf(library.size, MAX)} struk")
        } catch (e: Exception) {
            toast("Gagal ekspor: ${e.message}")
        }
    }

    // ---------- Printer ----------

    private fun hasBtPermission() =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun btAdapter() = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun lastAddr(): String? =
        getSharedPreferences("struk", MODE_PRIVATE).getString("btAddr", null)
            ?: getSharedPreferences("p", MODE_PRIVATE).getString("btAddr", null)
            ?: getSharedPreferences("cetak", MODE_PRIVATE).getString("btAddr", null)

    @SuppressLint("MissingPermission")
    private fun loadPrinters(): Boolean {
        if (!hasBtPermission()) return false
        return try {
            devices = btAdapter()?.bondedDevices?.toList() ?: emptyList()
            val last = lastAddr()
            val idx = devices.indexOfFirst { it.address == last }
            printerIdx = if (idx >= 0) idx else 0
            connectAuto()
            refreshStatus()
            true
        } catch (e: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectAuto(force: Boolean = false) {
        if ((!autoConnect && !force) || !hasBtPermission()) return
        val addr = devices.getOrNull(printerIdx)?.address ?: lastAddr() ?: return
        connState = 1
        refreshStatus()
        Thread {
            var ok = false
            try {
                val adapter = btAdapter()
                if (adapter != null && adapter.isEnabled) {
                    val d = adapter.getRemoteDevice(addr)
                    synchronized(sockLock) {
                        val live = sock?.let { it.isConnected && it.remoteDevice.address == addr } == true
                        if (!live) {
                            try { sock?.close() } catch (_: Exception) {}
                            try { adapter.cancelDiscovery() } catch (_: Exception) {}
                            val s = d.createRfcommSocketToServiceRecord(sppUuid)
                            s.connect()
                            sock = s
                        }
                    }
                    ok = true
                }
            } catch (e: Exception) {
                ok = false
            }
            connState = if (ok) 2 else 3
            runOnUiThread { refreshStatus() }
        }.start()
    }

    private fun closeSock() {
        Thread {
            synchronized(sockLock) {
                try { sock?.close() } catch (_: Exception) {}
                sock = null
            }
        }.start()
        if (connState == 1 || connState == 2) connState = 0
    }

    private fun fill(s: String, no: Int): String {
        val now = Date()
        var r = s
        r = Regex("#date\\d*#").replace(r) {
            SimpleDateFormat("dd/MM/yyyy", Locale("id", "ID")).format(now)
        }
        r = r.replace("#time12#", SimpleDateFormat("hh:mm a", Locale.US).format(now))
        r = r.replace("#time24#", SimpleDateFormat("HH:mm", Locale.US).format(now))
        r = r.replace("#myno#", no.toString().padStart(4, '0'))
        return r
    }

    private fun wrapText(src: String, w: Int): List<String> {
        val res = mutableListOf<String>()
        for (line in src.split("\n")) {
            var l = line.trim()
            if (l.isEmpty()) { res.add(""); continue }
            while (l.length > w) {
                var cut = l.lastIndexOf(' ', w)
                if (cut <= 0) cut = w
                res.add(l.substring(0, cut).trimEnd())
                l = l.substring(cut).trimStart()
            }
            res.add(l)
        }
        return res
    }

    private fun wrapPx(src: String, paint: Paint, maxW: Float): List<String> {
        val res = mutableListOf<String>()
        var l = src.trimEnd()
        while (l.isNotEmpty() && paint.measureText(l) > maxW) {
            var n = paint.breakText(l, true, maxW, null)
            if (n <= 0) n = 1
            var cut = l.lastIndexOf(' ', n)
            if (cut <= 0) cut = n
            res.add(l.substring(0, cut).trimEnd())
            l = l.substring(cut).trimStart()
        }
        res.add(l)
        return res
    }

    private fun repeatTo(pattern: String, n: Int): String {
        val p = pattern.ifEmpty { "-" }
        val sb = StringBuilder()
        while (sb.length < n) sb.append(p)
        return sb.substring(0, n)
    }

    private fun clean(s: String) = s
        .replace('\u2019', '\'').replace('\u2018', '\'')
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2013', '-').replace('\u2014', '-')
        .replace("\u2026", "...").replace('\u00A0', ' ')

    private fun rasterBytes(bmp: Bitmap, threshold: Int): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val bpr = w / 8
        val out = ByteArrayOutputStream()
        var y = 0
        while (y < h) {
            val rows = minOf(64, h - y)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00,
                (bpr and 0xFF).toByte(), (bpr shr 8).toByte(),
                (rows and 0xFF).toByte(), (rows shr 8).toByte()))
            for (r in 0 until rows) for (bx in 0 until bpr) {
                var b = 0
                for (bit in 0 until 8) {
                    val px = bmp.getPixel(bx * 8 + bit, y + r)
                    val lum = 0.299 * Color.red(px) + 0.587 * Color.green(px) + 0.114 * Color.blue(px)
                    if (Color.alpha(px) > 128 && lum < threshold) b = b or (0x80 shr bit)
                }
                out.write(b)
            }
            y += rows
        }
        return out.toByteArray()
    }

    // Teks Khusus: digambar dengan font pilihan lalu dicetak sebagai gambar
    private fun specialRaster(ln: Line, no: Int, dots: Int): ByteArray {
        val paint = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            typeface = typefaceFor(ln.font, ln.bold, ln.ital)
            textSize = ln.size.coerceIn(6, 60) * 2f
            isUnderlineText = ln.under
        }
        val text = fill(ln.text, no)
        val all = text.split("\n").flatMap { if (it.isBlank()) listOf("") else wrapPx(it, paint, dots.toFloat()) }
        val fm = paint.fontMetrics
        val lineH = Math.ceil((fm.descent - fm.ascent).toDouble()).toInt() + 4
        val out = ByteArrayOutputStream()
        for (line in all) {
            val bmp = Bitmap.createBitmap(dots, lineH, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            if (line.isNotEmpty()) {
                val tw = paint.measureText(line)
                val x = when (ln.align) { 1 -> (dots - tw) / 2f; 2 -> dots - tw; else -> 0f }
                c.drawText(line, x, -fm.ascent + 2f, paint)
            }
            out.write(rasterBytes(bmp, 170))
            bmp.recycle()
        }
        return out.toByteArray()
    }

    // Gambar: skala sesuai lebar, hitam-putih (opsional dithering), rata kiri/tengah/kanan
        private fun imageRaster(ln: Line, dots: Int): ByteArray? {
        val src = BitmapFactory.decodeFile(File(imagesDir, ln.text).path) ?: return null
        val w = ((dots * ln.size.coerceIn(10, 100) / 100) / 8 * 8).coerceAtLeast(8)
        val h = (src.height * w.toFloat() / src.width).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        val gray = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val px = scaled.getPixel(x, y)
            val a = Color.alpha(px) / 255f
            val lum = 0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
            gray[y * w + x] = lum * a + 255f * (1f - a)
        }
        if (ln.dither) {
            for (y in 0 until h) for (x in 0 until w) {
                val idx = y * w + x
                val old = gray[idx]
                val nv = if (old < 128f) 0f else 255f
                gray[idx] = nv
                val err = old - nv
                if (x + 1 < w) gray[idx + 1] += err * 7f / 16f
                if (y + 1 < h) {
                    if (x > 0) gray[idx + w - 1] += err * 3f / 16f
                    gray[idx + w] += err * 5f / 16f
                    if (x + 1 < w) gray[idx + w + 1] += err * 1f / 16f
                }
            }
        }
        val bprFull = dots / 8
        val bpw = w / 8
        val xoff = when (ln.align) { 1 -> (dots - w) / 2 / 8; 2 -> (dots - w) / 8; else -> 0 }
        val out = ByteArrayOutputStream()
        var y = 0
        while (y < h) {
            val rows = minOf(64, h - y)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00,
                (bprFull and 0xFF).toByte(), (bprFull shr 8).toByte(),
                (rows and 0xFF).toByte(), (rows shr 8).toByte()))
            for (r in 0 until rows) {
                val row = ByteArray(bprFull)
                for (bx in 0 until bpw) {
                    var b = 0
                    for (bit in 0 until 8) {
                        if (gray[(y + r) * w + bx * 8 + bit] < 128f) b = b or (0x80 shr bit)
                    }
                    if (xoff + bx < bprFull) row[xoff + bx] = b.toByte()
                }
                out.write(row)
            }
            y += rows
        }
        return out.toByteArray()
    }

    private fun buildJob(no: Int, list: List<Line>): ByteArray {
        val colsA = if (widthIdx == 0) 32 else 48
        val colsB = if (widthIdx == 0) 42 else 64
        val dots = if (widthIdx == 0) 384 else 576
        val out = ByteArrayOutputStream()
        fun cmd(vararg b: Int) = out.write(ByteArray(b.size) { b[it].toByte() })
        fun w(s: String) = out.write(clean(s).toByteArray(Charsets.ISO_8859_1))
        fun style(sz: Sz, bold: Boolean, under: Boolean) {
            cmd(0x1B, 0x4D, if (sz.fontB) 1 else 0)
            cmd(0x1D, 0x21, ((sz.w - 1) shl 4) or (sz.h - 1))
            cmd(0x1B, 0x45, if (bold) 1 else 0)
            cmd(0x1B, 0x2D, if (under) 1 else 0)
        }
        fun plain() = style(sizes[1], false, false)

        fun two(ln: Line) {
            val ls = sizes[ln.size.coerceIn(0, sizes.size - 1)]
            val rs = sizes[ln.rsize.coerceIn(0, sizes.size - 1)]
            val l = fill(ln.text, no).trim()
            val r = fill(ln.right, no).trim()
            val total = if (ls.fontB && rs.fontB) colsB else colsA
            val lw = l.length * ls.w
            val rw = r.length * rs.w
            val gap = if (ln.justify) total - lw - rw else maxOf(total / 2 - lw, 1)
            cmd(0x1B, 0x61, 0)
            if (gap >= 1 && lw + gap + rw <= total) {
                style(ls, ln.bold, ln.under); w(l)
                plain(); w(" ".repeat(gap))
                style(rs, ln.rbold, ln.runder); w(r)
                plain(); w("\n")
            } else {
                style(ls, ln.bold, ln.under)
                for (t in wrapText(l, total / ls.w)) w(t + "\n")
                if (r.isNotEmpty()) {
                    cmd(0x1B, 0x61, if (ln.justify) 2 else 0)
                    style(rs, ln.rbold, ln.runder)
                    for (t in wrapText(r, total / rs.w)) w(t + "\n")
                }
            }
            cmd(0x1B, 0x61, 0)
            plain()
        }

        cmd(0x1B, 0x40) // reset
        for (ln in list) {
            when (ln.kind) {
                IMAGE -> {
                    cmd(0x1B, 0x61, 0); plain()
                    imageRaster(ln, dots)?.let { out.write(it) }
                }
                SPECIAL -> {
                    cmd(0x1B, 0x61, 0); plain()
                    out.write(specialRaster(ln, no, dots))
                }
                LINE -> {
                    cmd(0x1B, 0x61, 0); plain()
                    w(repeatTo(fill(ln.text, no), colsA) + "\n")
                }
                TWO -> two(ln)
                else -> {
                    val sz = sizes[ln.size.coerceIn(0, sizes.size - 1)]
                    val c = (if (sz.fontB) colsB else colsA) / sz.w
                    style(sz, ln.bold, ln.under)
                    cmd(0x1B, 0x61, ln.align.coerceIn(0, 2))
                    for (t in wrapText(fill(ln.text, no), c)) w(t + "\n")
                }
            }
        }
        plain()
        cmd(0x1B, 0x61, 0)
        w("\n\n\n\n")
        if (cutPaper) cmd(0x1D, 0x56, 0x42, 0x00)
        return out.toByteArray()
    }

    private fun writeSlow(os: java.io.OutputStream, data: ByteArray) {
        var off = 0
        var sinceBreak = 0
        while (off < data.size) {
            val n = minOf(512, data.size - off)
            os.write(data, off, n)
            os.flush()
            off += n
            sinceBreak += n
            Thread.sleep(35)
            if (sinceBreak >= 40000) {
                Thread.sleep(2500)
                sinceBreak = 0
            }
        }
        Thread.sleep(3000L + data.size / 20)
    }

    @SuppressLint("MissingPermission")
    private fun sendToPrinter(data: ByteArray, okMsg: String, onOk: () -> Unit = {}) {
        val device: BluetoothDevice? = devices.getOrNull(printerIdx) ?: try {
            lastAddr()?.let { btAdapter()?.getRemoteDevice(it) }
        } catch (e: Exception) {
            null
        }
        if (device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        toast("Mencetak...")
        Thread {
            try {
                synchronized(sockLock) {
                    fun open(): BluetoothSocket {
                        try { sock?.close() } catch (_: Exception) {}
                        val s = device.createRfcommSocketToServiceRecord(sppUuid)
                        s.connect()
                        sock = s
                        return s
                    }
                    val live = sock?.takeIf { it.isConnected && it.remoteDevice.address == device.address }
                    var s: BluetoothSocket = live ?: open()
                    try {
                        writeSlow(s.outputStream, data)
                    } catch (e: Exception) {
                        s = open()
                        writeSlow(s.outputStream, data)
                    }
                    if (!autoConnect) {
                        try { s.close() } catch (_: Exception) {}
                        sock = null
                    }
                }
                connState = if (autoConnect) 2 else 0
                onOk()
                runOnUiThread { toast(okMsg); refreshStatus() }
            } catch (e: Exception) {
                synchronized(sockLock) {
                    try { sock?.close() } catch (_: Exception) {}
                    sock = null
                }
                connState = 3
                runOnUiThread { toast("Gagal print: ${e.message}"); refreshStatus() }
            }
        }.start()
    }

    private fun printTemplate(t: Tpl) {
        if (t.items.isEmpty()) { toast("Struk masih kosong"); return }
        saveLibrary()
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        val no = prefs.getInt("myno", 1)
        val data = try {
            buildJob(no, t.items)
        } catch (e: Exception) {
            toast("Gagal menyusun struk: ${e.message}")
            return
        }
        sendToPrinter(data, "Selesai dicetak") {
            prefs.edit().putInt("myno", no + 1).apply()
            Recents.logPrint(this)
            Recents.add(this, 6, t.name, "")
        }
    }

    private fun feedPaper() {
        sendToPrinter(byteArrayOf(0x1B, 0x40, 0x0A, 0x0A, 0x0A, 0x0A), "Kertas dimasukkan")
    }

    private fun shareText() {
        val cols = if (widthIdx == 0) 32 else 48
        val no = getSharedPreferences("struk", MODE_PRIVATE).getInt("myno", 1)
        val sb = StringBuilder()
        for (ln in lines) {
            when (ln.kind) {
                IMAGE -> sb.append("[gambar]\n")
                LINE -> sb.append(repeatTo(fill(ln.text, no), cols)).append('\n')
                TWO -> {
                    val l = fill(ln.text, no).trim()
                    val r = fill(ln.right, no).trim()
                    if (l.length + r.length + 1 <= cols) sb.append(l).append(" ".repeat(cols - l.length - r.length)).append(r)
                    else sb.append(l).append("  ").append(r)
                    sb.append('\n')
                }
                else -> for (t in wrapText(fill(ln.text, no), cols)) sb.append(t).append('\n')
            }
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(send, "Bagikan"))
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
}
