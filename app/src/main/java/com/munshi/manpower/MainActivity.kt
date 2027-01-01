package com.munshi.manpower

import android.content.Intent
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private val prefsName = "munshi_manpower_prefs"
    private val keyEntries = "entries_json"

    private lateinit var spTrade: Spinner
    private lateinit var btnDate: Button
    private lateinit var btnInTime: Button
    private lateinit var btnOutTime: Button
    private lateinit var etForeman: EditText
    private lateinit var etMobile: EditText
    private lateinit var etArea: EditText
    private lateinit var etSkilled: EditText
    private lateinit var etUnskilled: EditText
    private lateinit var etWorkers: EditText
    private lateinit var tvCount: TextView
    private lateinit var tvRecentList: TextView
    private lateinit var tvWaPreview: TextView

    private lateinit var tabEntry: LinearLayout
    private lateinit var tabWhatsapp: LinearLayout
    private lateinit var tabFiles: LinearLayout
    private lateinit var navEntry: Button
    private lateinit var navWhatsapp: Button
    private lateinit var navFiles: Button
    private var pendingExportContent = ""
    private var selectedDateIso: String? = isoDate(Calendar.getInstance())
    private var selectedInTime: String? = null
    private var selectedOutTime: String? = null
    private val createDocument = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(pendingExportContent.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Could not open the selected file")
                    toast("File saved successfully")
                } catch (e: Exception) {
                    toast("Export failed: ${e.message}")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        spTrade = findViewById(R.id.spTrade)
        btnDate = findViewById(R.id.btnDate)
        btnInTime = findViewById(R.id.btnInTime)
        btnOutTime = findViewById(R.id.btnOutTime)
        etForeman = findViewById(R.id.etForeman)
        etMobile = findViewById(R.id.etMobile)
        etArea = findViewById(R.id.etArea)
        etSkilled = findViewById(R.id.etSkilled)
        etUnskilled = findViewById(R.id.etUnskilled)
        etWorkers = findViewById(R.id.etWorkers)
        tvCount = findViewById(R.id.tvCount)
        tvRecentList = findViewById(R.id.tvRecentList)
        tvWaPreview = findViewById(R.id.tvWaPreview)

        tabEntry = findViewById(R.id.tabEntry)
        tabWhatsapp = findViewById(R.id.tabWhatsapp)
        tabFiles = findViewById(R.id.tabFiles)
        navEntry = findViewById(R.id.navEntry)
        navWhatsapp = findViewById(R.id.navWhatsapp)
        navFiles = findViewById(R.id.navFiles)

        setupInputs()
        renderEntries()

        btnDate.setOnClickListener { showDatePicker() }
        btnInTime.setOnClickListener { showTimePicker(isInTime = true) }
        btnOutTime.setOnClickListener { showTimePicker(isInTime = false) }
        findViewById<Button>(R.id.btnSave).setOnClickListener { saveEntry() }
        findViewById<Button>(R.id.btnShareWa).setOnClickListener { shareOnWhatsApp() }
        findViewById<Button>(R.id.btnExportTxt).setOnClickListener {
            exportFile("munshi-report.txt", "text/plain", buildReportText())
        }
        findViewById<Button>(R.id.btnExportCsv).setOnClickListener {
            exportFile("munshi-manpower.csv", "text/csv", buildCsvText())
        }
        findViewById<Button>(R.id.btnExportJson).setOnClickListener {
            exportFile("munshi-backup.json", "application/json", loadEntriesArray().toString(2))
        }

        navEntry.setOnClickListener { switchTab(0) }
        navWhatsapp.setOnClickListener { switchTab(1) }
        navFiles.setOnClickListener { switchTab(2) }
    }

    private fun setupInputs() {
        val trades = listOf("Fitter", "Electrician", "Carpenter", "Begari", "Helper", "Mason", "Welder")
        spTrade.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, trades)
        updateDateButton()
        updateTimeButton(isInTime = true)
        updateTimeButton(isInTime = false)
    }

    private fun showDatePicker() {
        val initialDate = selectedDateIso?.let(::parseIsoDate) ?: Calendar.getInstance()
        val dialog = DatePickerDialog(
            this,
            { _, year, month, day ->
                selectedDateIso = isoDate(year, month, day)
                updateDateButton()
                tvWaPreview.text = buildReportText()
            },
            initialDate.get(Calendar.YEAR),
            initialDate.get(Calendar.MONTH),
            initialDate.get(Calendar.DAY_OF_MONTH)
        )
        dialog.setButton(DialogInterface.BUTTON_NEUTRAL, "Clear") { _, _ ->
            selectedDateIso = null
            updateDateButton()
            tvWaPreview.text = buildReportText()
        }
        dialog.setOnShowListener {
            dialog.getButton(DatePickerDialog.BUTTON_POSITIVE).text = "Set"
        }
        dialog.show()
    }

    private fun showTimePicker(isInTime: Boolean) {
        val currentValue = if (isInTime) selectedInTime else selectedOutTime
        val initialTime = parseTime(currentValue)
        val dialog = TimePickerDialog(
            this,
            { _, hour, minute ->
                val value = String.format(Locale.getDefault(), "%02d:%02d", hour, minute)
                if (isInTime) selectedInTime = value else selectedOutTime = value
                updateTimeButton(isInTime)
            },
            initialTime.first,
            initialTime.second,
            false
        )
        dialog.setButton(DialogInterface.BUTTON_NEUTRAL, "Clear") { _, _ ->
            if (isInTime) selectedInTime = null else selectedOutTime = null
            updateTimeButton(isInTime)
        }
        dialog.setOnShowListener {
            dialog.getButton(TimePickerDialog.BUTTON_POSITIVE).text = "Set"
        }
        dialog.show()
    }

    private fun updateDateButton() {
        btnDate.text = selectedDateIso?.let { iso ->
            val date = parseIsoDate(iso)
            SimpleDateFormat("EEE, d MMM / yyyy-MM-dd", Locale.getDefault()).format(date.time)
        } ?: "Select date"
    }

    private fun updateTimeButton(isInTime: Boolean) {
        val value = if (isInTime) selectedInTime else selectedOutTime
        val button = if (isInTime) btnInTime else btnOutTime
        button.text = value?.let(::formatTime) ?: "Select time"
    }

    private fun parseTime(value: String?): Pair<Int, Int> {
        val formats = listOf("HH:mm", "h:mm a")
        val parsed = value?.let { text ->
            formats.firstNotNullOfOrNull { pattern ->
                try {
                    SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(text)
                } catch (_: Exception) {
                    null
                }
            }
        }
        val calendar = Calendar.getInstance()
        if (parsed != null) calendar.time = parsed
        return calendar.get(Calendar.HOUR_OF_DAY) to calendar.get(Calendar.MINUTE)
    }

    private fun formatTime(value: String): String {
        val (hour, minute) = parseTime(value)
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
        }
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(calendar.time)
    }

    private fun isoDate(calendar: Calendar): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(calendar.time)

    private fun isoDate(year: Int, zeroBasedMonth: Int, day: Int): String =
        String.format(Locale.US, "%04d-%02d-%02d", year, zeroBasedMonth + 1, day)

    private fun parseIsoDate(value: String): Calendar {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            isLenient = false
        }.parse(value)
        return Calendar.getInstance().apply { time = parsed ?: Date() }
    }

    private fun normalizeDate(value: String): String {
        if (value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return value
        return try {
            val parsed = SimpleDateFormat("dd/MM/yyyy", Locale.US).apply {
                isLenient = false
            }.parse(value)
            parsed?.let { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it) } ?: value
        } catch (_: Exception) {
            value
        }
    }

    private fun loadEntriesArray(): JSONArray {
        val raw = getSharedPreferences(prefsName, MODE_PRIVATE).getString(keyEntries, "[]")
        return try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
    }

    private fun saveEntriesArray(arr: JSONArray) {
        getSharedPreferences(prefsName, MODE_PRIVATE).edit().putString(keyEntries, arr.toString()).apply()
    }

    private fun saveEntry() {
        val foreman = etForeman.text.toString().trim()
        if (foreman.isEmpty()) {
            toast("Foreman name zaroori hai")
            return
        }
        val skilledStr = etSkilled.text.toString().trim()
        val unskilledStr = etUnskilled.text.toString().trim()
        val workersStr = etWorkers.text.toString().trim()
        val date = selectedDateIso
        if (date == null) {
            toast("Date select karein")
            return
        }

        val hasSplit = skilledStr.isNotEmpty() || unskilledStr.isNotEmpty()
        val skilled = skilledStr.toIntOrNull() ?: 0
        val unskilled = unskilledStr.toIntOrNull() ?: 0
        val totalWorkers = if (hasSplit) skilled + unskilled else (workersStr.toIntOrNull() ?: 0)

        val obj = JSONObject().apply {
            put("date", date)
            put("foreman", foreman)
            put("mobile", etMobile.text.toString().trim())
            put("trade", spTrade.selectedItem.toString())
            put("area", etArea.text.toString().trim())
            put("hasSplit", hasSplit)
            put("skilled", skilled)
            put("unskilled", unskilled)
            put("workers", totalWorkers)
            put("inTime", selectedInTime ?: "")
            put("outTime", selectedOutTime ?: "")
        }
        val arr = loadEntriesArray()
        arr.put(obj)
        saveEntriesArray(arr)

        etForeman.text.clear()
        etMobile.text.clear()
        etArea.text.clear()
        etSkilled.text.clear()
        etUnskilled.text.clear()
        etWorkers.text.clear()

        renderEntries()
        toast("Saved offline!")
    }

    private fun renderEntries() {
        val arr = loadEntriesArray()
        tvCount.text = "${arr.length()} entries"
        if (arr.length() == 0) {
            tvRecentList.text = "Abhi koi entry nahi hai."
        } else {
            val sb = StringBuilder()
            for (i in arr.length() - 1 downTo 0) {
                val e = arr.getJSONObject(i)
                val hasSplit = e.optBoolean("hasSplit", false)
                val s = e.optInt("skilled", 0)
                val u = e.optInt("unskilled", 0)
                val w = e.optInt("workers", s + u)
                sb.append("• ${e.optString("foreman")} (${e.optString("trade")}) - ")
                if (hasSplit && (s > 0 || u > 0)) {
                    sb.append("S:$s U:$u = $w | ${e.optString("date")}\n")
                } else {
                    sb.append("Workers: $w | ${e.optString("date")}\n")
                }
                if (e.optString("area").isNotEmpty()) {
                    sb.append("   Area: ${e.optString("area")}\n")
                }
            }
            tvRecentList.text = sb.toString().trim()
        }
        tvWaPreview.text = buildReportText()
    }

    private fun buildReportText(): String {
        val arr = loadEntriesArray()
        val selectedDate = selectedDateIso ?: ""

        val sb = StringBuilder()
        sb.append("*Daily Manpower Report*\n")
        sb.append("Date: ${selectedDate.ifEmpty { "Select date" }}\n\n")

        var grandSkilled = 0
        var grandUnskilled = 0
        var grandWorkers = 0
        var anySplitUsed = false
        var matchCount = 0

        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            if (normalizeDate(e.optString("date")) == selectedDate && selectedDate.isNotEmpty()) {
                matchCount++
                val foreman = e.optString("foreman").trim()
                val trade = e.optString("trade").trim()
                val hasSplit = e.optBoolean("hasSplit", false)
                val skilled = e.optInt("skilled", 0)
                val unskilled = e.optInt("unskilled", 0)
                val workers = e.optInt("workers", skilled + unskilled)
                val area = e.optString("area").trim()

                grandSkilled += skilled
                grandUnskilled += unskilled
                grandWorkers += workers

                if (trade.isNotEmpty()) sb.append("*$trade*\n")
                if (hasSplit) {
                    anySplitUsed = true
                    sb.append("• $foreman (Skilled: $skilled, Unskilled: $unskilled) = *$workers*\n")
                } else {
                    sb.append("*Foreman* $foreman\n")
                    sb.append("*Workers* $workers\n")
                }

                if (area.isNotEmpty()) sb.append("Area: $area\n")
                sb.append("\n")
            }
        }

        if (matchCount == 0) {
            sb.append("Koi entry nahi mili.\n\n")
        }

        if (anySplitUsed) {
            sb.append("*Grand Total: $grandWorkers* (Skilled: $grandSkilled | Unskilled: $grandUnskilled)")
        } else {
            sb.append("*Grand Total: $grandWorkers Workers*")
        }
        return sb.toString().trim()
    }

    private fun buildCsvText(): String {
        val arr = loadEntriesArray()
        val sb = StringBuilder("Date,Foreman,Mobile,Trade,Area,Skilled,Unskilled,Workers,InTime,OutTime\n")
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val s = e.optInt("skilled", 0)
            val u = e.optInt("unskilled", 0)
            val w = e.optInt("workers", s + u)
            val values = listOf(
                e.optString("date"), e.optString("foreman"), e.optString("mobile"),
                e.optString("trade"), e.optString("area"), s.toString(), u.toString(),
                w.toString(), e.optString("inTime"), e.optString("outTime")
            )
            sb.append(values.joinToString(",") { csvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun csvCell(value: String): String =
        "\"${value.replace("\"", "\"\"")}\""

    private fun shareOnWhatsApp() {
        val report = buildReportText()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, report)
            setPackage("com.whatsapp")
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, report)
            }
            startActivity(Intent.createChooser(fallback, "Share Report"))
        }
    }

    private fun exportFile(fileName: String, mimeType: String, content: String) {
        pendingExportContent = content
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        createDocument.launch(intent)
    }

    private fun switchTab(index: Int) {
        tabEntry.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabWhatsapp.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabFiles.visibility = if (index == 2) View.VISIBLE else View.GONE

        val active = ContextCompat.getColor(this, R.color.primary)
        val muted = ContextCompat.getColor(this, R.color.text_muted)
        navEntry.setTextColor(if (index == 0) active else muted)
        navWhatsapp.setTextColor(if (index == 1) active else muted)
        navFiles.setTextColor(if (index == 2) active else muted)

        if (index == 1) tvWaPreview.text = buildReportText()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
