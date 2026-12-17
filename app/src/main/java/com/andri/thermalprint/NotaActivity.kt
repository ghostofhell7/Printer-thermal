package com.andri.thermalprint

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class NotaActivity : AppCompatActivity() {

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    private var devices: List<BluetoothDevice> = emptyList()

    private lateinit var spPrinter: Spinner
    private lateinit var spWidth: Spinner
    private lateinit var etNama: EditText
    private lateinit var etAlamat: EditText
    private lateinit var etTelp: EditText
    private lateinit var etNo: EditText
    private lateinit var etTgl: EditText
    private lateinit var etPelanggan: EditText
    private lateinit var etBayar: EditText
    private lateinit var etFooter: EditText
    private lateinit var itemsBox: LinearLayout
    private lateinit var tvTotal: TextView

    private class Row(
        val box: LinearLayout,
        val name: EditText,
        val qty: EditText,
        val price: EditText,
        val sub: TextView
    )

    private val rows = mutableListOf<Row>()

    private val askPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadPrinters() else toast("Izin Bluetooth diperlukan")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Nota Penjualan"
        val prefs = getSharedPreferences("nota", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(label("Data usaha (tersimpan otomatis)"))
        etNama = field("Nama usaha", prefs.getString("nama", "") ?: "")
        etAlamat = field("Alamat", prefs.getString("alamat", "") ?: "")
        etTelp = field("Telepon", prefs.getString("telp", "") ?: "", InputType.TYPE_CLASS_PHONE)
        root.addView(etNama)
        root.addView(etAlamat)
        root.addView(etTelp)

        root.addView(label("Data nota"))
        etNo = field("No. nota", SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()))
        etTgl = field("Tanggal", SimpleDateFormat("dd/MM/yyyy", Locale("id", "ID")).format(Date()))
        etPelanggan = field("Nama pelanggan / outlet", prefs.getString("pelanggan", "") ?: "")
        root.addView(etNo)
        root.addView(etTgl)
        root.addView(etPelanggan)

        root.addView(label("Item (tiap item bisa diedit sendiri)"))
        itemsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(itemsBox)
        root.addView(Button(this).apply {
            text = "+ Tambah item"
            setOnClickListener { addRow() }
        })

        etBayar = field("Uang diterima / bayar (boleh kosong)", prefs.getString("bayar", "") ?: "", InputType.TYPE_CLASS_NUMBER)
        root.addView(etBayar)
        tvTotal = TextView(this).apply {
            textSize = 18f
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(tvTotal)
        etBayar.onChange { updateTotals() }

        root.addView(label("Catatan kaki"))
        etFooter = field(
            "Catatan kaki",
            prefs.getString("footer", "Terima kasih") ?: "Terima kasih",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        )
        root.addView(etFooter)

        root.addView(label("Printer"))
        spPrinter = Spinner(this)
        spWidth = Spinner(this)
        spWidth.items(listOf("58 mm", "80 mm"))
        spWidth.setSelection(prefs.getInt("width", 0))
        root.addView(spPrinter)
        root.addView(spWidth)

        root.addView(Button(this).apply {
            text = "NOTA BARU"
            setOnClickListener {
                AlertDialog.Builder(this@NotaActivity)
                    .setMessage("Kosongkan nota ini?")
                    .setPositiveButton("Ya") { _, _ -> newNota() }
                    .setNegativeButton("Batal", null)
                    .show()
            }
        })
        root.addView(Button(this).apply {
            text = "PRINT"
            setOnClickListener { doPrint() }
        })

        // Pulihkan draft item
        val saved = prefs.getString("items", null)
        if (saved != null) {
            try {
                val a = JSONArray(saved)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    addRow(o.optString("n"), o.optString("q", "1"), o.optString("p"))
                }
            } catch (_: Exception) {
            }
        }
        if (rows.isEmpty()) addRow()
        updateTotals()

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

    private fun field(hint: String, text: String = "", type: Int = InputType.TYPE_CLASS_TEXT) =
        EditText(this).apply {
            this.hint = hint
            inputType = type
            setText(text)
        }

    private fun Spinner.items(list: List<String>) {
        adapter = ArrayAdapter(this@NotaActivity, android.R.layout.simple_spinner_dropdown_item, list)
    }

    private fun EditText.onChange(f: () -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { f() }
        })
    }

    private fun addRow(n: String = "", q: String = "1", p: String = "") {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF2F2F2.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        }
        val name = field("Nama barang", n)
        val qty = field("Qty", q, InputType.TYPE_CLASS_NUMBER)
        val price = field("Harga satuan", p, InputType.TYPE_CLASS_NUMBER)
        val sub = TextView(this).apply {
            gravity = Gravity.END
            text = "0"
        }
        val del = Button(this).apply { text = "Hapus" }

        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(qty, LinearLayout.LayoutParams(0, WRAP, 1f))
        line.addView(price, LinearLayout.LayoutParams(0, WRAP, 2f))
        line.addView(sub, LinearLayout.LayoutParams(0, WRAP, 2f))
        line.addView(del, LinearLayout.LayoutParams(WRAP, WRAP))
        box.addView(name, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(line, LinearLayout.LayoutParams(MATCH, WRAP))

        val row = Row(box, name, qty, price, sub)
        qty.onChange { updateTotals() }
        price.onChange { updateTotals() }
        del.setOnClickListener {
            itemsBox.removeView(box)
            rows.remove(row)
            updateTotals()
        }
        rows.add(row)
        itemsBox.addView(box)
        updateTotals()
    }

    private fun newNota() {
        etNo.setText(SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()))
        etTgl.setText(SimpleDateFormat("dd/MM/yyyy", Locale("id", "ID")).format(Date()))
        etPelanggan.setText("")
        etBayar.setText("")
        rows.clear()
        itemsBox.removeAllViews()
        addRow()
    }

    // ---------- Hitung ----------

    private fun num(e: EditText): Long = e.text.toString().filter { it.isDigit() }.toLongOrNull() ?: 0L

    private fun rp(n: Long): String = NumberFormat.getInstance(Locale("id", "ID")).format(n)

    private fun totalOf(): Long = rows.fold(0L) { a, r -> a + num(r.qty) * num(r.price) }

    private fun updateTotals() {
        for (r in rows) r.sub.text = rp(num(r.qty) * num(r.price))
        val total = totalOf()
        val bayar = num(etBayar)
        tvTotal.text = "TOTAL: Rp " + rp(total) +
            (if (bayar > 0) "\nKembali: Rp " + rp(bayar - total) else "")
    }

    private fun saveDraft() {
        val a = JSONArray()
        for (r in rows) {
            a.put(
                JSONObject()
                    .put("n", r.name.text.toString())
                    .put("q", r.qty.text.toString())
                    .put("p", r.price.text.toString())
            )
        }
        getSharedPreferences("nota", MODE_PRIVATE).edit()
            .putString("nama", etNama.text.toString())
            .putString("alamat", etAlamat.text.toString())
            .putString("telp", etTelp.text.toString())
            .putString("pelanggan", etPelanggan.text.toString())
            .putString("bayar", etBayar.text.toString())
            .putString("footer", etFooter.text.toString())
            .putString("items", a.toString())
            .putInt("width", spWidth.selectedItemPosition)
            .putString("btAddr", devices.getOrNull(spPrinter.selectedItemPosition)?.address)
            .apply()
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
        val last = getSharedPreferences("nota", MODE_PRIVATE).getString("btAddr", null)
            ?: getSharedPreferences("p", MODE_PRIVATE).getString("btAddr", null)
        val idx = devices.indexOfFirst { it.address == last }
        if (idx >= 0) spPrinter.setSelection(idx)
    }

    private fun lr(l: String, r: String, cols: Int): String {
        val space = cols - r.length
        val left = if (l.length > space - 1) l.take(maxOf(space - 1, 0)) else l
        return left.padEnd(maxOf(space, 0)) + r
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

    private fun clean(s: String) = s
        .replace('\u2019', '\'').replace('\u2018', '\'')
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2013', '-').replace('\u2014', '-')
        .replace("\u2026", "...").replace('\u00A0', ' ')

    private fun buildJob(): ByteArray {
        val cols = if (spWidth.selectedItemPosition == 0) 32 else 48
        val out = ByteArrayOutputStream()
        fun cmd(vararg b: Int) = out.write(ByteArray(b.size) { b[it].toByte() })
        fun w(s: String) = out.write(clean(s).toByteArray(Charsets.ISO_8859_1))
        fun lines(s: String) { for (l in wrapText(s, cols)) w(l + "\n") }
        val dash = "-".repeat(cols) + "\n"

        cmd(0x1B, 0x40)                                  // reset
        cmd(0x1B, 0x61, 1)                               // tengah
        if (etNama.text.isNotBlank()) {
            cmd(0x1B, 0x45, 1)
            lines(etNama.text.toString())
            cmd(0x1B, 0x45, 0)
        }
        if (etAlamat.text.isNotBlank()) lines(etAlamat.text.toString())
        if (etTelp.text.isNotBlank()) lines("Telp: " + etTelp.text.toString())
        cmd(0x1B, 0x61, 0)                               // kiri
        w(dash)
        if (etNo.text.isNotBlank()) w(lr("No", etNo.text.toString(), cols) + "\n")
        if (etTgl.text.isNotBlank()) w(lr("Tanggal", etTgl.text.toString(), cols) + "\n")
        if (etPelanggan.text.isNotBlank()) lines("Kepada: " + etPelanggan.text.toString())
        w(dash)

        for (r in rows) {
            val q = num(r.qty)
            val p = num(r.price)
            val nm = r.name.text.toString().trim()
            if (nm.isEmpty() && q * p == 0L) continue
            lines(if (nm.isEmpty()) "-" else nm)
            w(lr("  " + q + " x " + rp(p), rp(q * p), cols) + "\n")
        }
        w(dash)

        val total = totalOf()
        cmd(0x1B, 0x45, 1)
        w(lr("TOTAL", rp(total), cols) + "\n")
        cmd(0x1B, 0x45, 0)
        val bayar = num(etBayar)
        if (bayar > 0) {
            w(lr("Bayar", rp(bayar), cols) + "\n")
            w(lr("Kembali", rp(bayar - total), cols) + "\n")
        }
        w(dash)

        cmd(0x1B, 0x61, 1)
        if (etFooter.text.isNotBlank()) lines(etFooter.text.toString())
        cmd(0x1B, 0x61, 0)
        w("\n\n\n\n")
        return out.toByteArray()
    }

    @SuppressLint("MissingPermission")
    private fun doPrint() {
        val device = devices.getOrNull(spPrinter.selectedItemPosition)
        if (device == null) { toast("Pair printer di pengaturan Bluetooth dulu"); return }
        if (rows.none { it.name.text.isNotBlank() || num(it.price) > 0 }) {
            toast("Isi minimal satu item")
            return
        }
        saveDraft()
        val data = buildJob()
        Thread {
            var s: BluetoothSocket? = null
            try {
                s = device.createRfcommSocketToServiceRecord(sppUuid)
                s.connect()
                s.outputStream.write(data)
                s.outputStream.flush()
                Thread.sleep(1500)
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
