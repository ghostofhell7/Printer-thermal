package com.andri.thermalprint

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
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
    }

    private class Line(
        var kind: Int,
        var text: String,
        var right: String,
        var bold: Boolean,
        var big: Boolean,
        var align: Int
    )

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private val lines = mutableListOf<Line>()
    private var templateIds: List<Long> = emptyList()
    private var devices: List<BluetoothDevice> = emptyList()

    private lateinit var tvInfo: TextView
    private lateinit var spTemplate: Spinner
    private lateinit var container: LinearLayout
    private lateinit var spPrinter: Spinner
    private lateinit var spWidth: Spinner

    private val dbFile get() = File(cacheDir, "struk.db")

    private val pickDb = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openDb(uri)
    }
    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else toast("Izin Bluetooth diperlukan")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Struk dari File"
        val prefs = getSharedPreferences("struk", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(Button(this).apply {
            text = "Buka file template (.db)"
            setOnClickListener { pickDb.launch(arrayOf("*/*")) }
        })
        tvInfo = TextView(this).apply {
            text = "Belum ada file dibuka"
            setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(tvInfo)
        spTemplate = Spinner(this)
        root.addView(spTemplate)
        root.addView(Button(this).apply {
            text = "Buka template terpilih"
            setOnClickListener { loadSelected() }
        })

        root.addView(label("Baris struk (tiap baris diedit sendiri)"))
        root.addView(TextView(this).apply {
            text = "Kode otomatis: #date2# tanggal, #time12# / #time24# jam, #myno# nomor urut"
            textSize = 12f
        })
        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(container)

        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        addRow.addView(Button(this).apply {
            text = "+ Teks"
            setOnClickListener {
                lines.add(Line(TEXT, "", "", false, false, 0)); rebuild()
            }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addRow.addView(Button(this).apply {
            text = "+ Kiri-kanan"
            setOnClickListener {
                lines.add(Line(TWO, "", "", false, false, 0)); rebuild()
            }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addRow.addView(Button(this).apply {
            text = "+ Garis"
            setOnClickListener {
                lines.add(Line(LINE, "-", "", false, false, 0)); rebuild()
            }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(addRow)

        root.addView(label("Printer"))
        spPrinter = Spinner(this)
        spWidth = Spinner(this)
        spWidth.items(listOf("58 mm", "80 mm"))
        spWidth.setSelection(prefs.getInt("width", 0))
        root.addView(spPrinter)
        root.addView(spWidth)

        root.addView(Button(this).apply {
            text = "KOSONGKAN"
            setOnClickListener { lines.clear(); rebuild() }
        })
        root.addView(Button(this).apply {
            text = "PRINT"
            setOnClickListener { doPrint() }
        })

        restoreDraft()
        rebuild()

        if (hasBtPermission()) loadPrinters() else askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    override fun onPause() {
        super.onPause()
        saveDraft()
    }

    // ---------- Tampilan ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 14f
        setPadding(0, dp(16), 0, dp(4))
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

    private fun EditText.onChange(f: (String) -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { f(s.toString()) }
        })
    }

    private fun rebuild() {
        container.removeAllViews()
        if (lines.isEmpty()) {
            container.addView(TextView(this).apply { text = "(belum ada baris)" })
            return
        }
        lines.forEachIndexed { i, ln -> container.addView(card(i, ln)) }
    }

    private fun card(i: Int, ln: Line): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF2F2F2.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        }
        when (ln.kind) {
            LINE -> {
                val e = field("Karakter garis, mis. -", ln.text)
                e.onChange { ln.text = it }
                box.addView(e)
            }
            TWO -> {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val l = field("Kiri", ln.text)
                l.onChange { ln.text = it }
                val r = field("Kanan", ln.right)
                r.onChange { ln.right = it }
                row.addView(l, LinearLayout.LayoutParams(0, WRAP, 1f))
                row.addView(r, LinearLayout.LayoutParams(0, WRAP, 1f))
                box.addView(row)
                box.addView(options(ln, false))
            }
            else -> {
                val e = field("Teks", ln.text, true)
                e.onChange { ln.text = it }
                box.addView(e)
                box.addView(options(ln, true))
            }
        }
        box.addView(actions(i))
        return box
    }

    private fun options(ln: Line, withAlign: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(CheckBox(this).apply {
            text = "Tebal"
            isChecked = ln.bold
            setOnCheckedChangeListener { _, v -> ln.bold = v }
        })
        row.addView(CheckBox(this).apply {
            text = "Besar"
            isChecked = ln.big
            setOnCheckedChangeListener { _, v -> ln.big = v }
        })
        if (withAlign) {
            val names = listOf("Kiri", "Tengah", "Kanan")
            row.addView(Button(this).apply {
                text = names[ln.align.coerceIn(0, 2)]
                setOnClickListener {
                    ln.align = (ln.align + 1) % 3
                    text = names[ln.align]
                }
            })
        }
        return row
    }

    private fun actions(i: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        row.addView(Button(this).apply {
            text = "↑"
            setOnClickListener {
                if (i > 0) { lines.add(i - 1, lines.removeAt(i)); rebuild() }
            }
        })
        row.addView(Button(this).apply {
            text = "↓"
            setOnClickListener {
                if (i < lines.size - 1) { lines.add(i + 1, lines.removeAt(i)); rebuild() }
            }
        })
        row.addView(Button(this).apply {
            text = "Hapus"
            setOnClickListener { lines.removeAt(i); rebuild() }
        })
        return row
    }

    // ---------- Buka file .db ----------

    private fun openDb(uri: Uri) {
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
            if (ids.isEmpty()) { toast("Tidak ada template di file ini"); return }
            templateIds = ids
            spTemplate.items(names)
            tvInfo.text = "${ids.size} template ditemukan. Pilih satu, lalu tekan Buka template terpilih."
        } catch (e: Exception) {
            toast("Gagal membuka file: ${e.message}")
        }
    }

    private fun loadSelected() {
        if (templateIds.isEmpty()) { toast("Buka file .db dulu"); return }
        try {
            val id = templateIds[spTemplate.selectedItemPosition]
            val list = readTemplate(id)
            lines.clear()
            lines.addAll(list)
            rebuild()
            tvInfo.text = "Template dibuka: ${list.size} baris. Edit tiap baris di bawah."
        } catch (e: Exception) {
            toast("Gagal membaca template: ${e.message}")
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

    // ---------- Draft ----------

    private fun saveDraft() {
        val a = JSONArray()
        for (ln in lines) {
            a.put(
                JSONObject().put("k", ln.kind).put("x", ln.text).put("r", ln.right)
                    .put("b", ln.bold).put("g", ln.big).put("a", ln.align)
            )
        }
        getSharedPreferences("struk", MODE_PRIVATE).edit()
            .putString("draft", a.toString())
            .putInt("width", spWidth.selectedItemPosition)
            .putString("btAddr", devices.getOrNull(spPrinter.selectedItemPosition)?.address)
            .apply()
    }

    private fun restoreDraft() {
        val s = getSharedPreferences("struk", MODE_PRIVATE).getString("draft", null) ?: return
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                lines.add(
                    Line(
                        o.optInt("k", TEXT), o.optString("x"), o.optString("r"),
                        o.optBoolean("b"), o.optBoolean("g"), o.optInt("a")
                    )
                )
            }
        } catch (_: Exception) {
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
        spPrinter.items(
            if (devices.isEmpty()) listOf("(belum ada printer ter-pair)")
            else devices.map { it.name ?: it.address }
        )
        val last = getSharedPreferences("struk", MODE_PRIVATE).getString("btAddr", null)
            ?: getSharedPreferences("p", MODE_PRIVATE).getString("btAddr", null)
        val idx = devices.indexOfFirst { it.address == last }
        if (idx >= 0) spPrinter.setSelection(idx)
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
        val cols = if (spWidth.selectedItemPosition == 0) 32 else 48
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
        val device = devices.getOrNull(spPrinter.selectedItemPosition)
        if (device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        if (lines.isEmpty()) { toast("Belum ada baris. Buka template atau tambah baris"); return }
        saveDraft()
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
