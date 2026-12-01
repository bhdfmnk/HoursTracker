package com.hourstracker.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

class TrackerViewModel(app: Application) : AndroidViewModel(app) {
    private val storage = Storage(app)

    /** Global settings. The pay fields in it are unused; see [settings]. */
    var globalSettings by mutableStateOf(storage.loadSettings())
        private set

    var jobs by mutableStateOf(storage.loadJobs())
        private set

    var activeJobId by mutableStateOf(
        storage.loadActiveJobId()?.takeIf { id -> jobs.any { it.id == id } } ?: jobs.first().id
    )
        private set

    /** Every job's days, by job id. */
    var allEntries by mutableStateOf(jobs.associate { it.id to storage.loadEntries(it.id) })
        private set

    /** First day of the week that is currently shown. */
    var weekStart by mutableStateOf(weekStartOf(LocalDate.now(), globalSettings.firstDay))
        private set

    // ---- state of the Summary tab (kept here so it survives switching tabs)
    var summaryYearMode by mutableStateOf(false)
    var summaryMonth by mutableStateOf(YearMonth.now())
    /** null = all jobs. */
    var summaryJobId by mutableStateOf<String?>(null)
    var summaryHours by mutableStateOf(false)

    val activeJob: Job
        get() = jobs.firstOrNull { it.id == activeJobId } ?: jobs.first()

    /** The global settings with the active job's rate, weekend factor and tax filled in. */
    val settings: Settings
        get() = globalSettings.withJob(activeJob)

    /** The days of the active job. */
    val entries: Map<LocalDate, DayEntry>
        get() = allEntries[activeJob.id] ?: emptyMap()

    fun shiftWeek(weeks: Long) {
        weekStart = weekStart.plusWeeks(weeks)
    }

    fun goToCurrentWeek() {
        weekStart = weekStartOf(LocalDate.now(), globalSettings.firstDay)
    }

    fun entryFor(date: LocalDate): DayEntry = entries[date] ?: DayEntry(date)

    fun update(date: LocalDate, change: (DayEntry) -> DayEntry) {
        val id = activeJob.id
        val current = allEntries[id] ?: emptyMap()
        val updated = change(current[date] ?: DayEntry(date))
        val next = if (updated.isEmpty) current - date else current + (date to updated)
        allEntries = allEntries + (id to next)
        storage.saveEntries(id, next)
    }

    /**
     * Screens read and write the active job's rate / weekend factor / tax through [settings];
     * those three go to the job, everything else to the global settings.
     */
    fun updateSettings(change: (Settings) -> Settings) {
        val old = settings
        val new = change(old).let { it.copy(firstDay = if (it.firstDay == 1) 1 else 0) }

        if (new.hourlyRate != old.hourlyRate ||
            new.weekendMultiplier != old.weekendMultiplier ||
            new.taxRate != old.taxRate
        ) {
            replaceJob(
                activeJob.copy(
                    hourlyRate = new.hourlyRate,
                    weekendMultiplier = new.weekendMultiplier,
                    taxRate = new.taxRate
                )
            )
        }

        val oldFirstDay = globalSettings.firstDay
        globalSettings = new.copy(hourlyRate = 0.0, weekendMultiplier = 1.5, taxRate = 0.0)
        storage.saveSettings(globalSettings)

        if (new.firstDay != oldFirstDay) {
            // keep showing the same week: the one with today if it is on screen, else its middle day
            val today = LocalDate.now()
            val oldWeekHasToday = !today.isBefore(weekStart) && !today.isAfter(weekStart.plusDays(6))
            val pivot = if (oldWeekHasToday) today else weekStart.plusDays(3)
            weekStart = weekStartOf(pivot, new.firstDay)
        }
    }

    // ---------- jobs ----------

    private fun replaceJob(job: Job) {
        jobs = jobs.map { if (it.id == job.id) job else it }
        storage.saveJobs(jobs)
    }

    fun selectJob(id: String) {
        if (jobs.none { it.id == id } || id == activeJobId) return
        activeJobId = id
        storage.saveActiveJobId(id)
    }

    /** Adds a job that starts with the current job's weekend factor and tax and a rate of 0. */
    fun addJob(name: String): Boolean {
        if (jobs.size >= Backup.MAX_JOBS) return false
        val clean = name.trim().take(Backup.MAX_NAME)
        val base = activeJob
        val job = Job(
            id = newJobId(),
            name = clean,
            hourlyRate = 0.0,
            weekendMultiplier = base.weekendMultiplier,
            taxRate = base.taxRate
        )
        jobs = jobs + job
        allEntries = allEntries + (job.id to emptyMap<LocalDate, DayEntry>())
        storage.saveJobs(jobs)
        storage.saveEntries(job.id, emptyMap<LocalDate, DayEntry>())
        selectJob(job.id)
        return true
    }

    private fun newJobId(): String {
        while (true) {
            val id = UUID.randomUUID().toString().replace("-", "").take(8)
            if (jobs.none { it.id == id }) return id
        }
    }

    fun renameJob(id: String, name: String) {
        val clean = name.trim().take(Backup.MAX_NAME)
        if (clean.isEmpty()) return
        val job = jobs.firstOrNull { it.id == id } ?: return
        replaceJob(job.copy(name = clean))
    }

    /** The last remaining job cannot be deleted. */
    fun deleteJob(id: String): Boolean {
        if (jobs.size <= 1 || jobs.none { it.id == id }) return false
        jobs = jobs.filter { it.id != id }
        allEntries = allEntries - id
        storage.saveJobs(jobs)
        storage.deleteEntries(id)
        if (activeJobId == id) {
            activeJobId = jobs.first().id
            storage.saveActiveJobId(activeJobId)
        }
        return true
    }

    // ---------- backup ----------

    fun buildBackup(): BackupData = BackupData(
        settings = globalSettings,
        activeJobId = activeJob.id,
        jobs = jobs,
        entries = allEntries
    )

    /** replace = true: everything here is replaced by the file. false: merge (see Backup.merge). */
    fun importBackup(data: BackupData, replace: Boolean) {
        if (replace) {
            globalSettings = data.settings
            jobs = data.jobs
            allEntries = data.entries
            activeJobId = data.activeJobId
            storage.saveAll(globalSettings, jobs, activeJobId, allEntries)
            weekStart = weekStartOf(LocalDate.now(), globalSettings.firstDay)
        } else {
            val (mergedJobs, mergedEntries) = Backup.merge(jobs, allEntries, data)
            jobs = mergedJobs
            allEntries = mergedEntries
            storage.saveAll(globalSettings, jobs, activeJobId, allEntries)
        }
    }
}
