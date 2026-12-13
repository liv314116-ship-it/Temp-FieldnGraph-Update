package io.hammerhead.karooexttemplate

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

object PrefsManager {
    private const val PREFS_NAME = "karoo_temp_prefs"

    fun getOffset(ctx: Context): Float =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat("offset", 0.0f)

    fun setOffset(ctx: Context, value: Float) =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putFloat("offset", value).apply()

    fun isColorEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("color_enabled", true)

    fun setColorEnabled(ctx: Context, enabled: Boolean) =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("color_enabled", enabled).apply()

    fun getLowThreshold(ctx: Context): Float =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat("low_thresh", 10.0f)

    fun setLowThreshold(ctx: Context, value: Float) =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putFloat("low_thresh", value).apply()

        fun getHighThreshold(ctx: Context): Float =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat("high_thresh", 25.0f)

    fun setHighThreshold(ctx: Context, value: Float) =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putFloat("high_thresh", value).apply()

    val tempHistory = CopyOnWriteArrayList<Float>()
    private val smoothingBuffer = ArrayDeque<Float>(10)

    fun addReading(rawTemp: Float, offset: Float): Float {
        val corrected = rawTemp + offset
        if (smoothingBuffer.size >= 10) smoothingBuffer.removeFirst()
        smoothingBuffer.addLast(corrected)
        val smoothed = smoothingBuffer.average().toFloat()

        if (tempHistory.isEmpty() || abs(tempHistory.last() - smoothed) >= 0.1f || tempHistory.size < 300) {
            tempHistory.add(smoothed)
            if (tempHistory.size > 360) tempHistory.removeAt(0)
        }
        return smoothed
    }
}

