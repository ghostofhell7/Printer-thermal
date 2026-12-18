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
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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
        const val LINE = 15
        const val TWO = 16
        const val MAX = 10
    }

    private class Line(
        var kind: Int,
        var text: String,
        var right: String,
        var bold: Boolean,
        var big: Boolean,
        var align: Int
    )

    private class Tpl(var name: String, val items: MutableList<Line>)

    private val blue = 0xFF0B73FF.toInt()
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

    private lateinit var root: LinearLayout
    private lateinit var container: LinearLayout
    private lateinit var listBox: LinearLayout

    private val dbFile get() = File(cacheDir, "struk.db")

    private val pickDb = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importDb(uri)
    }
    private val createDb = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) exportDb(uri)
    }
    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else toast("Izin Bluetooth diperlukan")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Thermal Print"
        window.statusBarColor = blue
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        widthIdx = prefs.getInt("width", 0)
        cutPaper = prefs.getBoolean("cut", false)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF2F2F2.toInt())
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

    override fun onPause() {
        super.onPause()
        saveLibrary()
    }

    override fun onResume() {
        super.onResume()
        if (cur < 0 && ::root.isInitialized && ::listBox.isInitialized) showHome()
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

    private fun tv(text: String, size: Float = 14f, color: Int = Color.BLACK, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Color.WHITE, 16)
        elevation = dp(2).toFloat()
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    private fun field(hint: String, text: String, multi: Boolean = false) = EditText(this).apply {
        this.hint = hint
        inputType = if (multi) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        else InputType.TYPE_CLASS_TEXT
        setText(text)
    }

    private fun boxField(hint: String, text: String, multi: Boolean = false): EditText =
        field(hint, text, multi).apply {
            background = rounded(Color.WHITE, 16, 0xFFBBBBBB.toInt())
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

    private fun topBar(left: String, onLeft: () -> Unit, title: String, right: String, onRight: () -> Unit): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(blue)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        bar.addView(tv(left, 24f, Color.WHITE).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onLeft() }
        })
        bar.addView(tv(title, 20f, Color.WHITE, true).apply { maxLines = 1 }, lp(0, WRAP, 1f))
        bar.addView(tv(right, 24f, Color.WHITE).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onRight() }
        })
        return bar
    }

    private fun chip(text: String, onClick: () -> Unit): TextView =
        tv(text, 15f, 0xFF555555.toInt()).apply {
            background = rounded(Color.TRANSPARENT, 20, 0xFF888888.toInt())
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener { onClick() }
        }

    private fun toggle(label: String, init: Boolean, onChange: (Boolean) -> Unit): TextView {
        var on = init
        val t = tv(label, 16f, blue, true)
        fun paint() {
            t.background = rounded(if (on) 0xFFD6E6FF.toInt() else 0xFFF0F0F3.toInt(), 14)
            t.setTextColor(if (on) blue else 0xFF666666.toInt())
        }
        t.gravity = Gravity.CENTER
        t.setPadding(dp(22), dp(12), dp(22), dp(12))
        paint()
        t.setOnClickListener { on = !on; paint(); onChange(on) }
        return t
    }

    private fun segmented(opts: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(0xFFF0F0F3.toInt(), 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val views = mutableListOf<TextView>()
        var sel = selected
        fun paint() {
            views.forEachIndexed { k, t ->
                t.background = if (k == sel) rounded(Color.WHITE, 12) else null
                t.setTextColor(if (k == sel) blue else 0xFF666666.toInt())
            }
        }
        opts.forEachIndexed { k, name ->
            val t = tv(name, 15f, blue, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { sel = k; paint(); onSelect(k) }
            }
            views.add(t)
            box.addView(t, lp(0, WRAP, 1f))
        }
        paint()
        return box
    }

    // ---------- Layar utama ----------

    private fun showHome() {
        cur = -1
        root.removeAllViews()
        root.addView(topBar("☰", { menuDialog() }, "Thermal Print", "?", { helpDialog() }), lp(MATCH, WRAP))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val stats = card()
        stats.addView(tv("Statistik Pencetakan", 20f, blue))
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
            background = rounded(Color.WHITE, 28, 0xFFBBBBBB.toInt())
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

        body.addView(tv("Struk tersimpan: ${library.size}/$MAX", 13f, 0xFF777777.toInt()), lpTop(12))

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
        addView(tv(n.toString(), 16f, Color.BLACK, true))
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
            listBox.addView(tv(
                if (library.isEmpty()) "Belum ada struk.\nTekan Impor .db atau + Baru." else "Tidak ditemukan",
                15f, 0xFF777777.toInt()
            ).apply { setPadding(dp(8), dp(24), dp(8), dp(24)) })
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
        info.addView(tv(t.items.size.toString(), 15f, 0xFF888888.toInt()))
        row.addView(info, lp(0, WRAP, 1f))
        row.addView(tv("🖨", 26f).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { printTemplate(t) }
        })
        row.addView(tv("⋮", 26f, 0xFF555555.toInt(), true).apply {
            setPadding(dp(12), dp(8), dp(8), dp(8))
            setOnClickListener { templateMenu(i) }
        })
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(row, lp(MATCH, WRAP))
        wrap.addView(View(this).apply { setBackgroundColor(0xFFDDDDDD.toInt()) }, lp(MATCH, dp(1)))
        return LinearLayout(this).apply { addView(wrap, lp(MATCH, WRAP)) }
    }

    private fun menuDialog() {
        val items = arrayOf(
            "+ Struk baru", "Impor .db", "Ekspor .db",
            "Cetak dokumen Word / database", "Nota Penjualan", "Pengaturan printer"
        )
        AlertDialog.Builder(this).setItems(items) { _, w ->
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
        AlertDialog.Builder(this)
            .setTitle("Bantuan")
            .setMessage(
                "• Impor .db: ambil struk dari file template (maks. $MAX struk).\n" +
                    "• Ketuk struk untuk membuka, ketuk baris untuk mengubah isinya.\n" +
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
        AlertDialog.Builder(this)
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
        AlertDialog.Builder(this)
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
        AlertDialog.Builder(this)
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
        val copy = Tpl(
            t.name + " (salinan)",
            t.items.map { Line(it.kind, it.text, it.right, it.bold, it.big, it.align) }.toMutableList()
        )
        library.add(i + 1, copy)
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
            topBar("←", { saveLibrary(); showHome() }, library[i].name, "⋮", { editorMenu(i) }),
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
            background = rounded(blue, 28)
            setPadding(dp(24), dp(14), dp(24), dp(14))
            elevation = dp(4).toFloat()
            setOnClickListener { entriDialog() }
        })
        bar.addView(View(this), lp(0, 1, 1f))
        bar.addView(tv("🖨", 24f, Color.WHITE).apply {
            background = rounded(blue, 24)
            setPadding(dp(22), dp(14), dp(22), dp(14))
            elevation = dp(4).toFloat()
            setOnClickListener { printTemplate(library[i]) }
        })
        root.addView(bar, lp(MATCH, WRAP))

        rebuild()
    }

    private fun editorMenu(i: Int) {
        AlertDialog.Builder(this)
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
            container.addView(tv("Belum ada baris.\nTekan + Entri untuk menambah.", 15f, 0xFF777777.toInt())
                .apply { setPadding(dp(12), dp(16), dp(12), dp(16)) })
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

    private fun preview(text: String, ln: Line, g: Int): TextView = TextView(this).apply {
        this.text = if (text.isEmpty()) " " else text
        setTypeface(Typeface.MONOSPACE, if (ln.bold) Typeface.BOLD else Typeface.NORMAL)
        textSize = if (ln.big) 22f else 14f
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
        row.addView(tv((i + 1).toString().padStart(2, '0'), 11f, 0xFF888888.toInt()).apply {
            minWidth = dp(30)
        })
        val content: View = when (ln.kind) {
            LINE -> preview(repeatTo(ln.text, 32), ln, Gravity.START).apply { maxLines = 1 }
            TWO -> LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(preview(ln.text, ln, Gravity.START), lp(0, WRAP, 1f))
                addView(preview(ln.right, ln, Gravity.END), lp(WRAP, WRAP))
            }
            else -> preview(
                ln.text, ln,
                when (ln.align) { 1 -> Gravity.CENTER_HORIZONTAL; 2 -> Gravity.END; else -> Gravity.START }
            )
        }
        row.addView(content, lp(0, WRAP, 1f))
        row.addView(tv("☰", 22f, 0xFF999999.toInt()).apply {
            setPadding(dp(14), dp(6), dp(10), dp(6))
            setOnClickListener { rowMenu(i) }
        })
        return row
    }

    private fun rowMenu(i: Int) {
        AlertDialog.Builder(this)
            .setItems(arrayOf("Pindah ke atas", "Pindah ke bawah", "Hapus baris")) { _, w ->
                when (w) {
                    0 -> if (i > 0) lines.add(i - 1, lines.removeAt(i))
                    1 -> if (i < lines.size - 1) lines.add(i + 1, lines.removeAt(i))
                    else -> lines.removeAt(i)
                }
                rebuild()
            }
            .show()
    }

    private fun entriDialog() {
        val items = arrayOf("Teks", "Teks Kiri Kanan", "Garis", "Hapus semua baris")
        AlertDialog.Builder(this)
            .setTitle("Tambah Entri")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { lines.add(Line(TEXT, "", "", false, false, 0)); rebuild(); editSheet(lines.size - 1) }
                    1 -> { lines.add(Line(TWO, "", "", false, false, 0)); rebuild(); editSheet(lines.size - 1) }
                    2 -> { lines.add(Line(LINE, "-", "", false, false, 0)); rebuild(); editSheet(lines.size - 1) }
                    else -> AlertDialog.Builder(this)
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
        AlertDialog.Builder(this)
            .setTitle("Dynamic Fields")
            .setItems(names) { _, w -> onPick(codes[w]) }
            .show()
    }

    private fun insertCode(e: EditText, code: String) {
        val pos = e.selectionStart.coerceAtLeast(0)
        e.text.insert(pos, code)
    }

    // Panel edit yang muncul dari bawah
    private fun editSheet(i: Int) {
        val ln = lines[i]
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        head.addView(
            tv(when (ln.kind) { TWO -> "Teks Kiri Kanan"; LINE -> "Garis"; else -> "Teks" }, 20f, Color.BLACK, true),
            lp(0, WRAP, 1f)
        )
        head.addView(tv("Selesai", 16f, Color.WHITE, true).apply {
            background = rounded(blue, 20)
            setPadding(dp(22), dp(10), dp(22), dp(10))
            setOnClickListener { dlg.dismiss() }
        })
        sheet.addView(head)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(16))
        }

        var focused: EditText? = null
        val e1 = boxField(
            when (ln.kind) { LINE -> "Karakter garis, mis. -"; TWO -> "Kiri"; else -> "Teks" },
            ln.text, ln.kind == TEXT
        )
        e1.onFocusChangeListener = View.OnFocusChangeListener { v, has -> if (has) focused = v as EditText }
        var e2: EditText? = null

        if (ln.kind == TWO) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val colL = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            colL.addView(tv("Kiri", 14f, 0xFF666666.toInt()))
            colL.addView(e1, lpTop(6))
            val r2 = boxField("Kanan", ln.right)
            r2.onFocusChangeListener = View.OnFocusChangeListener { v, has -> if (has) focused = v as EditText }
            e2 = r2
            val colR = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            colR.addView(tv("Kanan", 14f, 0xFF666666.toInt()))
            colR.addView(r2, lpTop(6))
            row.addView(colL, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(6) })
            row.addView(colR, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(6) })
            body.addView(row)
        } else {
            body.addView(e1)
        }

        var bold = ln.bold
        var big = ln.big
        var align = ln.align.coerceIn(0, 2)

        if (ln.kind != LINE) {
            val tg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            tg.addView(toggle("B", bold) { bold = it },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(10) })
            tg.addView(toggle("DH", big) { big = it })
            body.addView(tg, lpTop(12))
        }
        if (ln.kind == TEXT) {
            body.addView(segmented(listOf("Kiri", "Tengah", "Kanan"), align) { align = it }, lpTop(12))
        }

        fun commit() {
            ln.text = e1.text.toString()
            e2?.let { ln.right = it.text.toString() }
            ln.bold = bold
            ln.big = big
            ln.align = align
        }
        var structural = false

        body.addView(
            tv("Sisipkan tanggal, waktu & nomor urut dengan kolom dinamis", 15f, 0xFF333333.toInt()).apply {
                background = rounded(0xFFE8F0FE.toInt(), 16)
                setPadding(dp(16), dp(14), dp(16), dp(14))
            },
            lpTop(16)
        )

        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(tv("⚡  Dynamic Fields", 16f, 0xFF333333.toInt(), true).apply {
            background = rounded(0xFFF0F0F3.toInt(), 16)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                dynamicDialog { code -> insertCode(focused ?: e1, code) }
            }
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(10) })
        tools.addView(tv("⋮", 22f, 0xFF333333.toInt(), true).apply {
            background = rounded(0xFFF0F0F3.toInt(), 16)
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(12), dp(22), dp(12))
            setOnClickListener {
                AlertDialog.Builder(this@StrukActivity)
                    .setItems(arrayOf("Pindah ke atas", "Pindah ke bawah", "Hapus baris")) { _, w ->
                        when (w) {
                            0 -> {
                                commit()
                                if (i > 0) lines.add(i - 1, lines.removeAt(i))
                                structural = true
                                dlg.dismiss()
                            }
                            1 -> {
                                commit()
                                if (i < lines.size - 1) lines.add(i + 1, lines.removeAt(i))
                                structural = true
                                dlg.dismiss()
                            }
                            else -> {
                                lines.removeAt(i)
                                structural = true
                                dlg.dismiss()
                            }
                        }
                    }
                    .show()
            }
        })
        body.addView(tools, lpTop(12))

        dlg.setOnDismissListener {
            if (!structural) commit()
            rebuild()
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
        dlg.show()
    }

    @SuppressLint("MissingPermission")
    private fun settingsDialog() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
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
        }
        body.addView(tv("Printer Bluetooth", 14f, 0xFF666666.toInt()))
        body.addView(sp1)
        body.addView(tv("Lebar kertas", 14f, 0xFF666666.toInt()).apply { setPadding(0, dp(12), 0, 0) })
        body.addView(sp2)
        body.addView(cb, lpTop(12))
        AlertDialog.Builder(this)
            .setTitle("Pengaturan")
            .setView(body)
            .setPositiveButton("OK") { _, _ ->
                printerIdx = sp1.selectedItemPosition
                widthIdx = sp2.selectedItemPosition
                cutPaper = cb.isChecked
                saveLibrary()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- Simpan / muat ----------

    private fun parseLines(a: JSONArray): MutableList<Line> {
        val out = mutableListOf<Line>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(
                Line(
                    o.optInt("k", TEXT), o.optString("x"), o.optString("r"),
                    o.optBoolean("b"), o.optBoolean("g"), o.optInt("a")
                )
            )
        }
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
            for (ln in t.items) {
                ls.put(
                    JSONObject().put("k", ln.kind).put("x", ln.text).put("r", ln.right)
                        .put("b", ln.bold).put("g", ln.big).put("a", ln.align)
                )
            }
            arr.put(JSONObject().put("n", t.name).put("l", ls))
        }
        val ed = getSharedPreferences("struk", MODE_PRIVATE).edit()
            .putString("library", arr.toString())
            .putInt("width", widthIdx)
            .putBoolean("cut", cutPaper)
        val addr = devices.getOrNull(printerIdx)?.address
        if (addr != null) ed.putString("btAddr", addr)
        ed.apply()
    }

    // ---------- Statistik ----------

    private fun logPrint() {
        val p = getSharedPreferences("struk", MODE_PRIVATE)
        val old = p.getString("plog", "") ?: ""
        val list = old.split(",").filter { it.isNotBlank() }.takeLast(299).toMutableList()
        list.add(System.currentTimeMillis().toString())
        p.edit().putString("plog", list.joinToString(",")).apply()
    }

    private fun printedSince(days: Int): Int {
        val old = getSharedPreferences("struk", MODE_PRIVATE).getString("plog", "") ?: ""
        val limit = System.currentTimeMillis() - days * 86400000L
        return old.split(",").mapNotNull { it.toLongOrNull() }.count { it >= limit }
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
            AlertDialog.Builder(this)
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
                    showHome()
                    toast("$n struk diimpor")
                }
                .setNegativeButton("Batal", null)
                .show()
        } catch (e: Exception) {
            toast("Gagal membuka file: ${e.message}")
        }
    }

    private fun readTemplate(listId: Long): List<Line> {
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        val out = mutableListOf<Line>()
        db.rawQuery(
            "SELECT type, boldstatus, align, content FROM savedentries WHERE savedlistid=? ORDER BY sort, _id",
            arrayOf(listId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(0)
                val bold = c.getInt(1) == 1
                val align = c.getInt(2).coerceIn(0, 2)
                val content = c.getString(3) ?: ""
                when (type) {
                    3 -> {} // gambar dilewati
                    15 -> out.add(Line(LINE, content.ifEmpty { "-" }, "", false, false, 0))
                    16 -> {
                        try {
                            val j = JSONObject(content)
                            out.add(
                                Line(
                                    TWO, j.optString("ltext"), j.optString("rtext"),
                                    j.optInt("lbold") == 1 || j.optInt("rbold") == 1,
                                    j.optInt("ltextsize") == 1 || j.optInt("rtextsize") == 1,
                                    0
                                )
                            )
                        } catch (e: Exception) {
                            out.add(Line(TEXT, content, "", bold, false, align))
                        }
                    }
                    else -> out.add(Line(TEXT, content, "", bold, type == 1 || type == 14, align))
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
        v.put("underlinestatus", 0)
        v.put("subtype", 0)
        when (ln.kind) {
            LINE -> {
                v.put("type", 15)
                v.put("boldstatus", 0)
                v.put("align", 0)
                v.put("content", ln.text.ifEmpty { "-" })
            }
            TWO -> {
                val b = if (ln.bold) 1 else 0
                val s = if (ln.big) 1 else 0
                v.put("type", 16)
                v.put("boldstatus", 0)
                v.put("align", 0)
                v.put(
                    "content",
                    JSONObject().put("ltextsize", s).put("rtextsize", s).put("justified", 1)
                        .put("ltext", ln.text).put("lbold", b).put("lunderline", 0)
                        .put("rtext", ln.right).put("rbold", b).put("runderline", 0).toString()
                )
            }
            else -> {
                v.put("type", if (ln.big) 1 else 0)
                v.put("boldstatus", if (ln.bold) 1 else 0)
                v.put("align", ln.align.coerceIn(0, 2))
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

    @SuppressLint("MissingPermission")
    private fun loadPrinters() {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        devices = adapter?.bondedDevices?.toList() ?: emptyList()
        val last = getSharedPreferences("struk", MODE_PRIVATE).getString("btAddr", null)
            ?: getSharedPreferences("p", MODE_PRIVATE).getString("btAddr", null)
        val idx = devices.indexOfFirst { it.address == last }
        printerIdx = if (idx >= 0) idx else 0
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

    private fun twoCols(l: String, r: String, c: Int): List<String> {
        if (l.length + r.length + 1 <= c) {
            return listOf(l + " ".repeat(c - l.length - r.length) + r)
        }
        val res = wrapText(l, c).toMutableList()
        if (r.isNotEmpty()) res.add(" ".repeat(maxOf(c - r.length, 0)) + r)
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

    private fun buildJob(no: Int, list: List<Line>): ByteArray {
        val cols = if (widthIdx == 0) 32 else 48
        val out = ByteArrayOutputStream()
        fun cmd(vararg b: Int) = out.write(ByteArray(b.size) { b[it].toByte() })
        fun w(s: String) = out.write(clean(s).toByteArray(Charsets.ISO_8859_1))

        cmd(0x1B, 0x40) // reset
        for (ln in list) {
            val big = ln.big && ln.kind != LINE
            val c = if (big) cols / 2 else cols
            cmd(0x1D, 0x21, if (big) 0x11 else 0x00)
            cmd(0x1B, 0x45, if (ln.bold && ln.kind != LINE) 1 else 0)
            when (ln.kind) {
                LINE -> {
                    cmd(0x1B, 0x61, 0)
                    w(repeatTo(fill(ln.text, no), cols) + "\n")
                }
                TWO -> {
                    cmd(0x1B, 0x61, 0)
                    for (t in twoCols(fill(ln.text, no).trim(), fill(ln.right, no).trim(), c)) w(t + "\n")
                }
                else -> {
                    cmd(0x1B, 0x61, ln.align.coerceIn(0, 2))
                    for (t in wrapText(fill(ln.text, no), c)) w(t + "\n")
                }
            }
        }
        cmd(0x1B, 0x45, 0, 0x1B, 0x61, 0, 0x1D, 0x21, 0)
        w("\n\n\n\n")
        if (cutPaper) cmd(0x1D, 0x56, 0x42, 0x00)
        return out.toByteArray()
    }

    @SuppressLint("MissingPermission")
    private fun sendToPrinter(data: ByteArray, okMsg: String, onOk: () -> Unit = {}) {
        val device = devices.getOrNull(printerIdx)
        if (device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        Thread {
            var s: BluetoothSocket? = null
            try {
                s = device.createRfcommSocketToServiceRecord(sppUuid)
                s.connect()
                s.outputStream.write(data)
                s.outputStream.flush()
                Thread.sleep(1500)
                onOk()
                runOnUiThread { toast(okMsg) }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal print: ${e.message}") }
            } finally {
                try { s?.close() } catch (_: Exception) {}
            }
        }.start()
    }

    private fun printTemplate(t: Tpl) {
        if (t.items.isEmpty()) { toast("Struk masih kosong"); return }
        saveLibrary()
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        val no = prefs.getInt("myno", 1)
        sendToPrinter(buildJob(no, t.items), "Selesai dicetak") {
            prefs.edit().putInt("myno", no + 1).apply()
            logPrint()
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
                LINE -> sb.append(repeatTo(fill(ln.text, no), cols)).append('\n')
                TWO -> for (t in twoCols(fill(ln.text, no).trim(), fill(ln.right, no).trim(), cols)) {
                    sb.append(t).append('\n')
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
