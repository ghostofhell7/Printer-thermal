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
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class MainActivity : AppCompatActivity() {

    // align: 0 kiri, 1 tengah, 2 kanan, 3 rata kiri-kanan
    data class Para(val text: String, val bold: Boolean, val align: Int)

    private class Cfg {
        var mTop = 0f; var mBottom = 0f; var mLeft = 0f; var mRight = 0f
        var indL = 0f; var indR = 0f; var indF = 0f
        var spBefore = 0f; var spAfter = 0f
        var mulIdx = 0; var alignMode = 0
    }

    private class Row(val text: String, val bold: Boolean, val feed: Int)

    private class Snap(
        val fontIdx: Int, val sizeB: Int, val sizeI: Int, val boldMode: Int,
        val widthIdx: Int, val logo: Boolean, val cut: Boolean, val dither: Boolean
    )

    private val dotsOf = listOf(384, 576)
    private val builtSizes = listOf(
        "Normal" to (1 to 1), "Tinggi 2x" to (1 to 2), "Lebar 2x" to (2 to 1),
        "Besar 2x2" to (2 to 2), "Besar 3x3" to (3 to 3), "Besar 4x4" to (4 to 4)
    )
    private val ptSizes = listOf(4f, 5f, 6f, 7f, 8f, 9f, 10f, 12f, 14f, 16f, 20f, 24f)
    private val mulVals = listOf(0f, 0.8f, 1.0f, 1.15f, 1.5f, 2.0f, 2.5f, 3.0f)
    private val mulLabels = listOf("Bawaan printer", "0.8× (rapat)", "1.0×", "1.15×", "1.5×", "2.0×", "2.5×", "3.0×")
    private val alignLabels = listOf("Sesuai dokumen", "Kiri", "Tengah", "Kanan", "Rata kiri-kanan")
    private val fmtItems = listOf("Satu baris per data (dipisah |)", "Per data (judul: nilai)", "Kolom sejajar")
    private val sysFonts = listOf(
        "Sans" to "sans-serif", "Sans medium" to "sans-serif-medium", "Sans ringan" to "sans-serif-light",
        "Sans tipis" to "sans-serif-thin", "Sans tebal" to "sans-serif-black", "Condensed" to "sans-serif-condensed",
        "Serif" to "serif", "Mesin tik" to "serif-monospace", "Monospace" to "monospace",
        "Casual" to "casual", "Cursive" to "cursive", "Small caps" to "sans-serif-smallcaps"
    )

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private val cfg = Cfg()
    private var paras: List<Para> = emptyList()
    private var devices: List<BluetoothDevice> = emptyList()
    private var pdfFile: File? = null
    private var pendingKind = 0
    private var sizeB = 0
    private var sizeI = 4
    private var sizeMode = -1
    private val tfCache = HashMap<String, Typeface>()

    private lateinit var etText: EditText
    private lateinit var tvInfo: TextView
    private lateinit var tvLayout: TextView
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
    private lateinit var cbDither: CheckBox
    private lateinit var layoutBt: LinearLayout
    private lateinit var layoutWifi: LinearLayout

    private val fontsDir get() = File(filesDir, "fonts")
    private val logoFile get() = File(filesDir, "logo.png")

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onFilePicked(uri)
    }
    private val pickLogo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) saveLogo(uri)
    }
    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else toast("Izin Bluetooth diperlukan untuk printer Bluetooth")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Cetak Dokumen"
        val prefs = getSharedPreferences("cetak", MODE_PRIVATE)
        loadCfg(prefs)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        setContentView(ScrollView(this).apply { addView(col) })

        // ---- Sumber data ----
        col.addView(lbl("Ambil isi dari file"))
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(btn("Word") { startPick(1) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        r1.addView(btn("PDF") { startPick(2) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        r1.addView(btn("Excel") { startPick(3) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(r1)
        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r2.addView(btn("Database (.db)") { startPick(4) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        r2.addView(btn("Teks (.txt)") { startPick(5) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(r2)
        tvInfo = TextView(this).apply {
            text = "Belum ada file. Anda juga bisa mengetik teks di kotak bawah."
            setPadding(0, dp(6), 0, 0)
        }
        col.addView(tvInfo)

        // ---- Printer ----
        col.addView(lbl("Koneksi printer"))
        spConn = Spinner(this)
        spConn.items(listOf("Bluetooth", "WiFi / LAN (IP:port)"))
        col.addView(spConn)
        layoutBt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layoutBt.addView(lbl("Printer Bluetooth (sudah di-pair)"))
        spPrinter = Spinner(this)
        layoutBt.addView(spPrinter)
        col.addView(layoutBt)
        layoutWifi = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        etIp = EditText(this).apply { hint = "IP printer, mis. 192.168.1.50"; inputType = InputType.TYPE_CLASS_TEXT }
        etPort = EditText(this).apply { hint = "Port"; setText("9100"); inputType = InputType.TYPE_CLASS_NUMBER }
        layoutWifi.addView(etIp, LinearLayout.LayoutParams(0, WRAP, 2f))
        layoutWifi.addView(etPort, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(layoutWifi)

        col.addView(lbl("Lebar kertas"))
        spWidth = Spinner(this)
        spWidth.items(listOf("58 mm", "80 mm"))
        col.addView(spWidth)

        col.addView(lbl("Jenis font"))
        spFont = Spinner(this)
        spFont.items(fontItems())
        col.addView(spFont)

        col.addView(lbl("Ukuran teks"))
        spSize = Spinner(this)
        col.addView(spSize)

        col.addView(lbl("Teks tebal"))
        spBold = Spinner(this)
        spBold.items(listOf("Sesuai dokumen", "Semua tebal", "Tanpa tebal"))
        col.addView(spBold)

        // ---- Tata letak ----
        col.addView(lbl("Tata letak halaman"))
        col.addView(btn("Tata letak & spasi…") { layoutDialog() })
        tvLayout = TextView(this).apply { textSize = 12f }
        col.addView(tvLayout)

        // ---- Logo & opsi ----
        val logoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        logoRow.addView(btn("Pilih logo") { pickLogo.launch(arrayOf("image/*")) })
        tvLogo = TextView(this).apply { setPadding(dp(8), 0, 0, 0) }
        logoRow.addView(tvLogo, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(logoRow)
        cbLogo = CheckBox(this).apply { text = "Cetak logo di atas" }
        cbCut = CheckBox(this).apply { text = "Potong kertas setelah cetak" }
        cbDither = CheckBox(this).apply { text = "Dithering untuk PDF gambar (foto)" }
        col.addView(cbLogo)
        col.addView(cbCut)
        col.addView(cbDither)

        // ---- Isi ----
        col.addView(lbl("Isi cetakan (bisa diedit)"))
        etText = EditText(this).apply {
            hint = "Pilih file di atas, atau ketik teks di sini"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP
            minLines = 12
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setBackgroundColor(0xFFF2F2F2.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        etText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (pdfFile != null && !s.isNullOrEmpty()) pdfFile = null
            }
        })
        col.addView(etText, LinearLayout.LayoutParams(MATCH, WRAP))

        val act = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        act.addView(btn("Pratinjau") { previewDialog() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        act.addView(btn("PRINT") { doPrint() }, LinearLayout.LayoutParams(0, WRAP, 2f))
        col.addView(act, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })

        // ---- Pulihkan pengaturan ----
        spConn.setSelection(prefs.getInt("conn", 0))
        spWidth.setSelection(prefs.getInt("width", 0))
        spFont.setSelection(prefs.getInt("font", 0).coerceIn(0, maxOf(fontItems().size - 1, 0)))
        spBold.setSelection(prefs.getInt("bold", 0))
        etIp.setText(prefs.getString("ip", ""))
        etPort.setText(prefs.getString("port", "9100"))
        cbLogo.isChecked = prefs.getBoolean("useLogo", false)
        cbCut.isChecked = prefs.getBoolean("cut", false)
        cbDither.isChecked = prefs.getBoolean("dither", false)
        sizeB = prefs.getInt("sizeB", 0)
        sizeI = prefs.getInt("sizeI", 4)

        spConn.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = updateConnUi()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        spFont.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = updateSizeSpinner()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        spSize.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (sizeMode == 0) sizeB = pos else if (sizeMode == 1) sizeI = pos
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        updateConnUi()
        updateSizeSpinner()
        updateLogoLabel()
        updateLayoutSummary()

        if (hasBtPermission()) loadPrinters() else askPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }
    private fun handleIntent(i: android.content.Intent?) {
        if (i == null) return
        val note = i.getStringExtra("note")
        if (note != null) {
            setParas(note.replace("\r\n", "\n").split("\n").map { Para(it, false, 0) })
            tvInfo.text = "Catatan"
            return
        }
        var uri: Uri? = i.getStringExtra("open_uri")?.let { Uri.parse(it) }
        var kind = i.getIntExtra("open_kind", 0)
        if (uri == null) {
            uri = when (i.action) {
                android.content.Intent.ACTION_SEND ->
                    if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)
                    else i.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM)
                android.content.Intent.ACTION_VIEW -> i.data
                else -> null
            }
        }
        if (uri == null) return
        if (kind == 0) kind = guessKind(uri, i.type)
        pendingKind = kind
        onFilePicked(uri)
    }

    private fun guessKind(uri: Uri, mime: String?): Int {
        val n = displayName(uri).lowercase()
        val m = mime ?: ""
        return when {
            n.endsWith(".docx") || m.contains("wordprocessingml") -> 1
            n.endsWith(".pdf") || m == "application/pdf" -> 2
            n.endsWith(".xlsx") || m.contains("spreadsheetml") -> 3
            n.endsWith(".db") || n.endsWith(".sqlite") -> 4
            else -> 5
        }
    }
    // ---------- Util tampilan ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lbl(t: String) = TextView(this).apply {
        text = t
        setTextColor(0xFF666666.toInt())
        setPadding(0, dp(14), 0, dp(2))
    }

    private fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun Spinner.items(list: List<String>) {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, list)
    }

    private fun isWifi() = spConn.selectedItemPosition == 1

    private fun updateConnUi() {
        layoutBt.visibility = if (isWifi()) View.GONE else View.VISIBLE
        layoutWifi.visibility = if (isWifi()) View.VISIBLE else View.GONE
    }

    private fun fmtPt(p: Float) =
        "${p.toInt()} pt" + (if (p <= 5f) " (sangat kecil)" else if (p <= 7f) " (kecil)" else "")

    private fun updateSizeSpinner() {
        val mode = if (spFont.selectedItemPosition >= 2) 1 else 0
        if (mode == sizeMode) return
        sizeMode = mode
        if (mode == 0) {
            spSize.items(builtSizes.map { it.first })
            spSize.setSelection(sizeB.coerceIn(0, builtSizes.size - 1))
        } else {
            spSize.items(ptSizes.map { fmtPt(it) })
            spSize.setSelection(sizeI.coerceIn(0, ptSizes.size - 1))
        }
    }

    private fun fmtNum(v: Float): String = if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

    private fun updateLayoutSummary() {
        tvLayout.text = "Margin atas/bawah/kiri/kanan: ${fmtNum(cfg.mTop)}/${fmtNum(cfg.mBottom)}/" +
            "${fmtNum(cfg.mLeft)}/${fmtNum(cfg.mRight)} mm · spasi baris ${mulLabels[cfg.mulIdx]} · " +
            "rata: ${alignLabels[cfg.alignMode]}"
    }

    // ---------- Font ----------

    private fun customFonts(): List<String> = (fontsDir.listFiles()?.map { it.name } ?: emptyList()).sorted()

    private fun fontKeys(): List<String> = sysFonts.map { "sys:" + it.second } + customFonts().map { "ttf:$it" }

    private fun fontLabel(key: String): String =
        if (key.startsWith("sys:")) sysFonts.firstOrNull { "sys:" + it.second == key }?.first ?: "Sans"
        else key.removePrefix("ttf:").substringBeforeLast('.')

    private fun fontItems(): List<String> =
        listOf("Font A (bawaan printer)", "Font B (bawaan, kecil)") + fontKeys().map { "Gambar: " + fontLabel(it) }

    private fun typefaceFor(key: String, bold: Boolean): Typeface {
        val ck = "$key|$bold"
        tfCache[ck]?.let { return it }
        val base: Typeface = try {
            if (key.startsWith("ttf:")) Typeface.createFromFile(File(fontsDir, key.removePrefix("ttf:")))
            else Typeface.create(key.removePrefix("sys:").ifEmpty { "sans-serif" }, Typeface.NORMAL)
        } catch (e: Exception) {
            Typeface.SANS_SERIF
        }
        val tf = Typeface.create(base, if (bold) Typeface.BOLD else Typeface.NORMAL)
        tfCache[ck] = tf
        return tf
    }

    // ---------- Pengaturan tersimpan ----------

    private fun loadCfg(p: android.content.SharedPreferences) {
        cfg.mTop = p.getFloat("mTop", 0f); cfg.mBottom = p.getFloat("mBottom", 0f)
        cfg.mLeft = p.getFloat("mLeft", 0f); cfg.mRight = p.getFloat("mRight", 0f)
        cfg.indL = p.getFloat("indL", 0f); cfg.indR = p.getFloat("indR", 0f); cfg.indF = p.getFloat("indF", 0f)
        cfg.spBefore = p.getFloat("spBefore", 0f); cfg.spAfter = p.getFloat("spAfter", 0f)
        cfg.mulIdx = p.getInt("mulIdx", 0).coerceIn(0, mulVals.size - 1)
        cfg.alignMode = p.getInt("alignMode", 0).coerceIn(0, alignLabels.size - 1)
    }

    private fun savePrefs() {
        getSharedPreferences("cetak", MODE_PRIVATE).edit()
            .putInt("conn", spConn.selectedItemPosition)
            .putInt("width", spWidth.selectedItemPosition)
            .putInt("font", spFont.selectedItemPosition)
            .putInt("bold", spBold.selectedItemPosition)
            .putInt("sizeB", sizeB).putInt("sizeI", sizeI)
            .putString("ip", etIp.text.toString().trim())
            .putString("port", etPort.text.toString().trim())
            .putBoolean("useLogo", cbLogo.isChecked)
            .putBoolean("cut", cbCut.isChecked)
            .putBoolean("dither", cbDither.isChecked)
            .putFloat("mTop", cfg.mTop).putFloat("mBottom", cfg.mBottom)
            .putFloat("mLeft", cfg.mLeft).putFloat("mRight", cfg.mRight)
            .putFloat("indL", cfg.indL).putFloat("indR", cfg.indR).putFloat("indF", cfg.indF)
            .putFloat("spBefore", cfg.spBefore).putFloat("spAfter", cfg.spAfter)
            .putInt("mulIdx", cfg.mulIdx).putInt("alignMode", cfg.alignMode)
            .putString("btAddr", devices.getOrNull(spPrinter.selectedItemPosition)?.address)
            .apply()
    }

    // ---------- Dialog tata letak ----------

    private fun layoutDialog() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val fields = mutableMapOf<String, EditText>()

        fun head(t: String) = TextView(this).apply {
            text = t
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(2))
        }

        fun num(key: String, label: String, v: Float): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply { text = label }, LinearLayout.LayoutParams(0, WRAP, 1f))
            val e = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(fmtNum(v))
                gravity = Gravity.END
            }
            fields[key] = e
            row.addView(e, LinearLayout.LayoutParams(dp(100), WRAP))
            row.addView(TextView(this).apply { text = " mm" })
            return row
        }

        body.addView(head("Margin halaman"))
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((name, v) in listOf("Tanpa margin" to 0f, "Sempit" to 2f, "Normal" to 4f, "Lebar" to 8f)) {
            presets.addView(Button(this).apply {
                text = name
                isAllCaps = false
                textSize = 11f
                setOnClickListener {
                    for (k in listOf("mTop", "mBottom", "mLeft", "mRight")) fields[k]?.setText(fmtNum(v))
                }
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        body.addView(presets)
        body.addView(num("mTop", "Atas", cfg.mTop))
        body.addView(num("mBottom", "Bawah", cfg.mBottom))
        body.addView(num("mLeft", "Kiri", cfg.mLeft))
        body.addView(num("mRight", "Kanan", cfg.mRight))

        body.addView(head("Indentasi paragraf"))
        body.addView(num("indL", "Kiri", cfg.indL))
        body.addView(num("indR", "Kanan", cfg.indR))
        body.addView(num("indF", "Baris pertama", cfg.indF))

        body.addView(head("Spasi paragraf"))
        body.addView(num("spBefore", "Sebelum", cfg.spBefore))
        body.addView(num("spAfter", "Sesudah", cfg.spAfter))

        body.addView(head("Spasi baris"))
        val spMul = Spinner(this)
        spMul.items(mulLabels)
        spMul.setSelection(cfg.mulIdx)
        body.addView(spMul)

        body.addView(head("Perataan teks"))
        val spAlign = Spinner(this)
        spAlign.items(alignLabels)
        spAlign.setSelection(cfg.alignMode)
        body.addView(spAlign)

        val sv = ScrollView(this)
        sv.addView(body)
        AlertDialog.Builder(this)
            .setTitle("Tata letak & spasi")
            .setView(sv)
            .setPositiveButton("Terapkan") { _, _ ->
                fun f(k: String): Float =
                    (fields[k]?.text?.toString()?.replace(',', '.')?.toFloatOrNull() ?: 0f).coerceIn(0f, 100f)
                cfg.mTop = f("mTop"); cfg.mBottom = f("mBottom"); cfg.mLeft = f("mLeft"); cfg.mRight = f("mRight")
                cfg.indL = f("indL"); cfg.indR = f("indR"); cfg.indF = f("indF")
                cfg.spBefore = f("spBefore"); cfg.spAfter = f("spAfter")
                cfg.mulIdx = spMul.selectedItemPosition
                cfg.alignMode = spAlign.selectedItemPosition
                updateLayoutSummary()
                savePrefs()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- Pilih file ----------

    private fun startPick(kind: Int) {
        pendingKind = kind
        pickFile.launch(
            when (kind) {
                1 -> arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                2 -> arrayOf("application/pdf")
                5 -> arrayOf("text/*")
                else -> arrayOf("*/*")
            }
        )
    }

    private fun onFilePicked(uri: Uri) {
           try { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val shownName = displayName(uri)
        Recents.add(this, pendingKind, shownName, uri.toString())
        tvInfo.text = "Sumber: " + shownName     
        when (pendingKind) {
            1 -> loadDocx(uri)
            2 -> loadPdf(uri)
            3 -> loadXlsx(uri)
            4 -> loadDb(uri)
            else -> loadTxt(uri)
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
        return name ?: "file"
    }

    private fun copyToCache(uri: Uri, name: String): File {
        val f = File(cacheDir, name)
        contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    private fun setParas(list: List<Para>) {
        paras = list
        etText.setText(list.joinToString("\n") { it.text })
        pdfFile = null
    }

    private fun currentParas(): List<Para> =
        etText.text.toString().split("\n").dropLastWhile { it.isEmpty() }
            .mapIndexed { i, t -> Para(t, paras.getOrNull(i)?.bold ?: false, paras.getOrNull(i)?.align ?: 0) }

    private fun choose2(
        title: String, la: String, a: List<String>, lb: String, b: List<String>, onOk: (Int, Int) -> Unit
    ) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val s1 = Spinner(this)
        s1.items(a)
        val s2 = Spinner(this)
        s2.items(b)
        body.addView(lbl(la))
        body.addView(s1)
        body.addView(lbl(lb))
        body.addView(s2)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(body)
            .setPositiveButton("Muat") { _, _ -> onOk(s1.selectedItemPosition, s2.selectedItemPosition) }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- Word ----------

    private fun loadTxt(uri: Uri) {
        try {
            val t = contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
            setParas(t.replace("\r\n", "\n").split("\n").map { Para(it, false, 0) })
        } catch (e: Exception) {
            toast("Gagal membaca file: ${e.message}")
        }
    }

    private fun loadDocx(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)!!.use { setParas(extractDocx(ZipInputStream(it))) }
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
                    "jc" -> when (attr(parser, "val")) {
                        "center" -> align = 1
                        "right", "end" -> align = 2
                        "both", "distribute" -> align = 3
                    }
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

    // ---------- PDF ----------

    private fun loadPdf(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle("Impor PDF")
            .setItems(arrayOf("Ambil teks (bisa diedit)", "Cetak sebagai gambar halaman")) { _, w ->
                if (w == 0) pdfText(uri) else pdfImage(uri)
            }
            .show()
    }

    private fun pdfText(uri: Uri) {
        toast("Membaca PDF...")
        Thread {
            try {
                PDFBoxResourceLoader.init(applicationContext)
                val text = contentResolver.openInputStream(uri)!!.use { ins ->
                    val doc = PDDocument.load(ins)
                    try {
                        val st = PDFTextStripper()
                        st.startPage = 1
                        st.endPage = 60
                        st.getText(doc)
                    } finally {
                        doc.close()
                    }
                }
                runOnUiThread {
                    if (text.isBlank()) {
                        toast("PDF ini tidak berisi teks (mungkin hasil scan). Pilih \"Cetak sebagai gambar halaman\".")
                    } else {
                        setParas(text.replace("\r\n", "\n").split("\n").map { Para(it.trimEnd(), false, 0) })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal membaca PDF: ${e.message}") }
            }
        }.start()
    }

    private fun pdfImage(uri: Uri) {
        try {
            val f = copyToCache(uri, "import.pdf")
            val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(pfd)
            val n = r.pageCount
            r.close()
            pfd.close()
            etText.setText("")
            pdfFile = f
            paras = emptyList()
            tvInfo.text = tvInfo.text.toString() + "\nPDF gambar: $n halaman" + (if (n > 40) " (hanya 40 halaman pertama dicetak)" else "")
        } catch (e: Exception) {
            toast("Gagal membuka PDF: ${e.message}")
        }
    }

    // ---------- Excel (.xlsx) ----------

    private fun newParser(ins: InputStream): XmlPullParser =
        XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser().apply {
            setInput(ins, "UTF-8")
        }

    private fun xlsxSheets(file: File): List<Pair<String, String>> {
        ZipFile(file).use { z ->
            val rels = mutableMapOf<String, String>()
            z.getEntry("xl/_rels/workbook.xml.rels")?.let { e ->
                val p = newParser(z.getInputStream(e))
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                        rels[attr(p, "Id")] = attr(p, "Target")
                    }
                    ev = p.next()
                }
            }
            val out = mutableListOf<Pair<String, String>>()
            val we = z.getEntry("xl/workbook.xml") ?: return out
            val p = newParser(z.getInputStream(we))
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "sheet") {
                    val t = rels[attr(p, "id")] ?: ""
                    if (t.isNotEmpty()) {
                        out.add(attr(p, "name") to (if (t.startsWith("/")) t.removePrefix("/") else "xl/$t"))
                    }
                }
                ev = p.next()
            }
            return out
        }
    }

    private fun colIndex(ref: String): Int {
        val letters = ref.takeWhile { it.isLetter() }
        if (letters.isEmpty()) return -1
        var n = 0
        for (ch in letters.uppercase()) n = n * 26 + (ch - 'A' + 1)
        return n - 1
    }

    private fun xlsxRows(file: File, path: String): List<List<String>> {
        ZipFile(file).use { z ->
            val shared = mutableListOf<String>()
            z.getEntry("xl/sharedStrings.xml")?.let { e ->
                val p = newParser(z.getInputStream(e))
                val sb = StringBuilder()
                var inSi = false
                var inPh = false
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        XmlPullParser.START_TAG -> when (p.name) {
                            "si" -> { inSi = true; sb.setLength(0) }
                            "rPh" -> inPh = true
                            "t" -> if (inSi && !inPh) sb.append(p.nextText())
                        }
                        XmlPullParser.END_TAG -> when (p.name) {
                            "si" -> { shared.add(sb.toString()); inSi = false }
                            "rPh" -> inPh = false
                        }
                    }
                    ev = p.next()
                }
            }

            val rows = mutableListOf<List<String>>()
            val e = z.getEntry(path) ?: return rows
            val p = newParser(z.getInputStream(e))
            var cells = mutableListOf<String>()
            var col = 0
            var type = ""
            var value = ""
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT && rows.size < 2000) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "row" -> cells = mutableListOf()
                        "c" -> {
                            val ci = colIndex(attr(p, "r"))
                            col = if (ci >= 0) ci else cells.size
                            type = attr(p, "t")
                            value = ""
                        }
                        "v" -> value = p.nextText()
                        "t" -> if (type == "inlineStr") value += p.nextText()
                    }
                    XmlPullParser.END_TAG -> when (p.name) {
                        "c" -> {
                            while (cells.size < col) cells.add("")
                            val text = when (type) {
                                "s" -> shared.getOrNull(value.trim().toIntOrNull() ?: -1) ?: ""
                                "b" -> if (value.trim() == "1") "TRUE" else "FALSE"
                                else -> value
                            }
                            if (cells.size == col) cells.add(text) else if (col < cells.size) cells[col] = text
                        }
                        "row" -> rows.add(cells)
                    }
                }
                ev = p.next()
            }
            return rows
        }
    }

    private fun loadXlsx(uri: Uri) {
        try {
            val f = copyToCache(uri, "import.xlsx")
            val sheets = xlsxSheets(f)
            if (sheets.isEmpty()) { toast("Tidak ada lembar kerja di file ini"); return }
            choose2("Impor Excel", "Lembar kerja", sheets.map { it.first }, "Format data", fmtItems) { a, b ->
                try {
                    val rows = xlsxRows(f, sheets[a].second).filter { r -> r.any { it.isNotBlank() } }
                    if (rows.isEmpty()) { toast("Lembar kerja kosong"); return@choose2 }
                    setParas(rowsToParas(rows, b))
                    toast("${rows.size} baris dimuat")
                } catch (e: Exception) {
                    toast("Gagal membaca lembar: ${e.message}")
                }
            }
        } catch (e: Exception) {
            val m = e.message ?: ""
            toast(if (m.contains("zip", true)) "Hanya format .xlsx yang didukung (bukan .xls lama)" else "Gagal membuka Excel: $m")
        }
    }

    // ---------- Database ----------

    private fun loadDb(uri: Uri) {
        try {
            val f = copyToCache(uri, "import.db")
            val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
            val tables = mutableListOf<String>()
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type IN ('table','view') " +
                    "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%' ORDER BY name", null
            ).use { c -> while (c.moveToNext()) tables.add(c.getString(0)) }
            db.close()
            if (tables.isEmpty()) { toast("Tidak ada tabel di database ini"); return }
            choose2("Impor database", "Tabel", tables, "Format data", fmtItems) { a, b -> readTable(f, tables[a], b) }
        } catch (e: Exception) {
            toast("Gagal membuka database: ${e.message}")
        }
    }

    private fun readTable(f: File, table: String, fmt: Int) {
        try {
            val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
            val rows = mutableListOf<List<String>>()
            db.rawQuery("SELECT * FROM \"" + table.replace("\"", "\"\"") + "\" LIMIT 201", null).use { c ->
                rows.add(c.columnNames.toList())
                while (c.moveToNext()) {
                    rows.add((0 until c.columnCount).map { i ->
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> ""
                            Cursor.FIELD_TYPE_BLOB -> "[data]"
                            else -> c.getString(i) ?: ""
                        }
                    })
                }
            }
            db.close()
            setParas(rowsToParas(rows, fmt))
            toast("${rows.size - 1} data dimuat (maks. 200)")
        } catch (e: Exception) {
            toast("Gagal membaca tabel: ${e.message}")
        }
    }

    private fun rowsToParas(rows: List<List<String>>, fmt: Int): List<Para> {
        val out = mutableListOf<Para>()
        if (rows.isEmpty()) return out
        when (fmt) {
            0 -> rows.forEachIndexed { i, r -> out.add(Para(r.joinToString(" | "), i == 0, 0)) }
            1 -> {
                val head = rows[0]
                for (i in 1 until rows.size) {
                    val r = rows[i]
                    for (c in r.indices) {
                        if (r[c].isNotBlank()) {
                            out.add(Para((head.getOrNull(c) ?: "Kolom ${c + 1}") + ": " + r[c], false, 0))
                        }
                    }
                    out.add(Para("-".repeat(32), false, 0))
                }
            }
            else -> {
                val n = rows.maxOf { it.size }
                val w = IntArray(n) { c -> minOf(24, rows.maxOf { (it.getOrNull(c) ?: "").length }) }
                rows.forEachIndexed { i, r ->
                    val line = (0 until n).joinToString(" ") { c ->
                        (r.getOrNull(c) ?: "").take(w[c]).padEnd(w[c])
                    }.trimEnd()
                    out.add(Para(line, i == 0, 0))
                }
            }
        }
        return out
    }

    // ---------- Logo ----------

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

    private fun logoBytes(paperDots: Int): ByteArray? {
        if (!logoFile.exists()) return null
        val src = BitmapFactory.decodeFile(logoFile.path) ?: return null
        val w = (paperDots * 0.6).toInt() / 8 * 8
        val h = (src.height * w.toFloat() / src.width).toInt().coerceAtLeast(1)
        return rasterBytes(Bitmap.createScaledBitmap(src, w, h, true), 128)
    }

    // ---------- Printer ----------

    private fun hasBtPermission() =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun loadPrinters() {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        devices = adapter?.bondedDevices?.toList() ?: emptyList()
        val names = if (devices.isEmpty()) listOf("(belum ada printer ter-pair)") else devices.map { it.name ?: it.address }
        spPrinter.items(names)
        val last = getSharedPreferences("cetak", MODE_PRIVATE).getString("btAddr", null)
            ?: getSharedPreferences("p", MODE_PRIVATE).getString("btAddr", null)
        val idx = devices.indexOfFirst { it.address == last }
        if (idx >= 0) spPrinter.setSelection(idx)
    }

    // ---------- Raster & umpan kertas ----------

    private fun feedDots(out: ByteArrayOutputStream, dots: Int) {
        var r = dots
        while (r > 0) {
            val n = minOf(255, r)
            out.write(byteArrayOf(0x1B, 0x4A, n.toByte()))
            r -= n
        }
    }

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

    // Gambar halaman PDF: hitam-putih (opsional dithering), ditempatkan sesuai margin kiri
    private fun rasterGray(bmp: Bitmap, dots: Int, xoffDots: Int, dither: Boolean): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val gray = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val px = bmp.getPixel(x, y)
            gray[y * w + x] = 0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
        }
        if (dither) {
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
        val bo = xoffDots / 8
        val thr = if (dither) 128f else 170f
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
                        if (gray[(y + r) * w + bx * 8 + bit] < thr) b = b or (0x80 shr bit)
                    }
                    if (bo + bx < bprFull) row[bo + bx] = b.toByte()
                }
                out.write(row)
            }
            y += rows
        }
        return out.toByteArray()
    }

    private fun pdfPagesBytes(file: File, dots: Int, dither: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            val lm = Math.round(cfg.mLeft * 8f)
            val rm = Math.round(cfg.mRight * 8f)
            val w = ((dots - lm - rm) / 8 * 8).coerceAtLeast(64)
            val xoff = lm / 8 * 8
            val n = minOf(r.pageCount, 40)
            for (i in 0 until n) {
                val page = r.openPage(i)
                val h = (page.height * w.toFloat() / page.width).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                page.close()
                out.write(rasterGray(bmp, dots, xoff, dither))
                bmp.recycle()
            }
        } finally {
            r.close()
            pfd.close()
        }
        return out.toByteArray()
    }

    // ---------- Tata letak teks ----------

    private fun clean(s: String) = s
        .replace('\u2019', '\'').replace('\u2018', '\'')
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2013', '-').replace('\u2014', '-')
        .replace("\u2026", "...").replace('\u2022', '-').replace('\u00A0', ' ')

    private fun wrapVar(src: String, firstW: Int, restW: Int): List<String> {
        val res = mutableListOf<String>()
        var l = src.trimEnd()
        var w = firstW
        while (l.length > w) {
            var cut = l.lastIndexOf(' ', w)
            if (cut <= 0) cut = w
            res.add(l.substring(0, cut).trimEnd())
            l = l.substring(cut).trimStart()
            w = restW
        }
        res.add(l)
        return res
    }

    private fun justify(l: String, w: Int): String {
        val words = l.split(" ").filter { it.isNotEmpty() }
        if (words.size < 2) return l
        val total = words.sumOf { it.length }
        val gaps = words.size - 1
        val space = (w - total).coerceAtLeast(gaps)
        val base = space / gaps
        var extra = space % gaps
        val sb = StringBuilder()
        words.forEachIndexed { i, wd ->
            sb.append(wd)
            if (i < gaps) {
                sb.append(" ".repeat(base + (if (extra > 0) 1 else 0)))
                if (extra > 0) extra--
            }
        }
        return sb.toString()
    }

    private fun layoutText(list: List<Para>, totalCols: Int, cwDots: Int, boldMode: Int): List<Row> {
        fun ch(mm: Float) = Math.round(mm * 8f / cwDots)
        val lm = ch(cfg.mLeft)
        val rm = ch(cfg.mRight)
        val width = (totalCols - lm - rm).coerceAtLeast(4)
        val rows = mutableListOf<Row>()
        for (p in list) {
            val bold = when (boldMode) { 1 -> true; 2 -> false; else -> p.bold }
            val text = clean(p.text).trimEnd()
            if (text.isBlank()) { rows.add(Row("", false, 0)); continue }
            val indL = ch(cfg.indL).coerceAtLeast(0)
            val indR = ch(cfg.indR).coerceAtLeast(0)
            val indF = ch(cfg.indF).coerceAtLeast(0)
            val avail = (width - indL - indR).coerceAtLeast(4)
            val firstW = (avail - indF).coerceAtLeast(2)
            if (cfg.spBefore > 0f) rows.add(Row("", false, Math.round(cfg.spBefore * 8f)))
            val align = when (cfg.alignMode) { 1 -> 0; 2 -> 1; 3 -> 2; 4 -> 3; else -> p.align }
            val wrapped = wrapVar(text, firstW, avail)
            wrapped.forEachIndexed { k, l ->
                val first = k == 0
                val w = if (first) firstW else avail
                val last = k == wrapped.size - 1
                val body = when {
                    align == 3 && !last && l.contains(' ') -> justify(l, w)
                    align == 1 -> " ".repeat(((w - l.length) / 2).coerceAtLeast(0)) + l
                    align == 2 -> " ".repeat((w - l.length).coerceAtLeast(0)) + l
                    else -> l
                }
                val pad = lm + indL + (if (first) indF else 0)
                rows.add(Row(" ".repeat(pad) + body, bold, 0))
            }
            if (cfg.spAfter > 0f) rows.add(Row("", false, Math.round(cfg.spAfter * 8f)))
        }
        return rows
    }

    private fun textModeBytes(list: List<Para>, dots: Int, fontB: Boolean, sizeIdx: Int, boldMode: Int): ByteArray {
        val (wm, hm) = builtSizes[sizeIdx.coerceIn(0, builtSizes.size - 1)].second
        val cw = (if (fontB) 9 else 12) * wm
        val rows = layoutText(list, dots / cw, cw, boldMode)
        val out = ByteArrayOutputStream()
        fun cmd(vararg b: Int) = out.write(ByteArray(b.size) { b[it].toByte() })
        cmd(0x1B, 0x4D, if (fontB) 1 else 0)
        cmd(0x1D, 0x21, ((wm - 1) shl 4) or (hm - 1))
        val mul = mulVals[cfg.mulIdx]
        if (mul > 0f) cmd(0x1B, 0x33, minOf(255, Math.round(30f * mul * hm))) else cmd(0x1B, 0x32)
        for (r in rows) {
            if (r.feed > 0) {
                feedDots(out, r.feed)
            } else {
                cmd(0x1B, 0x45, if (r.bold) 1 else 0)
                out.write((r.text + "\n").toByteArray(Charsets.ISO_8859_1))
            }
        }
        cmd(0x1B, 0x45, 0, 0x1D, 0x21, 0, 0x1B, 0x32, 0x1B, 0x4D, 0)
        return out.toByteArray()
    }

    private fun wrapPxVar(src: String, paint: Paint, firstW: Float, restW: Float): List<String> {
        val res = mutableListOf<String>()
        var l = src.trimEnd()
        var w = firstW
        while (l.isNotEmpty() && paint.measureText(l) > w) {
            var n = paint.breakText(l, true, w, null)
            if (n <= 0) n = 1
            var cut = l.lastIndexOf(' ', n)
            if (cut <= 0) cut = n
            res.add(l.substring(0, cut).trimEnd())
            l = l.substring(cut).trimStart()
            w = restW
        }
        res.add(l)
        return res
    }

    // Mode gambar: setiap baris digambar dengan font pilihan; emit(bitmap, 0) atau emit(null, feedDots)
    private fun renderTextImages(
        list: List<Para>, dots: Int, key: String, pt: Float, boldMode: Int, emit: (Bitmap?, Int) -> Unit
    ) {
        val base = Paint().apply {
            isAntiAlias = true
            color = Color.BLACK
            textSize = pt * 203f / 72f
        }
        fun px(mm: Float) = mm * 8f
        val lm = px(cfg.mLeft)
        val rm = px(cfg.mRight)
        val width = (dots - lm - rm).coerceAtLeast(40f)
        val mul = if (mulVals[cfg.mulIdx] > 0f) mulVals[cfg.mulIdx] else 1f
        for (p in list) {
            val bold = when (boldMode) { 1 -> true; 2 -> false; else -> p.bold }
            base.typeface = typefaceFor(key, bold)
            val fm = base.fontMetrics
            val textH = fm.descent - fm.ascent
            val lineH = Math.ceil((textH * mul).toDouble()).toInt().coerceAtLeast(6) + 2
            val text = clean(p.text).trimEnd()
            if (text.isBlank()) { emit(null, lineH); continue }
            val indL = px(cfg.indL)
            val indR = px(cfg.indR)
            val indF = px(cfg.indF)
            val avail = (width - indL - indR).coerceAtLeast(30f)
            val firstW = (avail - indF).coerceAtLeast(20f)
            if (cfg.spBefore > 0f) emit(null, Math.round(px(cfg.spBefore)))
            val align = when (cfg.alignMode) { 1 -> 0; 2 -> 1; 3 -> 2; 4 -> 3; else -> p.align }
            val wrapped = wrapPxVar(text, base, firstW, avail)
            wrapped.forEachIndexed { k, l ->
                val first = k == 0
                val w = if (first) firstW else avail
                val x0 = lm + indL + (if (first) indF else 0f)
                val bmp = Bitmap.createBitmap(dots, lineH, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawColor(Color.WHITE)
                val y = -fm.ascent + (lineH - textH) / 2f
                val tw = base.measureText(l)
                if (align == 3 && k < wrapped.size - 1 && l.contains(' ')) {
                    val words = l.split(" ").filter { it.isNotEmpty() }
                    var total = 0f
                    for (wd in words) total += base.measureText(wd)
                    val gap = if (words.size > 1) (w - total) / (words.size - 1) else 0f
                    var x = x0
                    for (wd in words) {
                        c.drawText(wd, x, y, base)
                        x += base.measureText(wd) + gap
                    }
                } else if (align == 1) {
                    c.drawText(l, x0 + (w - tw) / 2f, y, base)
                } else if (align == 2) {
                    c.drawText(l, x0 + w - tw, y, base)
                } else {
                    c.drawText(l, x0, y, base)
                }
                emit(bmp, 0)
            }
            if (cfg.spAfter > 0f) emit(null, Math.round(px(cfg.spAfter)))
        }
    }

    private fun snap() = Snap(
        spFont.selectedItemPosition, sizeB, sizeI, spBold.selectedItemPosition,
        spWidth.selectedItemPosition, cbLogo.isChecked, cbCut.isChecked, cbDither.isChecked
    )

    private fun buildJob(list: List<Para>, s: Snap): ByteArray {
        val dots = dotsOf[s.widthIdx.coerceIn(0, 1)]
        val out = ByteArrayOutputStream()
        fun cmd(vararg b: Int) = out.write(ByteArray(b.size) { b[it].toByte() })
        cmd(0x1B, 0x40)
        feedDots(out, Math.round(cfg.mTop * 8f))
        if (s.logo) {
            logoBytes(dots)?.let {
                cmd(0x1B, 0x61, 1)
                out.write(it)
                cmd(0x1B, 0x61, 0)
                out.write("\n".toByteArray())
            }
        }
        val pf = pdfFile
        when {
            pf != null -> out.write(pdfPagesBytes(pf, dots, s.dither))
            s.fontIdx >= 2 -> {
                val key = fontKeys().getOrElse(s.fontIdx - 2) { "sys:sans-serif" }
                val pt = ptSizes[s.sizeI.coerceIn(0, ptSizes.size - 1)]
                renderTextImages(list, dots, key, pt, s.boldMode) { bmp, feed ->
                    if (bmp != null) {
                        out.write(rasterBytes(bmp, 170))
                        bmp.recycle()
                    } else {
                        feedDots(out, feed)
                    }
                }
            }
            else -> out.write(textModeBytes(list, dots, s.fontIdx == 1, s.sizeB, s.boldMode))
        }
        feedDots(out, Math.round(cfg.mBottom * 8f))
        out.write("\n\n\n\n".toByteArray())
        if (s.cut) cmd(0x1D, 0x56, 0x42, 0x00)
        return out.toByteArray()
    }

    // ---------- Pratinjau ----------

    private fun previewDialog() {
        if (pdfFile != null) { toast("Pratinjau tidak tersedia untuk PDF yang dicetak sebagai gambar"); return }
        val list = currentParas().take(120)
        if (list.isEmpty()) { toast("Belum ada teks"); return }
        val s = snap()
        val dots = dotsOf[s.widthIdx.coerceIn(0, 1)]
        val sv = ScrollView(this)
        if (s.fontIdx >= 2) {
            val pieces = mutableListOf<Pair<Bitmap?, Int>>()
            var total = 0
            val key = fontKeys().getOrElse(s.fontIdx - 2) { "sys:sans-serif" }
            val pt = ptSizes[s.sizeI.coerceIn(0, ptSizes.size - 1)]
            renderTextImages(list.take(60), dots, key, pt, s.boldMode) { bmp, feed ->
                if (total < 4000) {
                    pieces.add(bmp to feed)
                    total += bmp?.height ?: feed
                }
            }
            val big = Bitmap.createBitmap(dots, maxOf(total, 10), Bitmap.Config.ARGB_8888)
            val c = Canvas(big)
            c.drawColor(Color.WHITE)
            var y = 0f
            for ((b, f) in pieces) {
                if (b != null) { c.drawBitmap(b, 0f, y, null); y += b.height } else y += f
            }
            sv.addView(ImageView(this).apply {
                setImageBitmap(big)
                adjustViewBounds = true
                setBackgroundColor(Color.WHITE)
            })
        } else {
            val (wm, hm) = builtSizes[s.sizeB.coerceIn(0, builtSizes.size - 1)].second
            val cw = (if (s.fontIdx == 1) 9 else 12) * wm
            val rows = layoutText(list, dots / cw, cw, s.boldMode)
            val sb = StringBuilder()
            for (r in rows) {
                if (r.feed > 0) sb.append("\n".repeat(r.feed / 24)) else sb.append(r.text).append('\n')
            }
            sv.addView(TextView(this).apply {
                text = sb.toString()
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setTextColor(Color.BLACK)
                setBackgroundColor(Color.WHITE)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Pratinjau")
            .setView(sv)
            .setPositiveButton("Tutup", null)
            .show()
    }

    // ---------- Kirim ke printer ----------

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

    @SuppressLint("MissingPermission")
    private fun doPrint() {
        val list = currentParas()
        if (pdfFile == null && list.isEmpty()) { toast("Pilih file atau ketik teks dulu"); return }
        val wifi = isWifi()
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull() ?: 9100
        val device = devices.getOrNull(spPrinter.selectedItemPosition)
        if (wifi && ip.isEmpty()) { toast("Isi IP printer dulu"); return }
        if (!wifi && device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        savePrefs()
        val s = snap()
        toast("Menyusun cetakan...")

        Thread {
            var conn: Closeable? = null
            try {
                val data = buildJob(list, s)
                val os: OutputStream
                if (wifi) {
                    val sk = Socket()
                    sk.connect(InetSocketAddress(ip, port), 5000)
                    conn = sk
                    os = sk.getOutputStream()
                } else {
                    val sk = device!!.createRfcommSocketToServiceRecord(sppUuid)
                    sk.connect()
                    conn = sk
                    os = sk.outputStream
                }
                sendPaced(os, data)
                Recents.logPrint(this)
                runOnUiThread { toast("Selesai dicetak") }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal print: ${e.message}") }
            } finally {
                try { conn?.close() } catch (_: Exception) {}
            }
        }.start()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
}
