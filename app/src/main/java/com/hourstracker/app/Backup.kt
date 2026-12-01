package com.hourstracker.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Everything the app stores, as one value: global settings, all jobs and all their days. */
data class BackupData(
    val settings: Settings,
    val activeJobId: String,
    val jobs: List<Job>,
    val entries: Map<String, Map<LocalDate, DayEntry>>
) {
    val dayCount: Int
        get() = entries.values.sumOf { it.size }
}

object Backup {
    const val APP_NAME = "HoursTracker"
    const val VERSION = 2
    const val MAX_JOBS = 20
    const val MAX_DAYS_PER_JOB = 20000
    const val MAX_CHARS = 20_000_000
    const val MAX_NAME = 40
    /** Longest note a day can hold. Longer notes are rejected when a file is read. */
    const val MAX_NOTE = 5000

    private val idPattern = Regex("^[A-Za-z0-9_-]{1,40}$")

    fun fileName(date: LocalDate): String = "hours-tracker-backup-$date.json"

    fun toJson(data: BackupData, exported: LocalDate): String {
        val root = JSONObject()
        root.put("app", APP_NAME)
        root.put("version", VERSION)
        root.put("exported", exported.toString())

        val st = data.settings
        val settings = JSONObject()
        settings.put("firstDay", st.firstDay)
        settings.put("showTax", st.showTax)
        settings.put("currency", st.currency)
        settings.put("use12h", st.use12h)
        settings.put("language", st.language)
        settings.put("themeMode", st.themeMode)
        settings.put("lightTheme", st.lightTheme)
        settings.put("darkTheme", st.darkTheme)
        root.put("settings", settings)

        root.put("activeJob", data.activeJobId)
        val jobs = JSONArray()
        data.jobs.forEach { jobs.put(jobToJson(it)) }
        root.put("jobs", jobs)

        val entries = JSONObject()
        data.jobs.forEach { job ->
            entries.put(job.id, entriesToJson(data.entries[job.id] ?: emptyMap()))
        }
        root.put("entries", entries)
        return root.toString()
    }

    /** Parses and checks a backup file. Returns null if it is not a valid backup. */
    fun fromJson(text: String): BackupData? {
        if (text.length > MAX_CHARS) return null
        return try {
            parse(JSONObject(text))
        } catch (e: Exception) {
            null
        }
    }

    private fun parse(root: JSONObject): BackupData? {
        if (root.optString("app", "") != APP_NAME) return null
        val version = root.optInt("version", -1)
        if (version < 1 || version > VERSION) return null

        // ---- jobs
        val jobsArr = root.getJSONArray("jobs")
        if (jobsArr.length() < 1 || jobsArr.length() > MAX_JOBS) return null
        val jobs = ArrayList<Job>()
        val ids = HashSet<String>()
        for (i in 0 until jobsArr.length()) {
            val o = jobsArr.getJSONObject(i)
            val id = o.getString("id")
            if (!idPattern.matches(id) || !ids.add(id)) return null
            val name = o.getString("name").trim()
            if (name.isEmpty() || name.length > MAX_NAME) return null
            val rate = o.getDouble("rate")
            val wm = o.getDouble("wm")
            val tax = o.getDouble("tax")
            if (!rate.isFinite() || rate < 0.0 || rate > 1_000_000.0) return null
            if (!wm.isFinite() || !(wm > 0.0 && wm <= 10.0)) return null
            if (!tax.isFinite() || tax < 0.0 || tax > 100.0) return null
            jobs.add(Job(id, name, rate, wm, tax))
        }

        // ---- global settings
        val so = root.getJSONObject("settings")
        val firstDay = so.getInt("firstDay")
        val currency = so.getString("currency")
        val language = so.getString("language")
        val themeMode = so.getInt("themeMode")
        val lightTheme = so.getInt("lightTheme")
        val darkTheme = so.getInt("darkTheme")
        if (firstDay !in 0..1) return null
        if (currency.isEmpty() || currency.length > 8) return null
        if (language != "en" && language != "uk") return null
        if (themeMode !in 0..2 || lightTheme !in 0..1 || darkTheme !in 0..1) return null
        val settings = Settings(
            firstDay = firstDay,
            showTax = so.getBoolean("showTax"),
            currency = currency,
            use12h = so.getBoolean("use12h"),
            language = language,
            themeMode = themeMode,
            lightTheme = lightTheme,
            darkTheme = darkTheme
        )

        // ---- entries
        val entries = HashMap<String, Map<LocalDate, DayEntry>>()
        val eo = root.optJSONObject("entries")
        if (eo != null) {
            for (jobId in eo.keys()) {
                if (jobId !in ids) return null
                val block = eo.getJSONObject(jobId)
                if (block.length() > MAX_DAYS_PER_JOB) return null
                val map = HashMap<LocalDate, DayEntry>()
                for (key in block.keys()) {
                    val date = LocalDate.parse(key)
                    val entry = entryFromJson(date, block.getJSONObject(key)) ?: return null
                    if (!entry.isEmpty) map[date] = entry
                }
                entries[jobId] = map
            }
        }
        for (job in jobs) {
            if (!entries.containsKey(job.id)) entries[job.id] = emptyMap()
        }

        val active = root.optString("activeJob", "").takeIf { it in ids } ?: jobs.first().id
        return BackupData(settings, active, jobs, entries)
    }

    /**
     * Merge: days from the file are added to the jobs here; if a date exists on both sides the
     * file wins. A job that already exists keeps its local name, rate and tax; a job that is new
     * is added as it is in the file. Global settings and the active job are not touched.
     */
    /** How many jobs there would be after a merge: the local ones plus the new ones from the file. */
    fun mergedJobCount(localJobs: List<Job>, data: BackupData): Int =
        localJobs.size + data.jobs.count { job -> localJobs.none { it.id == job.id } }

    fun merge(
        localJobs: List<Job>,
        localEntries: Map<String, Map<LocalDate, DayEntry>>,
        data: BackupData
    ): Pair<List<Job>, Map<String, Map<LocalDate, DayEntry>>> {
        val jobs = ArrayList(localJobs)
        val entries = HashMap<String, Map<LocalDate, DayEntry>>(localEntries)
        for (job in data.jobs) {
            if (jobs.none { it.id == job.id }) {
                jobs.add(job)
            }
            val merged = HashMap<LocalDate, DayEntry>(entries[job.id] ?: emptyMap())
            merged.putAll(data.entries[job.id] ?: emptyMap())
            entries[job.id] = merged
        }
        return Pair(jobs, entries)
    }
}
