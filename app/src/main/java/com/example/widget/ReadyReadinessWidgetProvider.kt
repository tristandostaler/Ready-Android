package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.model.ReadyDashboardMetrics
import com.example.notifications.ReadyReminderScheduler
import com.example.ui.ROUTE_COMMS
import com.example.ui.ROUTE_DASHBOARD
import com.example.ui.ROUTE_FIELD_TOOLS
import com.example.ui.ROUTE_SCENARIOS
import java.util.Locale

object ReadyWidgetUpdater {
    private const val PREFS_NAME = "ready_widget_state"
    private const val KEY_HOUSEHOLD = "household"
    private const val KEY_SCORE = "score"
    private const val KEY_WATER_DAYS = "water_days"
    private const val KEY_FOOD_DAYS = "food_days"
    private const val KEY_ALERTS = "alerts"
    private const val KEY_ACTIVE_SCENARIO = "active_scenario"
    private const val KEY_ACTIVE_SCENARIO_ID = "active_scenario_id"

    fun updateFromMetrics(
        context: Context,
        householdName: String,
        metrics: ReadyDashboardMetrics,
        activeScenarioName: String?,
        activeScenarioId: Long?
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_HOUSEHOLD, householdName.ifBlank { "My Household" })
            .putInt(KEY_SCORE, metrics.overallPercent.coerceIn(0, 100))
            .putFloat(KEY_WATER_DAYS, metrics.waterDaysCovered.toFloat())
            .putFloat(KEY_FOOD_DAYS, metrics.foodDaysCovered.toFloat())
            .putInt(KEY_ALERTS, metrics.alerts.count { !it.read })
            .putString(KEY_ACTIVE_SCENARIO, activeScenarioName.orEmpty())
            .putLong(KEY_ACTIVE_SCENARIO_ID, activeScenarioId ?: 0L)
            .apply()

        refreshAllWidgets(context.applicationContext)
    }

    fun refreshAllWidgets(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, ReadyReadinessWidgetProvider::class.java))
        if (ids.isEmpty()) return
        for (id in ids) {
            mgr.updateAppWidget(id, buildRemoteViews(context))
        }
    }

    internal fun buildRemoteViews(context: Context): RemoteViews {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val household = prefs.getString(KEY_HOUSEHOLD, "My Household") ?: "My Household"
        val score = prefs.getInt(KEY_SCORE, 0)
        val waterDays = prefs.getFloat(KEY_WATER_DAYS, 0f)
        val foodDays = prefs.getFloat(KEY_FOOD_DAYS, 0f)
        val alerts = prefs.getInt(KEY_ALERTS, 0)
        val activeScenario = prefs.getString(KEY_ACTIVE_SCENARIO, "").orEmpty()
        val activeScenarioId = prefs.getLong(KEY_ACTIVE_SCENARIO_ID, 0L)

        val views = RemoteViews(context.packageName, R.layout.widget_ready_readiness)
        views.setTextViewText(R.id.widget_household, "READY · ${household.uppercase(Locale.US)}")
        views.setTextViewText(R.id.widget_score, "$score% Ready")
        views.setTextViewText(
            R.id.widget_alerts_badge,
            if (alerts == 0) "All clear" else "$alerts alert${if (alerts == 1) "" else "s"}"
        )
        views.setTextViewText(
            R.id.widget_metrics_line,
            String.format(Locale.US, "Water %.1fd · Food %.1fd · Offline", waterDays, foodDays)
        )

        if (activeScenario.isNotBlank()) {
            views.setViewVisibility(R.id.widget_crisis_banner, View.VISIBLE)
            views.setTextViewText(R.id.widget_crisis_banner, "ACTIVE PLAN: $activeScenario")
            val activeRoute = if (activeScenarioId > 0L) "scenario_detail/$activeScenarioId" else ROUTE_SCENARIOS
            views.setOnClickPendingIntent(R.id.widget_crisis_banner, launchRouteIntent(context, activeRoute, 101))
        } else {
            views.setViewVisibility(R.id.widget_crisis_banner, View.GONE)
        }

        views.setOnClickPendingIntent(R.id.widget_root, launchRouteIntent(context, ROUTE_DASHBOARD, 100))
        views.setOnClickPendingIntent(R.id.widget_btn_contacts, launchRouteIntent(context, ROUTE_COMMS, 102))
        views.setOnClickPendingIntent(R.id.widget_btn_plans, launchRouteIntent(context, ROUTE_SCENARIOS, 103))
        views.setOnClickPendingIntent(R.id.widget_btn_tools, launchRouteIntent(context, ROUTE_FIELD_TOOLS, 104))

        return views
    }

    private fun launchRouteIntent(context: Context, route: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, route)
        }
        return PendingIntent.getActivity(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class ReadyReadinessWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, ReadyWidgetUpdater.buildRemoteViews(context))
        }
    }
}
