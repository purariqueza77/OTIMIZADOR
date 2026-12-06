package com.example.otimizador

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Environment
import android.os.Process
import android.os.StatFs
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class RamInfo(val totalMb: Long, val availMb: Long)
data class BatteryInfo(val level: Int, val tempC: Float, val charging: Boolean)
data class StorageInfo(val totalGb: Float, val freeGb: Float)
data class AppUse(val label: String, val minutes: Long)
data class AppItem(val label: String, val pkg: String)
data class SmartResult(val killed: Int, val freedMb: Long, val cacheCleared: Boolean)

object Optimizer {

    fun ram(ctx: Context): RamInfo {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return RamInfo(mi.totalMem / 1_048_576, mi.availMem / 1_048_576)
    }

    fun battery(ctx: Context): BatteryInfo {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryInfo(level * 100 / scale, temp, charging)
    }

    fun storage(): StorageInfo {
        val st = StatFs(Environment.getDataDirectory().path)
        val gb = 1_073_741_824f
        return StorageInfo(st.totalBytes / gb, st.availableBytes / gb)
    }

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun cleanBackground(ctx: Context): Int {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val recent = usm.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY, now - 24 * 60 * 60 * 1000, now
        ) ?: return 0

        val pkgs = recent.map { it.packageName }
            .distinct()
            .filter { it != ctx.packageName && isUserApp(ctx, it) }

        pkgs.forEach { am.killBackgroundProcesses(it) }
        return pkgs.size
    }

    private fun isUserApp(ctx: Context, pkg: String): Boolean = runCatching {
        val flags = ctx.packageManager.getApplicationInfo(pkg, 0).flags
        flags and ApplicationInfo.FLAG_SYSTEM == 0
    }.getOrDefault(false)

    private fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun clearOwnCache(ctx: Context): Boolean = ctx.cacheDir.deleteRecursively()

    /** Nota de 0 a 100 combinando RAM livre, temperatura e armazenamento livre. */
    fun healthScore(ctx: Context): Int {
        val r = ram(ctx)
        val b = battery(ctx)
        val s = storage()
        val ramFree = r.availMb * 100f / r.totalMb
        val ramScore = (ramFree * 2.5f).coerceAtMost(100f)
        val tempScore = (100f - (b.tempC - 35f).coerceAtLeast(0f) * 8f).coerceIn(0f, 100f)
        val stoScore = (s.freeGb * 100f / s.totalGb * 2.5f).coerceAtMost(100f)
        return (ramScore * 0.45f + tempScore * 0.25f + stoScore * 0.30f).toInt()
    }

    /** Apps mais usados nas últimas 24h. */
    fun topApps(ctx: Context): List<AppUse> {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val stats = usm.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY, now - 24 * 60 * 60 * 1000L, now
        ) ?: return emptyList()
        return stats
            .filter {
                it.totalTimeInForeground > 60_000 &&
                    it.packageName != ctx.packageName &&
                    isUserApp(ctx, it.packageName)
            }
            .groupBy { it.packageName }
            .map { (pkg, list) -> pkg to list.sumOf { it.totalTimeInForeground } }
            .sortedByDescending { it.second }
            .take(5)
            .map { (pkg, ms) -> AppUse(label(ctx, pkg), ms / 60_000) }
    }

    /** Apps instalados que podem ser abertos (para o modo Turbo). */
    fun launchableApps(ctx: Context): List<AppItem> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return ctx.packageManager.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != ctx.packageName && isUserApp(ctx, it) }
            .map { AppItem(label(ctx, it), it) }
            .sortedBy { it.label.lowercase() }
    }

    fun launchApp(ctx: Context, pkg: String) {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    /** Otimização completa: encerra apps em segundo plano e limpa cache. */
    fun smartOptimize(ctx: Context): SmartResult {
        val before = ram(ctx).availMb
        val killed = if (hasUsageAccess(ctx)) cleanBackground(ctx) else 0
        val cache = clearOwnCache(ctx)
        val freed = (ram(ctx).availMb - before).coerceAtLeast(0)
        return SmartResult(killed, freed, cache)
    }

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("otimizador", Context.MODE_PRIVATE)

    fun isAuto(ctx: Context): Boolean = prefs(ctx).getBoolean("auto", false)

    fun setAuto(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("auto", on).apply()
        val wm = WorkManager.getInstance(ctx)
        if (on) {
            wm.enqueueUniquePeriodicWork(
                "auto-otimizar",
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<AutoWorker>(2, TimeUnit.HOURS).build()
            )
        } else {
            wm.cancelUniqueWork("auto-otimizar")
        }
    }

    fun lastRun(ctx: Context): String = prefs(ctx).getString("last", "nunca") ?: "nunca"

    fun saveLast(ctx: Context, text: String) {
        val time = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
        prefs(ctx).edit().putString("last", "$time · $text").apply()
    }
}

class AutoWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val r = Optimizer.smartOptimize(applicationContext)
        Optimizer.saveLast(applicationContext, "${r.killed} apps · ${r.freedMb} MB")
        return Result.success()
    }
}
