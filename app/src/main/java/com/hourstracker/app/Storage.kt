package com.hourstracker.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

// ---------- JSON helpers shared by Storage and Backup ----------

/** One day as JSON. Empty fields are left out; the day type is written only when it is not Work. */
fun entryToJson(entry: DayEntry): JSONObject {
    val o = JSONObject()
    entry.startMin?.let { o.put("s", it) }
    entry.endMin?.let { o.put("e", it) }
    o.put("b", entry.breakMin)
    o.put("sub", entry.subtractBreak)
    o.put("n", entry.note)
    entry.rateMultiplier?.let { o.put("m", it) }
    if (entry.type != DayType.Work) o.put("t", entry.type.key)
    return o
}

private fun validMinute(v: Int): Boolean = v in 0..1439

/** Reads one day. Returns null when anything in it is out of range or has the wrong type. */
fun entryFromJson(date: LocalDate, o: JSONObject): DayEntry? {
    return try {
        val start = if (o.has("s")) o.getInt("s") else null
        val end = if (o.has("e")) o.getInt("e") else null
        val brk = o.optInt("b", 0)
        val mult = if (o.has("m")) o.getDouble("m") else null
        val type = if (o.has("t")) DayType.fromKey(o.getString("t")) ?: return null else DayType.Work
        if (start != null && !validMinute(start)) return null
        if (end != null && !validMinute(end)) return null
        if (brk < 0 || brk > 1440) return null
        if (mult != null && !(mult > 0.0 && mult <= 10.0)) return null
        val note = o.optString("n", "")
        if (note.length > Backup.MAX_NOTE) return null
        DayEntry(
            date = date,
            startMin = start,
            endMin = end,
            breakMin = brk,
            subtractBreak = o.optBoolean("sub", true),
            note = note,
            rateMultiplier = mult,
            type = type
        )
    } catch (e: Exception) {
        null
    }
}

fun entriesToJson(entries: Map<LocalDate, DayEntry>): JSONObject {
    val root = JSONObject()
    for ((date, entry) in entries) {
        if (entry.isEmpty) continue
        root.put(date.toString(), entryToJson(entry))
    }
    return root
}

fun jobToJson(job: Job): JSONObject {
    val o = JSONObject()
    o.put("id", job.id)
    o.put("name", job.name)
    o.put("rate", job.hourlyRate)
    o.put("wm", job.weekendMultiplier)
    o.put("tax", job.taxRate)
    return o
}

/** Saves settings, jobs and day entries on the device (SharedPreferences, JSON). */
class Storage(context: Context) {
    private val prefs = context.getSharedPreferences("hours_tracker", Context.MODE_PRIVATE)

    // ---- global settings (everything except the per-job pay values)

    fun loadSettings(): Settings = Settings(
        firstDay = prefs.getInt("first_day", 0).let { if (it == 1) 1 else 0 },
        showTax = prefs.getBoolean("show_tax", true),
        currency = prefs.getString("currency", null) ?: "£",
        use12h = prefs.getBoolean("use12h", false),
        language = prefs.getString("lang", null) ?: "en",
        themeMode = prefs.getInt("theme_mode", 0),
        lightTheme = prefs.getInt("theme_light", 0),
        darkTheme = prefs.getInt("theme_dark", 0)
    )

    fun saveSettings(settings: Settings) {
        prefs.edit()
            .putInt("first_day", settings.firstDay)
            .putBoolean("show_tax", settings.showTax)
            .putString("currency", settings.currency)
            .putBoolean("use12h", settings.use12h)
            .putString("lang", settings.language)
            .putInt("theme_mode", settings.themeMode)
            .putInt("theme_light", settings.lightTheme)
            .putInt("theme_dark", settings.darkTheme)
            .apply()
    }

    // ---- jobs

    /**
     * The saved jobs. The first time after an update from an older version there are none:
     * a job "main" is created from the old single rate / weekend factor / tax, and the old
     * entries are copied to it. The old keys are left in place and are never read again.
     */
    fun loadJobs(): List<Job> {
        val raw = prefs.getString("jobs", null)
        if (raw != null) {
            val parsed = parseJobs(raw)
            if (parsed.isNotEmpty()) return parsed
            return listOf(defaultJob())
        }
        val legacyJob = Job(
            id = MAIN_JOB_ID,
            name = defaultJobName(),
            hourlyRate = prefs.getString("rate", null)?.toDoubleOrNull() ?: 0.0,
            weekendMultiplier = prefs.getString("weekend_mult", null)?.toDoubleOrNull() ?: 1.5,
            taxRate = prefs.getString("tax", null)?.toDoubleOrNull() ?: 0.0
        )
        val legacyEntries = prefs.getString("entries", null) ?: "{}"
        val jobs = JSONArray()
        jobs.put(jobToJson(legacyJob))
        prefs.edit()
            .putString("entries_$MAIN_JOB_ID", legacyEntries)
            .putString("jobs", jobs.toString())
            .putString("active_job", MAIN_JOB_ID)
            .apply()
        return listOf(legacyJob)
    }

    private fun defaultJobName(): String =
        if ((prefs.getString("lang", null) ?: "en") == "uk") "Основна" else "Main"

    private fun defaultJob(): Job = Job(id = MAIN_JOB_ID, name = defaultJobName())

    private fun parseJobs(raw: String): List<Job> {
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<Job>()
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (id.isEmpty() || !seen.add(id)) continue
                result.add(
                    Job(
                        id = id,
                        name = o.optString("name", "").ifBlank { defaultJobName() },
                        hourlyRate = o.optDouble("rate", 0.0),
                        weekendMultiplier = o.optDouble("wm", 1.5),
                        taxRate = o.optDouble("tax", 0.0)
                    )
                )
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveJobs(jobs: List<Job>) {
        val arr = JSONArray()
        jobs.forEach { arr.put(jobToJson(it)) }
        prefs.edit().putString("jobs", arr.toString()).apply()
    }

    fun loadActiveJobId(): String? = prefs.getString("active_job", null)

    fun saveActiveJobId(id: String) {
        prefs.edit().putString("active_job", id).apply()
    }

    // ---- entries (one block per job)

    fun loadEntries(jobId: String): Map<LocalDate, DayEntry> {
        val raw = prefs.getString("entries_$jobId", null) ?: return emptyMap()
        return try {
            val root = JSONObject(raw)
            val result = HashMap<LocalDate, DayEntry>()
            for (key in root.keys()) {
                val date = try {
                    LocalDate.parse(key)
                } catch (e: Exception) {
                    continue
                }
                val entry = entryFromJson(date, root.getJSONObject(key)) ?: continue
                result[date] = entry
            }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveEntries(jobId: String, entries: Map<LocalDate, DayEntry>) {
        prefs.edit().putString("entries_$jobId", entriesToJson(entries).toString()).apply()
    }

    fun deleteEntries(jobId: String) {
        prefs.edit().remove("entries_$jobId").apply()
    }

    /** Writes everything in one go (used when a backup is restored). */
    fun saveAll(
        settings: Settings,
        jobs: List<Job>,
        activeJobId: String,
        entries: Map<String, Map<LocalDate, DayEntry>>
    ) {
        val editor = prefs.edit()
        // remove blocks of jobs that no longer exist
        for (key in prefs.all.keys.toList()) {
            if (key.startsWith("entries_")) {
                val id = key.removePrefix("entries_")
                if (jobs.none { it.id == id }) editor.remove(key)
            }
        }
        val arr = JSONArray()
        jobs.forEach { job ->
            arr.put(jobToJson(job))
            editor.putString("entries_${job.id}", entriesToJson(entries[job.id] ?: emptyMap()).toString())
        }
        editor
            .putString("jobs", arr.toString())
            .putString("active_job", activeJobId)
            .putInt("first_day", settings.firstDay)
            .putBoolean("show_tax", settings.showTax)
            .putString("currency", settings.currency)
            .putBoolean("use12h", settings.use12h)
            .putString("lang", settings.language)
            .putInt("theme_mode", settings.themeMode)
            .putInt("theme_light", settings.lightTheme)
            .putInt("theme_dark", settings.darkTheme)
            .apply()
    }

    companion object {
        const val MAIN_JOB_ID = "main"
    }
}
