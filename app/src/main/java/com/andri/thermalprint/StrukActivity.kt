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

    private val blue = 0xFF0B73FF.toInt()
    private var dark = false
    private var themeMode = 0
    private var uiFontKey = "sys:sans-serif"
    private var autoConnect = true

    private val barColor get() = if (dark) 0xFF0D3B8A.toInt() else blue
    private val bg get() = if (dark) 0xFF121212.toInt() else 0xFFF2F2F2.toInt()
    private val surf get() = if (dark) 0xFF1E1E1E.toInt() else Color.WHITE
    private val txt get() = if (dark) 0xFFEEEEEE.toInt() else Color.BLACK
    private val sub get() = if (dark) 0xFFA0A0A0.toInt() else 0xFF777777.toInt()
    private val divider get() = if (dark) 0xFF333333.toInt() else 0xFFDDDDDD.toInt()
    private val soft get() = if (dark) 0xFF2C2C32.toInt() else 0xFFF0F0F3.toInt()
    private val softOn get() = if (dark) 0xFF1F3A66.toInt() else 0xFFD6E6FF.toInt()
    private val segSel get() = if (dark) 0xFF44444C.toInt() else Color.WHITE
    private val accent get() = if (dark) 0xFF6AA8FF.toInt() else blue
    private val boxStroke get() = if (dark) 0xFF555555.toInt() else 0xFFBBBBBB.toInt()
    private val infoBg get() = if (dark) 0xFF1B2A44.toInt() else 0xFFE8F0FE.toInt()

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private val library = mutableListOf<Tpl>()
    private var cur = -1
    private var lines: MutableList<Line> = mutableListOf()
    private var devices: List<BluetoothDevice> = emptyList()
    private var printerIdx = 0
    private var widthIdx = 0
    private var cutPaper = false

    private var sock: BluetoothSocket? = null
    private val sockLock = Any()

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
        if (uri != null) saveImage(uri)
    }
    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else toast("Izin Bluetooth diperlukan")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        themeMode = prefs.getInt("theme", 0)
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
        window.statusBarColor = barColor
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
                if (cur >= 0) {
                    saveLibrary()
                    showHome()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        showHome()
        if (hasBtPermission()) loadPrinters() else askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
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
        if (cur < 0 && ::root.isInitialized && ::listBox.isInitialized) showHome()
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
            var name: String? = null
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
            val n = (name ?: "font-${System.currentTimeMillis()}.ttf").replace(Regex("[^A-Za-z0-9._-]"), "_")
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

    // ---------- Gambar ----------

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

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(surf, 16)
        elevation = dp(2).toFloat()
        setPadding(dp(16), dp(12), dp(16), dp(12))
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
        val sb = SpannableStringBuilder(title)
        if (suffix.isNotEmpty()) {
            val st = sb.length
            sb.append("  ").append(suffix)
            sb.setSpan(RelativeSizeSpan(0.55f), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.NORMAL), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(0xCCFFFFFF.toInt()), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        b.addView(tv("", 20f, Color.WHITE, true).apply {
            maxLines = 1
            text = sb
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

    // ---------- Layar utama ----------

    private fun showHome() {
        cur = -1
        root.removeAllViews()
        root.addView(
            topBar("☰", { menuDialog() }, "Thermal Print", "by andrian", "?", { helpDialog() }),
            lp(MATCH, WRAP)
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val stats = card()
        stats.addView(tv("Statistik Pencetakan", 20f, accent))
        stats.addView(statRow("7 Hari Terakhir", printedSince(7)))
        stats.addView(statRow("30 Hari Terakhir", printedSince(30)))
        body.addView(stats, lp(MATCH, WRAP))

        val cards = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cards.addView(
            menuCard("📄", "Cetak dokumen Word / database") {
                startActivity(Intent(this, MainActivity::class.java))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(6) }
        )
        cards.addView(
            menuCard("🧾", "Nota Penjualan") {
                startActivity(Intent(this, NotaActivity::class.java))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(6) }
        )
        body.addView(cards, lpTop(12))

        val search = boxField("Pencarian", "").apply {
            background = rounded(surf, 28, boxStroke)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        body.addView(search, lpTop(14))

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(chip("Impor .db") { pickDb.launch(arrayOf("*/*")) },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        chips.addView(chip("Ekspor .db") { exportClick() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        chips.addView(chip("+ Baru") { newTemplate() })
        body.addView(chips, lpTop(12))

        body.addView(tv("Struk tersimpan: ${library.size}/$MAX", 13f, sub), lpTop(12))

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox, lp(MATCH, WRAP))
        fillList("")
        search.onChange { fillList(it) }

        val sv = ScrollView(this)
        sv.addView(body)
        root.addView(sv, lp(MATCH, 0, 1f))
    }

    private fun statRow(label: String, n: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(6), 0, dp(6))
        addView(tv(label, 16f), lp(0, WRAP, 1f))
        addView(tv(n.toString(), 16f, null, true))
    }

    private fun menuCard(icon: String, label: String, onClick: () -> Unit): LinearLayout = card().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(12), dp(18), dp(12), dp(18))
        addView(tv(icon, 34f))
        addView(tv(label, 15f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })
        setOnClickListener { onClick() }
    }

    private fun fillList(q: String) {
        listBox.removeAllViews()
        var shown = 0
        library.forEachIndexed { i, t ->
            if (q.isBlank() || t.name.contains(q, true)) {
                listBox.addView(libRow(i, t))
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
            setPadding(dp(4), dp(14), dp(4), dp(14))
            isClickable = true
            setOnClickListener { showEditor(i) }
        }
        row.addView(tv("🧾", 34f).apply { setPadding(dp(8), 0, dp(20), 0) })
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(tv(t.name, 18f))
        info.addView(tv(t.items.size.toString(), 15f, sub))
        row.addView(info, lp(0, WRAP, 1f))
        row.addView(tv("🖨", 26f).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { printTemplate(t) }
        })
        row.addView(tv("⋮", 26f, sub, true).apply {
            setPadding(dp(12), dp(8), dp(8), dp(8))
            setOnClickListener { templateMenu(i) }
        })
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(row, lp(MATCH, WRAP))
        wrap.addView(View(this).apply { setBackgroundColor(divider) }, lp(MATCH, dp(1)))
        return LinearLayout(this).apply { addView(wrap, lp(MATCH, WRAP)) }
    }

    private fun menuDialog() {
        val items = arrayOf(
            "+ Struk baru", "Impor .db", "Ekspor .db",
            "Cetak dokumen Word / database", "Nota Penjualan", "Pengaturan"
        )
        alert().setItems(items) { _, w ->
            when (w) {
                0 -> newTemplate()
                1 -> pickDb.launch(arrayOf("*/*"))
                2 -> exportClick()
                3 -> startActivity(Intent(this, MainActivity::class.java))
                4 -> startActivity(Intent(this, NotaActivity::class.java))
                else -> settingsDialog()
            }
        }.show()
    }

    private fun helpDialog() {
        alert()
            .setTitle("Bantuan")
            .setMessage(
                "• Impor .db: ambil struk dari file template (maks. $MAX struk).\n" +
                    "• Ketuk struk untuk membuka, ketuk baris untuk mengubah isinya.\n" +
                    "• + Entri: Teks, Gambar, Teks Khusus (font bebas), Garis, Kiri-Kanan.\n" +
                    "• Ikon 🖨 mencetak struk, ⋮ untuk Edit Judul, Clone, Hapus.\n" +
                    "• Ekspor .db: simpan semua struk ke satu file .db.\n" +
                    "• Kode otomatis: #date2# tanggal, #time12# / #time24# jam, #myno# nomor urut."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun exportClick() {
        if (library.isEmpty()) toast("Belum ada struk untuk diekspor")
        else createDb.launch("struk-template.db")
    }

    // ---------- Daftar struk ----------

    private fun templateMenu(i: Int) {
        val t = library[i]
        alert()
            .setTitle(t.name)
            .setItems(arrayOf("Edit Judul", "Clone Struk", "Hapus Struk")) { _, which ->
                when (which) {
                    0 -> renameDialog(i) { showHome() }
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
                showHome()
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
        showHome()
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
        lines = library[i].items
        root.removeAllViews()

        root.addView(
            topBar("←", { saveLibrary(); showHome() }, library[i].name, "", "⋮", { editorMenu(i) }),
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
                tg.addView(toggle("U", under, 16) { under = it }, LinearLayout.LayoutParams(WRAP, WRAP).apply { margi
