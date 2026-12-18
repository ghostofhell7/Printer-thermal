package com.andri.thermalprint

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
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

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private val library = mutableListOf<Tpl>()
    private var cur = -1
    private var lines: MutableList<Line> = mutableListOf()
    private var devices: List<BluetoothDevice> = emptyList()
    private var printerIdx = 0
    private var widthIdx = 0

    private lateinit var root: LinearLayout
    private lateinit var container: LinearLayout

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
        title = "Struk dari File"
        widthIdx = getSharedPreferences("struk", MODE_PRIVATE).getInt("width", 0)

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
                    showLibrary()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        showLibrary()
        if (hasBtPermission()) loadPrinters() else askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    override fun onPause() {
        super.onPause()
        saveLibrary()
    }

    // ---------- Util tampilan ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 14f
        setPadding(0, dp(12), 0, dp(4))
    }

    private fun field(hint: String, text: String, multi: Boolean = false) = EditText(this).apply {
        this.hint = hint
        inputType = if (multi) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        else InputType.TYPE_CLASS_TEXT
        setText(text)
    }

    private fun Spinner.items(list: List<String>) {
        adapter = ArrayAdapter(this@StrukActivity, android.R.layout.simple_spinner_dropdown_item, list)
    }

    // ---------- Daftar struk (maks. 10) ----------

    private fun showLibrary() {
        cur = -1
        root.removeAllViews()

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), 0)
        }
        top.addView(Button(this).apply {
            text = "Impor .db"
            setOnClickListener { pickDb.launch(arrayOf("*/*")) }
        }, lp(0, WRAP, 1f))
        top.addView(Button(this).apply {
            text = "Ekspor .db"
            setOnClickListener {
                if (library.isEmpty()) toast("Belum ada struk untuk diekspor")
                else createDb.launch("struk-template.db")
            }
        }, lp(0, WRAP, 1f))
        top.addView(Button(this).apply {
            text = "+ Baru"
            setOnClickListener { newTemplate() }
        }, lp(0, WRAP, 1f))
        root.addView(top, lp(MATCH, WRAP))

        root.addView(TextView(this).apply {
            text = "Struk tersimpan: ${library.size}/$MAX"
            setPadding(dp(16), dp(8), dp(16), dp(4))
        })

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(8))
        }
        if (library.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "Belum ada struk.\nTekan Impor .db atau + Baru."
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
        }
        library.forEachIndexed { i, t -> box.addView(libRow(i, t)) }
        val sv = ScrollView(this)
        sv.addView(box)
        root.addView(sv, lp(MATCH, 0, 1f))
    }

    private fun libRow(i: Int, t: Tpl): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(16), dp(12), dp(8), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
            isClickable = true
            setOnClickListener { showEditor(i) }
        }
        row.addView(TextView(this).apply {
            text = t.name + "\n" + t.items.size + " baris"
            textSize = 16f
        }, lp(0, WRAP, 1f))
        row.addView(Button(this).apply {
            text = "⋮"
            setOnClickListener { templateMenu(i) }
        })
        return row
    }

    private fun templateMenu(i: Int) {
        val t = library[i]
        AlertDialog.Builder(this)
            .setTitle(t.name)
            .setItems(arrayOf("Edit judul", "Clone", "Hapus")) { _, which ->
                when (which) {
                    0 -> renameDialog(i) { showLibrary() }
                    1 -> cloneTemplate(i)
                    else -> AlertDialog.Builder(this)
                        .setMessage("Hapus struk \"${t.name}\"?")
                        .setPositiveButton("Ya") { _, _ ->
                            library.removeAt(i)
                            saveLibrary()
                            showLibrary()
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            .show()
    }

    private fun renameDialog(i: Int, after: () -> Unit) {
        val e = field("Judul struk", library[i].name)
        val body = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        body.addView(e, lp(MATCH, WRAP))
        AlertDialog.Builder(this)
            .setTitle("Edit judul")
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
        lines = library[i].items
        root.removeAllViews()

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        head.addView(Button(this).apply {
            text = "←"
            setOnClickListener { saveLibrary(); showLibrary() }
        })
        head.addView(TextView(this).apply {
            text = library[i].name + "  ✎"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            setOnClickListener { renameDialog(i) { showEditor(i) } }
        }, lp(0, WRAP, 1f))
        root.addView(head, lp(MATCH, WRAP))

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        val paper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        paper.addView(container, lp(MATCH, WRAP))
        val scroll = ScrollView(this)
        scroll.addView(paper)
        root.addView(scroll, lp(MATCH, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }
        bar.addView(Button(this).apply {
            text = "+ Entri"
            setOnClickListener { entriDialog() }
        }, lp(0, WRAP, 1f))
        bar.addView(Button(this).apply {
            text = "Printer"
            setOnClickListener { printerDialog() }
        }, lp(0, WRAP, 1f))
        bar.addView(Button(this).apply {
            text = "PRINT"
            setOnClickListener { doPrint() }
        }, lp(0, WRAP, 1f))
        root.addView(bar, lp(MATCH, WRAP))

        rebuild()
    }

    private fun rebuild() {
        container.removeAllViews()
        if (lines.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "Belum ada baris.\nTekan + Entri untuk menambah."
                setPadding(dp(12), dp(16), dp(12), dp(16))
            })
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
            setPadding(dp(8), dp(10), dp(8), dp(10))
            isClickable = true
            setOnClickListener { editLine(i) }
        }
        row.addView(TextView(this).apply {
            text = (i + 1).toString().padStart(2, '0')
            textSize = 11f
            setTextColor(0xFF888888.toInt())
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
        return row
    }

    private fun editLine(i: Int) {
        val ln = lines[i]
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val e1 = field(
            when (ln.kind) { TWO -> "Kiri"; LINE -> "Karakter garis, mis. -"; else -> "Teks" },
            ln.text, ln.kind == TEXT
        )
        body.addView(e1)
        var e2: EditText? = null
        if (ln.kind == TWO) {
            e2 = field("Kanan", ln.right)
            body.addView(e2)
        }
        var bold = ln.bold
        var big = ln.big
        var align = ln.align.coerceIn(0, 2)
        if (ln.kind != LINE) {
            val opt = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            opt.addView(CheckBox(this).apply {
                text = "Tebal"
                isChecked = bold
                setOnCheckedChangeListener { _, v -> bold = v }
            })
            opt.addView(CheckBox(this).apply {
                text = "Besar"
                isChecked = big
                setOnCheckedChangeListener { _, v -> big = v }
            })
            if (ln.kind == TEXT) {
                val names = listOf("Kiri", "Tengah", "Kanan")
                opt.addView(Button(this).apply {
                    text = names[align]
                    setOnClickListener {
                        align = (align + 1) % 3
                        text = names[align]
                    }
                })
            }
            body.addView(opt)
        }

        fun commit() {
            ln.text = e1.text.toString()
            e2?.let { ln.right = it.text.toString() }
            ln.bold = bold
            ln.big = big
            ln.align = align
        }

        var dlg: AlertDialog? = null
        val act = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        act.addView(Button(this).apply {
            text = "↑"
            setOnClickListener {
                commit()
                if (i > 0) lines.add(i - 1, lines.removeAt(i))
                rebuild()
                dlg?.dismiss()
            }
        })
        act.addView(Button(this).apply {
            text = "↓"
            setOnClickListener {
                commit()
                if (i < lines.size - 1) lines.add(i + 1, lines.removeAt(i))
                rebuild()
                dlg?.dismiss()
            }
        })
        act.addView(Button(this).apply {
            text = "Hapus"
            setOnClickListener {
                lines.removeAt(i)
                rebuild()
                dlg?.dismiss()
            }
        })
        body.addView(act)

        val sv = ScrollView(this)
        sv.addView(body)
        dlg = AlertDialog.Builder(this)
            .setTitle("Baris ${i + 1}")
            .setView(sv)
            .setPositiveButton("Simpan") { _, _ -> commit(); rebuild() }
            .setNegativeButton("Batal", null)
            .create()
        dlg?.show()
    }

    private fun entriDialog() {
        val items = arrayOf("Teks", "Kiri-kanan (menu & harga)", "Garis pemisah", "Hapus semua baris")
        AlertDialog.Builder(this)
            .setTitle("Tambah entri")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { lines.add(Line(TEXT, "", "", false, false, 0)); rebuild(); editLine(lines.size - 1) }
                    1 -> { lines.add(Line(TWO, "", "", false, false, 0)); rebuild(); editLine(lines.size - 1) }
                    2 -> { lines.add(Line(LINE, "-", "", false, false, 0)); rebuild(); editLine(lines.size - 1) }
                    else -> AlertDialog.Builder(this)
                        .setMessage("Hapus semua baris?")
                        .setPositiveButton("Ya") { _, _ -> lines.clear(); rebuild() }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun printerDialog() {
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
        body.addView(label("Printer Bluetooth"))
        body.addView(sp1)
        body.addView(label("Lebar kertas"))
        body.addView(sp2)
        AlertDialog.Builder(this)
            .setTitle("Printer")
            .setView(body)
            .setPositiveButton("OK") { _, _ ->
                printerIdx = sp1.selectedItemPosition
                widthIdx = sp2.selectedItemPosition
                saveLibrary()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- Simpan / muat daftar struk ----------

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
                    showLibrary()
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

    private fun buildJob(no: Int): ByteArray {
        val cols = if (widthIdx == 0) 32 else 48
        val out = ByteArrayOutputStream()
        fun cmd(vararg b: Int) = out.write(ByteArray(b.size) { b[it].toByte() })
        fun w(s: String) = out.write(clean(s).toByteArray(Charsets.ISO_8859_1))

        cmd(0x1B, 0x40) // reset
        for (ln in lines) {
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
        return out.toByteArray()
    }

    @SuppressLint("MissingPermission")
    private fun doPrint() {
        val device = devices.getOrNull(printerIdx)
        if (device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        if (lines.isEmpty()) { toast("Belum ada baris. Tambah entri dulu"); return }
        saveLibrary()
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)
        val no = prefs.getInt("myno", 1)
        val data = buildJob(no)
        Thread {
            var s: BluetoothSocket? = null
            try {
                s = device.createRfcommSocketToServiceRecord(sppUuid)
                s.connect()
                s.outputStream.write(data)
                s.outputStream.flush()
                Thread.sleep(1500)
                prefs.edit().putInt("myno", no + 1).apply()
                runOnUiThread { toast("Selesai dicetak") }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal print: ${e.message}") }
            } finally {
                try { s?.close() } catch (_: Exception) {}
            }
        }.start()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
}
