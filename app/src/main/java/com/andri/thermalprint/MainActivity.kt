package com.andri.thermalprint

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.zip.ZipInputStream

class MainActivity : AppCompatActivity() {

    // align: 0 kiri, 1 tengah, 2 kanan
    data class Para(val text: String, val bold: Boolean, val align: Int)
    data class Paper(val name: String, val colsA: Int, val colsB: Int, val dots: Int)

    private val papers = listOf(Paper("58 mm", 32, 42, 384), Paper("80 mm", 48, 64, 576))
    private val sizes = listOf(
        "Normal" to (1 to 1), "Tinggi 2x" to (1 to 2),
        "Lebar 2x" to (2 to 1), "Besar 2x2" to (2 to 2)
    )
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private var paras: List<Para> = emptyList()
    private var devices: List<BluetoothDevice> = emptyList()

    private lateinit var tvPreview: EditText
    private lateinit var tvLogo: TextView
    private lateinit var spConn: Spinner
    private lateinit var spPrinter: Spinner
    private lateinit var spWidth: Spinner
    private lateinit var spFont: Spinner
    private lateinit var spSize: Spinner
    private lateinit var spBold: Spinner
    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var cbLogo: CheckBox
    private lateinit var cbCut: CheckBox
    private lateinit var layoutDb: LinearLayout
    private lateinit var spTable: Spinner
    private lateinit var spDbFmt: Spinner

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadDocx(uri)
    }
    private val pickDb = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadDb(uri)
    }
    private val pickLogo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) saveLogo(uri)
    }
    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else toast("Izin Bluetooth diperlukan untuk printer Bluetooth")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tvPreview = findViewById(R.id.tvPreview)
        tvPreview.setText("")
        tvPreview.hint = "Pilih file Word/database, atau ketik/edit teks di sini"
        tvLogo = findViewById(R.id.tvLogo)
        spConn = findViewById(R.id.spConn)
        spPrinter = findViewById(R.id.spPrinter)
        spWidth = findViewById(R.id.spWidth)
        spFont = findViewById(R.id.spFont)
        spSize = findViewById(R.id.spSize)
        spBold = findViewById(R.id.spBold)
        etIp = findViewById(R.id.etIp)
        etPort = findViewById(R.id.etPort)
        cbLogo = findViewById(R.id.cbLogo)
        cbCut = findViewById(R.id.cbCut)

        // Kontrol database dibuat lewat kode, disisipkan di bawah tombol pilih file Word
        val root = findViewById<View>(R.id.btnPick).parent as LinearLayout
        val btnDb = Button(this).apply { text = "Pilih file database (.db)" }
        layoutDb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        spTable = Spinner(this)
        spDbFmt = Spinner(this)
        layoutDb.addView(TextView(this).apply { text = "Tabel database" })
        layoutDb.addView(spTable)
        layoutDb.addView(TextView(this).apply { text = "Format data" })
        layoutDb.addView(spDbFmt)
        root.addView(btnDb, 1)
        root.addView(layoutDb, 2)
        spDbFmt.items(listOf("Per data (nama: nilai)", "Satu baris per data (dipisah |)"))
        val reload = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (layoutDb.visibility == View.VISIBLE) loadTable()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        spTable.onItemSelectedListener = reload
        spDbFmt.onItemSelectedListener = reload
        btnDb.setOnClickListener { pickDb.launch(arrayOf("*/*")) }

        spConn.items(listOf("Bluetooth", "WiFi / LAN (IP:port)"))
        spWidth.items(papers.map { it.name })
        spFont.items(listOf("Font A (bawaan printer)", "Font B (bawaan, kecil)", "Gambar: Mesin tik (mirip struk)", "Gambar: Serif", "Gambar: Monospace"))
        spSize.items(sizes.map { it.first })
        spBold.items(listOf("Sesuai dokumen", "Semua tebal", "Tanpa tebal"))

        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        spConn.setSelection(prefs.getInt("conn", 0))
        spWidth.setSelection(prefs.getInt("width", 0))
        spFont.setSelection(prefs.getInt("font", 0))
        spSize.setSelection(prefs.getInt("size", 0))
        spBold.setSelection(prefs.getInt("bold", 0))
        etIp.setText(prefs.getString("ip", ""))
        etPort.setText(prefs.getString("port", "9100"))
        cbLogo.isChecked = prefs.getBoolean("useLogo", false)
        cbCut.isChecked = prefs.getBoolean("cut", false)

        spConn.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = updateConnUi()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        updateConnUi()
        updateLogoLabel()

        findViewById<Button>(R.id.btnPick).setOnClickListener {
            pickFile.launch(arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        }
        findViewById<Button>(R.id.btnLogo).setOnClickListener { pickLogo.launch(arrayOf("image/*")) }
        findViewById<Button>(R.id.btnPrint).setOnClickListener { doPrint() }

        if (hasBtPermission()) loadPrinters() else askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun Spinner.items(list: List<String>) {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, list)
    }

    private fun isWifi() = spConn.selectedItemPosition == 1

    private fun updateConnUi() {
        findViewById<View>(R.id.layoutBt).visibility = if (isWifi()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.layoutWifi).visibility = if (isWifi()) View.VISIBLE else View.GONE
    }

    private fun hasBtPermission() =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun loadPrinters() {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        devices = adapter?.bondedDevices?.toList() ?: emptyList()
        val names = if (devices.isEmpty()) listOf("(belum ada printer ter-pair)") else devices.map { it.name ?: it.address }
        spPrinter.items(names)
        val last = getSharedPreferences("p", MODE_PRIVATE).getString("btAddr", null)
        val idx = devices.indexOfFirst { it.address == last }
        if (idx >= 0) spPrinter.setSelection(idx)
    }

    private fun savePrefs() {
        getSharedPreferences("p", MODE_PRIVATE).edit()
            .putInt("conn", spConn.selectedItemPosition)
            .putInt("width", spWidth.selectedItemPosition)
            .putInt("font", spFont.selectedItemPosition)
            .putInt("size", spSize.selectedItemPosition)
            .putInt("bold", spBold.selectedItemPosition)
            .putString("ip", etIp.text.toString().trim())
            .putString("port", etPort.text.toString().trim())
            .putBoolean("useLogo", cbLogo.isChecked)
            .putBoolean("cut", cbCut.isChecked)
            .putString("btAddr", devices.getOrNull(spPrinter.selectedItemPosition)?.address)
            .apply()
    }

    // ---------- Baca .docx ----------

    private fun loadDocx(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)!!.use { paras = extractDocx(ZipInputStream(it)) }
            layoutDb.visibility = View.GONE
            showPreview()
        } catch (e: Exception) {
            toast("Gagal membaca file: ${e.message}")
        }
    }

    private fun attr(p: XmlPullParser, name: String): String {
        for (i in 0 until p.attributeCount) if (p.getAttributeName(i) == name) return p.getAttributeValue(i)
        return ""
    }

    private fun extractDocx(zip: ZipInputStream): List<Para> {
        var entry = zip.nextEntry
        while (entry != null && entry.name != "word/document.xml") entry = zip.nextEntry
        if (entry == null) return emptyList()
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        parser.setInput(zip, "UTF-8")

        val result = mutableListOf<Para>()
        val text = StringBuilder()
        var boldChars = 0
        var heading = false
        var align = 0
        var inRun = false
        var runBold = false

        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "p" -> { text.setLength(0); boldChars = 0; heading = false; align = 0 }
                    "pStyle" -> {
                        val v = attr(parser, "val").lowercase()
                        if (v.startsWith("heading") || v == "title") heading = true
                    }
                    "jc" -> when (attr(parser, "val")) { "center" -> align = 1; "right", "end" -> align = 2 }
                    "r" -> { inRun = true; runBold = false }
                    "b" -> if (inRun) { val v = attr(parser, "val"); runBold = v != "0" && v != "false" }
                    "t" -> { val t = parser.nextText(); text.append(t); if (runBold) boldChars += t.length }
                    "tab" -> if (inRun) text.append("    ")
                    "br" -> if (inRun) text.append('\n')
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "r" -> inRun = false
                    "p" -> {
                        val bold = heading || (text.isNotBlank() && boldChars * 2 >= text.length)
                        for (line in text.toString().split("\n")) result.add(Para(line, bold, align))
                    }
                }
            }
            ev = parser.next()
        }
        return result
    }

    private fun showPreview() {
        val sb = SpannableStringBuilder()
        for (p in paras) {
            val s = sb.length
            sb.append(p.text).append('\n')
            if (p.bold) sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tvPreview.setText(sb)
    }

    // ---------- Baca database SQLite (.db) ----------

    private val dbFile get() = File(cacheDir, "import.db")

    private fun loadDb(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)!!.use { input ->
                dbFile.outputStream().use { input.copyTo(it) }
            }
            val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            val tables = mutableListOf<String>()
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type IN ('table','view') " +
                    "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%' ORDER BY name", null
            ).use { c -> while (c.moveToNext()) tables.add(c.getString(0)) }
            db.close()
            if (tables.isEmpty()) { toast("Tidak ada tabel di database ini"); return }
            spTable.items(tables)
            layoutDb.visibility = View.VISIBLE
            loadTable()
        } catch (e: Exception) {
            toast("Gagal membuka database: ${e.message}")
        }
    }

    private fun loadTable() {
        val table = spTable.selectedItem as? String ?: return
        try {
            val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            val out = mutableListOf<Para>()
            val max = 200
            var count = 0
            var more = false
            val oneLine = spDbFmt.selectedItemPosition == 1
            db.rawQuery("SELECT * FROM \"" + table.replace("\"", "\"\"") + "\" LIMIT " + (max + 1), null).use { c ->
                val names = c.columnNames
                if (oneLine) out.add(Para(names.joinToString(" | "), true, 0))
                while (c.moveToNext()) {
                    if (count == max) { more = true; break }
                    count++
                    val vals = names.indices.map { i ->
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> ""
                            Cursor.FIELD_TYPE_BLOB -> "[data]"
                            else -> c.getString(i) ?: ""
                        }
                    }
                    if (oneLine) {
                        out.add(Para(vals.joinToString(" | "), false, 0))
                    } else {
                        for (i in names.indices) {
                            if (vals[i].isNotEmpty()) out.add(Para(names[i] + ": " + vals[i], false, 0))
                        }
                        out.add(Para("--------------------------------", false, 0))
                    }
                }
            }
            db.close()
            if (more) out.add(Para("(hanya $max data pertama)", false, 0))
            if (out.isEmpty()) out.add(Para("(tabel kosong)", false, 0))
            paras = out
            showPreview()
        } catch (e: Exception) {
            toast("Gagal membaca tabel: ${e.message}")
        }
    }

    // ---------- Logo ----------

    private val logoFile get() = File(filesDir, "logo.png")

    private fun saveLogo(uri: Uri) {
        try {
            var bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
            if (bmp.width > 1200) bmp = Bitmap.createScaledBitmap(bmp, 1200, bmp.height * 1200 / bmp.width, true)
            logoFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            cbLogo.isChecked = true
            updateLogoLabel()
        } catch (e: Exception) {
            toast("Gagal memuat logo: ${e.message}")
        }
    }

    private fun updateLogoLabel() {
        tvLogo.text = if (logoFile.exists()) "Logo tersimpan" else "Belum ada logo"
    }

    // Ubah gambar jadi bitmap hitam-putih (perintah raster GS v 0), lebar 60% kertas
    private fun logoBytes(paperDots: Int): ByteArray? {
        if (!logoFile.exists()) return null
        val src = BitmapFactory.decodeFile(logoFile.path) ?: return null
        val w = (paperDots * 0.6).toInt() / 8 * 8
        val h = (src.height * w.toFloat() / src.width).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createScaledBitmap(src, w, h, true)
        return rasterBytes(bmp, 128)
    }

    // Bitmap -> perintah raster GS v 0 (lebar bitmap harus kelipatan 8)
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

    // Potong teks sesuai lebar piksel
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

    // Mode gambar: teks digambar dengan font Android lalu dicetak sebagai bitmap
    private fun textImageBytes(list: List<Para>, paper: Paper, wm: Int, hm: Int, boldMode: Int, fontIdx: Int): ByteArray {
        val dots = paper.dots
        val paint = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            typeface = when (fontIdx) {
                2 -> Typeface.create("serif-monospace", Typeface.NORMAL)
                3 -> Typeface.SERIF
                else -> Typeface.MONOSPACE
            }
        }
        val colsEff = paper.colsA / wm
        paint.textSize = 100f
        paint.textSize = 100f * (dots.toFloat() / colsEff) / paint.measureText("0")
        val vs = hm.toFloat() / wm
        val fm = paint.fontMetrics
        val lineH = Math.ceil(((fm.descent - fm.ascent) * vs).toDouble()).toInt().coerceAtLeast(8) + 2

        val out = ByteArrayOutputStream()
        for (p in list) {
            val bold = when (boldMode) { 1 -> true; 2 -> false; else -> p.bold }
            paint.isFakeBoldText = bold
            val lines = if (p.text.isBlank()) listOf("") else wrapPx(p.text, paint, dots.toFloat())
            for (line in lines) {
                val bmp = Bitmap.createBitmap(dots, lineH, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawColor(Color.WHITE)
                if (line.isNotEmpty()) {
                    val tw = paint.measureText(line)
                    val x = when (p.align) { 1 -> (dots - tw) / 2f; 2 -> dots - tw; else -> 0f }
                    c.save()
                    c.scale(1f, vs)
                    c.drawText(line, x, -fm.ascent, paint)
                    c.restore()
                }
                out.write(rasterBytes(bmp, 170))
            }
        }
        return out.toByteArray()
    }

    // ---------- Susun data cetak ----------

    private fun wrap(src: String, w: Int): String {
        val out = StringBuilder()
        var l = src.trimEnd()
        if (l.isEmpty()) return "\n"
        while (l.length > w) {
            var cut = l.lastIndexOf(' ', w)
            if (cut <= 0) cut = w
            out.append(l.substring(0, cut).trimEnd()).append('\n')
            l = l.substring(cut).trimStart()
        }
        out.append(l).append('\n')
        return out.toString()
    }

    private fun clean(s: String) = s
        .replace('\u2019', '\'').replace('\u2018', '\'')
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2013', '-').replace('\u2014', '-')
        .replace("\u2026", "...").replace('\u2022', '-').replace('\u00A0', ' ')

    // Teks hasil edit di layar; tebal/rata teks diambil dari dokumen asli menurut nomor baris
    private fun currentParas(): List<Para> =
        tvPreview.text.toString().split("\n").dropLastWhile { it.isEmpty() }
            .mapIndexed { i, t -> Para(t, paras.getOrNull(i)?.bold ?: false, paras.getOrNull(i)?.align ?: 0) }

    private fun buildJob(list: List<Para>): ByteArray {
        val paper = papers[spWidth.selectedItemPosition]
        val fontB = spFont.selectedItemPosition == 1
        val (wm, hm) = sizes[spSize.selectedItemPosition].second
        val cols = (if (fontB) paper.colsB else paper.colsA) / wm
        val boldMode = spBold.selectedItemPosition
        val out = ByteArrayOutputStream()

        out.write(byteArrayOf(0x1B, 0x40))                                        // ESC @ reset
        out.write(byteArrayOf(0x1B, 0x4D, (if (fontB) 1 else 0).toByte()))        // ESC M pilih font
        out.write(byteArrayOf(0x1D, 0x21, (((wm - 1) shl 4) or (hm - 1)).toByte())) // GS ! ukuran

        if (cbLogo.isChecked) {
            logoBytes(paper.dots)?.let {
                out.write(byteArrayOf(0x1B, 0x61, 1))   // tengah
                out.write(it)
                out.write(byteArrayOf(0x1B, 0x61, 0))
                out.write("\n".toByteArray())
            }
        }

        if (spFont.selectedItemPosition >= 2) {
            out.write(textImageBytes(list, paper, wm, hm, boldMode, spFont.selectedItemPosition))
        } else for (p in list) {
            val bold = when (boldMode) { 1 -> true; 2 -> false; else -> p.bold }
            out.write(byteArrayOf(0x1B, 0x61, p.align.toByte()))                  // ESC a rata teks
            out.write(byteArrayOf(0x1B, 0x45, (if (bold) 1 else 0).toByte()))     // ESC E tebal
            out.write(clean(wrap(p.text, cols)).toByteArray(Charsets.ISO_8859_1))
        }

        out.write(byteArrayOf(0x1B, 0x45, 0, 0x1B, 0x61, 0, 0x1D, 0x21, 0))       // reset gaya
        out.write("\n\n\n\n".toByteArray())
        if (cbCut.isChecked) out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))        // potong kertas
        return out.toByteArray()
    }

    // ---------- Kirim ke printer ----------

    @SuppressLint("MissingPermission")
    private fun doPrint() {
        val list = currentParas()
        if (list.isEmpty()) { toast("Pilih file Word/database atau ketik teks dulu"); return }
        val wifi = isWifi()
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull() ?: 9100
        val device = devices.getOrNull(spPrinter.selectedItemPosition)
        if (wifi && ip.isEmpty()) { toast("Isi IP printer dulu"); return }
        if (!wifi && device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        savePrefs()

        Thread {
            var conn: Closeable? = null
            try {
                val data = buildJob(list)
                val os: OutputStream
                if (wifi) {
                    val s = Socket()
                    s.connect(InetSocketAddress(ip, port), 5000)
                    conn = s
                    os = s.getOutputStream()
                } else {
                    val s = device!!.createRfcommSocketToServiceRecord(sppUuid)
                    s.connect()
                    conn = s
                    os = s.outputStream
                }
                sendPaced(os, data)
                runOnUiThread { toast("Selesai dicetak") }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal print: ${e.message}") }
            } finally {
                try { conn?.close() } catch (_: Exception) {}
            }
        }.start()
    }

        private fun sendPaced(os: OutputStream, data: ByteArray) {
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
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
}
