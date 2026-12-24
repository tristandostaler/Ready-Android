package com.example.data.repository

import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyTask

/**
 * When a generator is due for a test run. Ported from the Hub's `shared/generatorruns.mjs`: change both, and keep both
 * test files the same.
 */
data class GeneratorRuns(
    /** Days between runs; 0 or less = no reminders. */
    val every: Int,
    /** The recurring task whose interval is followed, or null when the generator has its own or none was found. */
    val task: ReadyTask?,
    val last: String?,
    /** Null when there is no reminder. */
    val due: String?,
    val isDue: Boolean,
    val late: Boolean
) {
    /** "Test every 365 days (from your task) · next 2027-10-01" */
    val text: String
        get() = if (every <= 0) "No test-run reminders" else
            "Test every $every days" + (if (task != null) " (from your task)" else "") +
                due?.let { " · ${if (isDue) "due" else "next"} $it" }.orEmpty()

    companion object {
        const val DEFAULT_RUN_DAYS = 30
        private val GENERATOR = Regex("generator|g[ée]n[ée]ratrice|generador", RegexOption.IGNORE_CASE)
        private val TEST_RUN = Regex("(^|[^\\p{L}])(test|run|exercis|start|essai|essay|d[ée]marr|tourner|prob|prueb|arranc)", RegexOption.IGNORE_CASE)

        private fun addDays(iso: String, days: Int): String {
            val c = java.util.Calendar.getInstance()
            c.timeInMillis = ReadyDateUtil.isoDateToMillis(iso) ?: return iso
            c.add(java.util.Calendar.DAY_OF_YEAR, days)
            return ReadyDateUtil.millisToIsoDate(c.timeInMillis)
        }

        private fun date(iso: String?): String? = iso?.trim()?.take(10)?.takeIf { ReadyDateUtil.isoDateToMillis(it) != null }
        private fun latest(vararg dates: String?): String? = dates.filterNotNull().maxOrNull()

        /** The recurring task that is this generator's test run ("Run generator under load"), or null. One that names it wins. */
        fun runTask(g: ReadyGenerator, tasks: List<ReadyTask>): ReadyTask? {
            val name = g.name.trim().lowercase()
            fun named(t: ReadyTask) = name.length > 2 && t.title.lowercase().contains(name)
            return tasks
                .filter { !it.done && (it.intervalDays ?: 0) > 0 && TEST_RUN.containsMatchIn(it.title) && (GENERATOR.containsMatchIn(it.title) || named(it)) }
                .sortedWith(compareBy<ReadyTask>({ !named(it) }, { it.intervalDays }, { it.id }))
                .firstOrNull()
        }

        fun of(g: ReadyGenerator, tasks: List<ReadyTask>, today: String = ReadyDateUtil.todayIso()): GeneratorRuns {
            val found = runTask(g, tasks)
            val task = if (g.runEveryDays == null) found else null
            val every = g.runEveryDays ?: task?.intervalDays ?: DEFAULT_RUN_DAYS
            // Ticking off the task is a run too.
            val last = latest(date(g.lastRun), date(found?.lastDone))
            var due: String? = null
            if (every > 0) {
                due = latest(last?.let { addDays(it, every) }, date(task?.dueDate))
                // Never run: new generators get two weeks before the first reminder.
                val created = date(g.createdAt)
                if (due == null && created != null && created < addDays(today, -14)) due = created
            }
            val isDue = due != null && due <= today
            return GeneratorRuns(every, task, last, due, isDue, isDue && last != null && due!! <= addDays(today, -minOf(every, 30)))
        }
    }
}
