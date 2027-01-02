package com.munshi.manpower

import android.content.Intent
import android.net.Uri
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val prefsName = "munshi_manpower_prefs"
    private val keyEntries = "entries_json"
    private val keyContacts = "contacts_json"
    private val keySheetSyncUrl = "sheet_sync_url"
    private val keyPendingSheetOps = "pending_sheet_ops"
    private val autoBackupFileName = "munshi-auto-backup.json"
    private val backupFileName = "munshi-backup.json"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncExecutor = Executors.newSingleThreadExecutor()
    private val sheetQueueLock = Any()

    private lateinit var spTrade: Spinner
    private lateinit var spArea: Spinner
    private lateinit var btnDate: Button
    private lateinit var btnInTime: Button
    private lateinit var btnOutTime: Button
    private lateinit var etForeman: EditText
    private lateinit var etMobile: EditText
    private lateinit var etWorkers: EditText
    private lateinit var tvCount: TextView
    private lateinit var recentEntriesContainer: LinearLayout
    private lateinit var tvWaPreview: TextView

    private lateinit var tabEntry: LinearLayout
    private lateinit var tabWhatsapp: LinearLayout
    private lateinit var tabFiles: LinearLayout
    private lateinit var navEntry: Button
    private lateinit var navWhatsapp: Button
    private lateinit var navFiles: Button
    private lateinit var btnSave: Button
    private var editingIndex = -1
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
    private val openBackupDocument = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                restoreFromUri(uri)
            } else {
                toast("No backup file selected")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        spTrade = findViewById(R.id.spTrade)
        spArea = findViewById(R.id.spArea)
        btnDate = findViewById(R.id.btnDate)
        btnInTime = findViewById(R.id.btnInTime)
        btnOutTime = findViewById(R.id.btnOutTime)
        etForeman = findViewById(R.id.etForeman)
        etMobile = findViewById(R.id.etMobile)
        etWorkers = findViewById(R.id.etWorkers)
        tvCount = findViewById(R.id.tvCount)
        recentEntriesContainer = findViewById(R.id.recentEntriesContainer)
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
        btnSave = findViewById(R.id.btnSave)
        btnSave.setOnClickListener { saveEntry() }
        findViewById<Button>(R.id.btnShareWa).setOnClickListener { shareOnWhatsApp() }
        findViewById<Button>(R.id.btnExportTxt).setOnClickListener {
            exportFile("munshi-report.txt", "text/plain", buildReportText())
        }
        findViewById<Button>(R.id.btnExportCsv).setOnClickListener {
            exportFile("munshi-manpower.csv", "text/csv", buildCsvText())
        }
        findViewById<Button>(R.id.btnExportJson).setOnClickListener {
            writeNamedBackup()
            exportFile("munshi-backup.json", "application/json", buildJsonText())
        }
        findViewById<Button>(R.id.btnRestoreJson).setOnClickListener { showRestoreOptions() }
        findViewById<Button>(R.id.btnSheetSetup).setOnClickListener { showSheetSetupDialog() }
        findViewById<Button>(R.id.btnSyncSheet).setOnClickListener { syncSheetNow() }

        navEntry.setOnClickListener { switchTab(0) }
        navWhatsapp.setOnClickListener { switchTab(1) }
        navFiles.setOnClickListener { switchTab(2) }
        findViewById<Button>(R.id.btnContacts).setOnClickListener { showContactsDialog() }
    }

    private fun loadContactsArray(): JSONArray {
        val raw = getSharedPreferences(prefsName, MODE_PRIVATE).getString(keyContacts, "[]")
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            toast("Could not read saved contacts")
            JSONArray()
        }
    }

    private fun saveContactsArray(contacts: JSONArray) {
        getSharedPreferences(prefsName, MODE_PRIVATE)
            .edit()
            .putString(keyContacts, contacts.toString())
            .apply()
    }

    private fun showContactsDialog() {
        var contactsDialog: AlertDialog? = null
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val contacts = loadContactsArray()
        if (contacts.length() == 0) {
            content.addView(TextView(this).apply {
                text = "No saved contacts. Add one to get started."
                textSize = 14f
                setPadding(0, dp(8), 0, dp(12))
            })
        } else {
            for (index in 0 until contacts.length()) {
                val contact = contacts.optJSONObject(index) ?: continue
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(TextView(this).apply {
                    text = "${contact.optString("name")}\n${contact.optString("number")}"
                    textSize = 14f
                    setPadding(0, dp(4), dp(8), dp(4))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(Button(this).apply {
                    text = "Call"
                    isAllCaps = false
                    setOnClickListener {
                        val dialIntent = Intent(
                            Intent.ACTION_DIAL,
                            Uri.fromParts("tel", contact.optString("number"), null)
                        )
                        startActivity(dialIntent)
                    }
                })
                row.addView(Button(this).apply {
                    text = "X"
                    contentDescription = "Delete ${contact.optString("name")}"
                    setOnClickListener {
                        val updated = loadContactsArray()
                        if (index in 0 until updated.length()) {
                            updated.remove(index)
                            saveContactsArray(updated)
                            contactsDialog?.dismiss()
                            showContactsDialog()
                        }
                    }
                })
                content.addView(row)
            }
        }

        contactsDialog = AlertDialog.Builder(this)
            .setTitle("App Contacts")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("+ Add Contact") { _, _ -> showAddContactDialog() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAddContactDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val nameInput = EditText(this).apply {
            hint = "Contact name"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME
        }
        val numberInput = EditText(this).apply {
            hint = "Phone number"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        form.addView(nameInput)
        form.addView(numberInput)

        AlertDialog.Builder(this)
            .setTitle("Add Contact")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val name = nameInput.text.toString().trim()
                val number = numberInput.text.toString().trim()
                if (name.isEmpty() || number.isEmpty()) {
                    toast("Name and phone number are required")
                } else {
                    val contacts = loadContactsArray()
                    contacts.put(JSONObject().apply {
                        put("name", name)
                        put("number", number)
                    })
                    saveContactsArray(contacts)
                    showContactsDialog()
                }
            }
            .show()
    }

    private fun setupInputs() {
        val trades = listOf("Fitter", "Carpenter", "Begari", "Bharai", "Electrician", "Helper", "Welder")
        spTrade.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, trades)
        val areas = listOf("", "Tower A", "Tower B", "Tower C", "Tower D")
        spArea.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, areas)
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
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            toast("Saved entries could not be read: ${e.message}")
            JSONArray()
        }
    }

    private fun saveEntriesArray(arr: JSONArray): Boolean {
        val cleanEntries = cleanEntriesArray(arr)
        val json = cleanEntries.toString()
        val saved = getSharedPreferences(prefsName, MODE_PRIVATE)
            .edit()
            .putString(keyEntries, json)
            .commit()
        if (!saved) {
            toast("Could not save entries")
            return false
        }
        try {
            File(filesDir, autoBackupFileName).writeText(json)
        } catch (e: Exception) {
            toast("Auto-backup failed: ${e.message}")
        }
        try {
            File(filesDir, "munshi-manpower.csv").writeText(buildCsvText(cleanEntries))
        } catch (e: Exception) {
            toast("CSV backup failed: ${e.message}")
        }
        return true
    }

    private fun showSheetSetupDialog() {
        val urlInput = EditText(this).apply {
            hint = "https://script.google.com/macros/s/.../exec"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(getSharedPreferences(prefsName, MODE_PRIVATE).getString(keySheetSyncUrl, ""))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Sheet Setup / URL")
            .setMessage("Paste your deployed Google Apps Script Web App URL.")
            .setView(urlInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = urlInput.text.toString().trim()
            if (url.isNotEmpty()) {
                val validHttpsUrl = try {
                    URL(url).let { it.protocol == "https" && it.host.isNotBlank() }
                } catch (_: Exception) {
                    false
                }
                if (!validHttpsUrl) {
                    toast("Enter a valid HTTPS Web App URL")
                    return@setOnClickListener
                }
            }
            val saved = getSharedPreferences(prefsName, MODE_PRIVATE)
                .edit()
                .putString(keySheetSyncUrl, url)
                .commit()
            if (saved) {
                dialog.dismiss()
                toast(if (url.isEmpty()) "Sheet sync URL cleared" else "Sheet sync URL saved")
                if (url.isNotEmpty()) {
                    syncExecutor.execute {
                        if ((pendingSheetOps()?.length() ?: 0) > 0) {
                            flushPendingSheetOps(url)
                        }
                    }
                }
            } else {
                toast("Could not save Sheet URL")
            }
        }
    }

    private fun enqueueSheetOperation(operation: JSONObject) {
        val queued = synchronized(sheetQueueLock) {
            val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
            val pending = try {
                JSONArray(prefs.getString(keyPendingSheetOps, "[]"))
            } catch (e: Exception) {
                toast("Pending sync queue is invalid: ${e.message}")
                return
            }
            pending.put(operation)
            prefs.edit().putString(keyPendingSheetOps, pending.toString()).commit()
        }
        if (!queued) {
            toast("Could not queue Sheet sync; local data is saved")
            return
        }
        syncExecutor.execute {
            val url = savedSheetUrl()
            if (url.isNotEmpty()) flushPendingSheetOps(url)
        }
    }

    private fun savedSheetUrl(): String =
        getSharedPreferences(prefsName, MODE_PRIVATE).getString(keySheetSyncUrl, "")?.trim().orEmpty()

    private fun pendingSheetOps(): JSONArray? = synchronized(sheetQueueLock) {
        try {
            JSONArray(
                getSharedPreferences(prefsName, MODE_PRIVATE)
                    .getString(keyPendingSheetOps, "[]")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun flushPendingSheetOps(url: String): Boolean {
        while (true) {
            val operation = synchronized(sheetQueueLock) {
                try {
                    val pending = JSONArray(
                        getSharedPreferences(prefsName, MODE_PRIVATE)
                            .getString(keyPendingSheetOps, "[]")
                    )
                    if (pending.length() == 0) return true
                    pending.getJSONObject(0)
                } catch (e: Exception) {
                    postToast("Pending sync queue is invalid: ${e.message}")
                    return false
                }
            }
            try {
                postSheetOperation(url, operation)
            } catch (e: Exception) {
                postToast("Sheet sync queued for retry: ${e.message}")
                return false
            }
            val removed = synchronized(sheetQueueLock) {
                val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
                try {
                    val pending = JSONArray(prefs.getString(keyPendingSheetOps, "[]"))
                    if (pending.length() == 0) {
                        false
                    } else {
                        pending.remove(0)
                        prefs.edit().putString(keyPendingSheetOps, pending.toString()).commit()
                    }
                } catch (_: Exception) {
                    false
                }
            }
            if (!removed) {
                postToast("Sheet operation sent, but queue could not be updated")
                return false
            }
        }
    }

    private fun postSheetOperation(url: String, operation: JSONObject) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(operation.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..399) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("HTTP $code ${detail.take(200)}")
            }
            if (code in 300..399) {
                val location = connection.getHeaderField("Location").orEmpty()
                val redirectHost = try {
                    URL(location).host
                } catch (_: Exception) {
                    ""
                }
                if (!redirectHost.endsWith("googleusercontent.com")) {
                    throw IllegalStateException("Unexpected HTTP redirect")
                }
            }
            val response = (if (code >= 400) connection.errorStream else connection.inputStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (response.isNotBlank()) {
                val parsed = try {
                    org.json.JSONTokener(response).nextValue()
                } catch (_: Exception) {
                    null
                }
                if (parsed is JSONObject &&
                    (parsed.optBoolean("success", true).not() ||
                        parsed.optString("status").equals("error", ignoreCase = true))
                ) {
                    throw IllegalStateException(parsed.optString("message", "Sheet rejected operation"))
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun syncSheetNow() {
        val url = savedSheetUrl()
        if (url.isEmpty()) {
            showSheetSetupDialog()
            return
        }
        toast("Syncing Sheet...")
        syncExecutor.execute {
            if (!saveEntriesArray(loadEntriesArray())) {
                postToast("Local data backup failed")
                return@execute
            }
            if (!flushPendingSheetOps(url)) {
                postToast("Pending changes remain queued; Sheet pull skipped")
                return@execute
            }
            try {
                val response = getSheetRows(url)
                val rows = parseSheetRows(response)
                if (rows == null) {
                    postToast("Sheet returned invalid rows")
                    return@execute
                }
                if (pendingSheetOps()?.length() != 0) {
                    postToast("New offline changes remain queued; Sheet pull skipped")
                    return@execute
                }
                if (saveEntriesArray(rows)) {
                    mainHandler.post {
                        resetForm()
                        renderEntries()
                        toast("Sheet synced")
                    }
                }
            } catch (e: Exception) {
                postToast("Sheet sync failed: ${e.message}")
            }
        }
    }

    private fun getSheetRows(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("HTTP $code ${detail.take(200)}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseSheetRows(response: String): JSONArray? {
        return try {
            val root = org.json.JSONTokener(response).nextValue()
            val rawRows = when (root) {
                is JSONArray -> root
                is JSONObject -> root.optJSONArray("rows")
                    ?: root.optJSONArray("entries")
                    ?: root.optJSONArray("data")
                    ?: return null
                else -> return null
            }
            val rows = JSONArray()
            if (rawRows.length() == 0) return rows
            val first = rawRows.opt(0)
            if (first is JSONArray) {
                val headers = (0 until first.length()).map {
                    normalizeSheetHeader(first.optString(it))
                }
                for (rowIndex in 1 until rawRows.length()) {
                    val values = rawRows.optJSONArray(rowIndex) ?: return null
                    rows.put(sheetEntryFromValues(headers, values))
                }
            } else {
                for (rowIndex in 0 until rawRows.length()) {
                    val item = rawRows.optJSONObject(rowIndex) ?: return null
                    rows.put(sheetEntryFromObject(item))
                }
            }
            rows
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizeSheetHeader(value: String): String =
        value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun sheetEntryFromObject(source: JSONObject): JSONObject {
        val headers = mutableListOf<String>()
        val values = JSONArray()
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            headers.add(normalizeSheetHeader(key))
            values.put(source.optString(key))
        }
        return sheetEntryFromValues(headers, values)
    }

    private fun sheetEntryFromValues(headers: List<String>, values: JSONArray): JSONObject {
        val normalized = headers.mapIndexed { index, header ->
            header to values.optString(index)
        }.toMap()
        fun value(vararg aliases: String): String =
            aliases.firstNotNullOfOrNull { normalized[it] } ?: ""

        return JSONObject().apply {
            put("date", normalizeDate(value("date")))
            put("foreman", value("foremanname", "foreman"))
            put("mobile", value("mobile"))
            put("trade", value("trade"))
            put("area", value("workareafloor", "area"))
            put("workers", value("workersquantity", "workers").toIntOrNull() ?: 0)
            put("inTime", value("intime"))
            put("outTime", value("outtime"))
        }
    }

    private fun postToast(message: String) {
        mainHandler.post { toast(message) }
    }

    private fun cleanEntriesArray(source: JSONArray): JSONArray {
        val cleaned = JSONArray()
        for (index in 0 until source.length()) {
            val item = source.optJSONObject(index) ?: continue
            cleaned.put(JSONObject().apply {
                put("date", normalizeDate(item.optString("date")))
                put("foreman", item.optString("foreman"))
                put("mobile", item.optString("mobile"))
                put("trade", item.optString("trade"))
                put("area", item.optString("area"))
                put("workers", item.optInt("workers", 0))
                put("inTime", item.optString("inTime"))
                put("outTime", item.optString("outTime"))
            })
        }
        return cleaned
    }

    private fun writeNamedBackup() {
        try {
            File(filesDir, backupFileName).writeText(buildJsonText())
        } catch (e: Exception) {
            toast("Backup file could not be written: ${e.message}")
        }
    }

    private fun showRestoreOptions() {
        AlertDialog.Builder(this)
            .setTitle("Restore Backup")
            .setItems(arrayOf("Choose JSON file", "Restore saved backup")) { _, choice ->
                if (choice == 0) {
                    chooseBackupFile()
                } else {
                    restoreInternalBackup()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseBackupFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/json", "text/plain"))
        }
        openBackupDocument.launch(intent)
    }

    private fun restoreFromUri(uri: Uri) {
        try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Could not read the selected backup")
            val entries = parseBackup(json)
            if (entries != null) {
                applyRestoredEntries(entries)
            } else {
                restoreAutoBackup()
            }
        } catch (e: Exception) {
            toast("Selected backup could not be read: ${e.message}")
            restoreAutoBackup()
        }
    }

    private fun restoreInternalBackup() {
        val namedBackup = File(filesDir, backupFileName)
        if (namedBackup.isFile) {
            try {
                val entries = parseBackup(namedBackup.readText())
                if (entries != null) {
                    applyRestoredEntries(entries)
                    return
                }
            } catch (e: Exception) {
                toast("Saved backup could not be read: ${e.message}")
            }
        }
        restoreAutoBackup()
    }

    private fun restoreAutoBackup() {
        val autoBackup = File(filesDir, autoBackupFileName)
        if (!autoBackup.isFile) {
            toast("No backup file is available")
            return
        }
        try {
            val entries = parseBackup(autoBackup.readText())
            if (entries != null) {
                applyRestoredEntries(entries)
            } else {
                toast("Auto-backup file is invalid")
            }
        } catch (e: Exception) {
            toast("Auto-backup could not be read: ${e.message}")
        }
    }

    private fun parseBackup(json: String): JSONArray? {
        return try {
            val source = JSONArray(json)
            val cleaned = JSONArray()
            for (index in 0 until source.length()) {
                val item = source.optJSONObject(index)
                    ?: throw IllegalArgumentException("Invalid entry at row ${index + 1}")
                cleaned.put(JSONObject().apply {
                    put("date", normalizeDate(item.optString("date")))
                    put("foreman", item.optString("foreman"))
                    put("mobile", item.optString("mobile"))
                    put("trade", item.optString("trade"))
                    put("area", item.optString("area"))
                    put("workers", item.optInt("workers", 0))
                    put("inTime", item.optString("inTime"))
                    put("outTime", item.optString("outTime"))
                })
            }
            cleaned
        } catch (e: Exception) {
            toast("Backup JSON is invalid: ${e.message}")
            null
        }
    }

    private fun applyRestoredEntries(entries: JSONArray) {
        if (!saveEntriesArray(entries)) return
        resetForm()
        renderEntries()
        toast("Backup restored")
    }

    private fun saveEntry() {
        val foreman = etForeman.text.toString().trim()
        if (foreman.isEmpty()) {
            toast("Foreman name zaroori hai")
            return
        }
        val workersStr = etWorkers.text.toString().trim()
        val date = selectedDateIso
        if (date == null) {
            toast("Date select karein")
            return
        }

        val workers = workersStr.toIntOrNull()
        if (workers == null || workers < 0) {
            toast("Workers quantity sahi enter karein")
            return
        }

        val obj = JSONObject().apply {
            put("date", date)
            put("foreman", foreman)
            put("mobile", etMobile.text.toString().trim())
            put("trade", spTrade.selectedItem.toString())
            put("area", spArea.selectedItem?.toString().orEmpty())
            put("workers", workers)
            put("inTime", selectedInTime ?: "")
            put("outTime", selectedOutTime ?: "")
        }
        val arr = loadEntriesArray()
        val wasEditing = editingIndex != -1
        val operation = JSONObject().put("action", "upsert")
        if (!wasEditing) {
            arr.put(obj)
        } else if (editingIndex in 0 until arr.length()) {
            val oldEntry = arr.getJSONObject(editingIndex)
            operation.put("oldEntry", JSONObject(oldEntry.toString()))
            arr.put(editingIndex, obj)
        } else {
            toast("Entry could not be found; save it again")
            resetForm()
            return
        }
        if (!saveEntriesArray(arr)) return

        operation.put("entry", obj)
        enqueueSheetOperation(operation)
        resetForm()
        renderEntries()
        toast(if (wasEditing) "Entry updated" else "Saved offline!")
    }

    private fun resetForm() {
        editingIndex = -1
        etForeman.text.clear()
        etMobile.text.clear()
        etWorkers.text.clear()
        spTrade.setSelection(0)
        spArea.setSelection(0)
        selectedDateIso = isoDate(Calendar.getInstance())
        selectedInTime = null
        selectedOutTime = null
        updateDateButton()
        updateTimeButton(isInTime = true)
        updateTimeButton(isInTime = false)
        btnSave.text = "Save Entry (Offline)"
    }

    private fun editEntry(index: Int) {
        val entries = loadEntriesArray()
        if (index !in 0 until entries.length()) {
            toast("Entry could not be found")
            return
        }
        val entry = entries.optJSONObject(index)
        if (entry == null) {
            toast("Entry data is invalid")
            return
        }
        editingIndex = index
        etForeman.setText(entry.optString("foreman"))
        etMobile.setText(entry.optString("mobile"))
        etWorkers.setText(entry.optInt("workers", 0).toString())
        selectedDateIso = normalizeDate(entry.optString("date")).takeIf {
            it.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
        }
        updateDateButton()
        setSpinnerSelection(spTrade, entry.optString("trade"))
        setSpinnerSelection(spArea, entry.optString("area"))
        selectedInTime = entry.optString("inTime").takeIf { it.isNotBlank() }
        selectedOutTime = entry.optString("outTime").takeIf { it.isNotBlank() }
        updateTimeButton(isInTime = true)
        updateTimeButton(isInTime = false)
        btnSave.text = "Update Entry"
    }

    private fun setSpinnerSelection(spinner: Spinner, value: String) {
        val adapter = spinner.adapter ?: return
        for (index in 0 until adapter.count) {
            if (adapter.getItem(index)?.toString() == value) {
                spinner.setSelection(index)
                return
            }
        }
        spinner.setSelection(0)
    }

    private fun renderEntries() {
        val arr = loadEntriesArray()
        tvCount.text = "${arr.length()} entries"
        recentEntriesContainer.removeAllViews()
        if (arr.length() == 0) {
            val emptyMessage = TextView(this).apply {
                text = "Abhi koi entry nahi hai."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                textSize = 14f
                setPadding(0, dp(8), 0, dp(4))
            }
            recentEntriesContainer.addView(emptyMessage)
        } else {
            for (i in arr.length() - 1 downTo 0) {
                val e = arr.getJSONObject(i)
                recentEntriesContainer.addView(createRecentEntryRow(i, e))
            }
        }
        tvWaPreview.text = buildReportText()
    }

    private fun createRecentEntryRow(index: Int, entry: JSONObject): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val details = buildString {
            append("• ${entry.optString("foreman")} (${entry.optString("trade")})\n")
            append("Date: ${normalizeDate(entry.optString("date"))}")
            append("  |  Workers: ${entry.optInt("workers", 0)}")
            val mobile = entry.optString("mobile")
            if (mobile.isNotEmpty()) append("\nMobile: $mobile")
            val area = entry.optString("area")
            if (area.isNotEmpty()) append("\nArea: $area")
            val inTime = entry.optString("inTime")
            val outTime = entry.optString("outTime")
            if (inTime.isNotEmpty() || outTime.isNotEmpty()) {
                append("\nTime: ${inTime.ifEmpty { "-" }} - ${outTime.ifEmpty { "-" }}")
            }
        }
        val detailsView = TextView(this).apply {
            text = details
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            textSize = 14f
            setPadding(0, dp(4), dp(8), dp(4))
        }
        row.addView(detailsView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val deleteButton = Button(this).apply {
            text = "Delete"
            isAllCaps = false
            setOnClickListener {
                confirmDeleteEntry(index, entry.optString("foreman"))
            }
        }
        val editButton = Button(this).apply {
            text = "Edit"
            isAllCaps = false
            setOnClickListener { editEntry(index) }
        }
        row.addView(editButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(48)
        ))
        row.addView(deleteButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(48)
        ))
        return row
    }

    private fun confirmDeleteEntry(index: Int, foreman: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete entry?")
            .setMessage("Delete the entry for $foreman? This cannot be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                val entries = loadEntriesArray()
                if (index in 0 until entries.length()) {
                    val deletedEntry = JSONObject(entries.getJSONObject(index).toString())
                    entries.remove(index)
                    if (!saveEntriesArray(entries)) return@setPositiveButton
                    if (editingIndex == index) {
                        resetForm()
                    } else if (editingIndex > index) {
                        editingIndex--
                    }
                    enqueueSheetOperation(JSONObject()
                        .put("action", "delete")
                        .put("entry", deletedEntry))
                    renderEntries()
                    toast("Entry deleted")
                } else {
                    toast("Could not find entry to delete")
                }
            }
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun buildReportText(): String {
        val arr = loadEntriesArray()
        val selectedDate = selectedDateIso ?: ""

        val sb = StringBuilder()
        sb.append("*Daily Manpower Report*\n")
        sb.append("Date: ${selectedDate.ifEmpty { "Select date" }}\n\n")

        var grandWorkers = 0
        var matchCount = 0

        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            if (normalizeDate(e.optString("date")) == selectedDate && selectedDate.isNotEmpty()) {
                matchCount++
                val foreman = e.optString("foreman").trim()
                val trade = e.optString("trade").trim()
                val workers = e.optInt("workers", 0)
                val area = e.optString("area").trim()

                grandWorkers += workers

                sb.append("✦ *Foreman:* $foreman\n")
                if (trade.isNotEmpty()) sb.append("✦ *$trade:* *$workers*\n")
                if (area.isNotEmpty()) sb.append("✦ Area: $area\n")
                sb.append("\n")
            }
        }

        if (matchCount == 0) {
            sb.append("Koi entry nahi mili.\n\n")
        }

        sb.append("✦ *Grand Total: $grandWorkers*")
        return sb.toString().trim()
    }

    private fun buildCsvText(arr: JSONArray = loadEntriesArray()): String {
        val sb = StringBuilder(
            "Date,Foreman Name,Mobile,Trade,Work Area / Floor,Workers / Quantity,In Time,Out Time\n"
        )
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val w = e.optInt("workers", 0)
            val values = listOf(
                e.optString("date"), e.optString("foreman"), e.optString("mobile"),
                e.optString("trade"), e.optString("area"), w.toString(),
                e.optString("inTime"), e.optString("outTime")
            )
            sb.append(values.joinToString(",") { csvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun csvCell(value: String): String =
        "\"${value.replace("\"", "\"\"")}\""

    private fun buildJsonText(): String {
        return cleanEntriesArray(loadEntriesArray()).toString(2)
    }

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

    private fun toast(msg: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        } else {
            mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
        }
    }
}
