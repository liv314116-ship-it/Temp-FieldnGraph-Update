package io.hammerhead.karooexttemplate

import android.graphics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.*
import kotlinx.coroutines.*
import java.util.Locale

class CustomExtension : KarooExtension("karoo_temp_offset", "1.0") {

    private lateinit var karooSystem: KarooSystemService

    override fun onCreate() {
        super.onCreate()
        karooSystem = KarooSystemService(applicationContext)
        karooSystem.connect()
    }

    override fun onDestroy() {
        karooSystem.disconnect()
        super.onDestroy()
    }

    override fun startFit(emitter: FitEffect) {
        val job = CoroutineScope(Dispatchers.IO).launch {
            karooSystem.streamDataFlow(DataType.Type.TEMPERATURE)
                .collect { state ->
                    if (state is StreamState.Streaming) {
                        val raw = state.dataPoint.singleValue?.toFloat() ?: return@collect
                        val corrected = raw + PrefsManager.getOffset(applicationContext)
                        emitter.onNext(
                            WriteToRecordMesg(
                                FieldValue(
                                    DeveloperField(
                                        fieldDefinitionNumber = 0,
                                        fitBaseTypeId = 136,
                                        fieldName = "Température Corrigée",
                                        units = "°C"
                                    ),
                                    corrected.toDouble()
                                )
                            )
                        )
                    }
                }
        }
        emitter.setCancellable { job.cancel() }
    }

    override fun startView(typeId: String, config: ViewConfig, emitter: ViewEmitter) {
        val job = CoroutineScope(Dispatchers.Main).launch {
            karooSystem.streamDataFlow(DataType.Type.TEMPERATURE)
                .collect { state ->
                    val rawTemp = (state as? StreamState.Streaming)?.dataPoint?.singleValue?.toFloat()
                    val offset = PrefsManager.getOffset(applicationContext)
                    val displayTemp = if (rawTemp != null) PrefsManager.addReading(rawTemp, offset) else null

                    if (typeId == "corrected_temp") {
                        renderNumericView(displayTemp, config, emitter)
                    } else if (typeId == "temp_history_graph") {
                        renderGraphView(displayTemp, config, emitter)
                    }
                }
        }
        emitter.setCancellable { job.cancel() }
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private suspend fun renderNumericView(temp: Float?, config: ViewConfig, emitter: ViewEmitter) {
        val ctx = applicationContext
        val isNight = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

        val colorEnabled = PrefsManager.isColorEnabled(ctx)
        val lowT = PrefsManager.getLowThreshold(ctx)
        val highT = PrefsManager.getHighThreshold(ctx)

        var bgColor = Color.Transparent
        var textColor = if (isNight) Color.White else Color.Black
        val labelColor = if (isNight) Color(0xFFAAAAAA) else Color(0xFF555555)

        if (colorEnabled && temp != null) {
            when {
                temp < lowT -> {
                    if (isNight) textColor = Color(0xFF4FC3F7)
                    else bgColor = Color(0x402196F3)
                }
                temp > highT -> {
                    if (isNight) textColor = Color(0xFFFF6E6E)
                    else bgColor = Color(0x40F44336)
                }
            }
        }

        val formattedValue = if (temp != null) String.format(Locale.US, "%.1f°", temp) else "--.-°"

        val remoteViews = GlanceRemoteViews().compose(ctx, config.viewSize) {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TEMPÉRATURE",
                    style = TextStyle(
                        color = ColorProvider(labelColor),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = formattedValue,
                    style = TextStyle(
                        color = ColorProvider(textColor),
                        fontSize = (config.textSize * 0.95f).sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }.remoteViews

        emitter.updateView(remoteViews)
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private suspend fun renderGraphView(currentTemp: Float?, config: ViewConfig, emitter: ViewEmitter) {
        val ctx = applicationContext
        val isNight = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

        val history = PrefsManager.tempHistory.toList()
        val width = config.viewSize.width.value.toInt().coerceAtLeast(100)
        val height = config.viewSize.height.value.toInt().coerceAtLeast(60)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isNight) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
        }

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isNight) android.graphics.Color.CYAN else android.graphics.Color.BLUE
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }

        if (history.size >= 2) {
            val minT = history.min()
            val maxT = history.max()
            val range = (maxT - minT).coerceAtLeast(0.5f)

            val padTop = 32f
            val padBottom = 28f
            val graphH = height - padTop - padBottom

            val path = Path()
            history.forEachIndexed { index, value ->
                val x = (index.toFloat() / (history.size - 1)) * width
                val y = padTop + graphH - ((value - minT) / range) * graphH
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)

            canvas.drawText(String.format(Locale.US, "Max %.1f°", maxT), 8f, 24f, textPaint)
            canvas.drawText(String.format(Locale.US, "Min %.1f°", minT), 8f, height - 8f, textPaint)
            currentTemp?.let {
                val curStr = String.format(Locale.US, "%.1f°", it)
                val tw = textPaint.measureText(curStr)
                canvas.drawText(curStr, width - tw - 8f, 24f, textPaint)
            }
        } else {
            canvas.drawText("En attente de données...", 12f, height / 2f, textPaint)
        }

        val remoteViews = GlanceRemoteViews().compose(ctx, config.viewSize) {
            Image(
                provider = ImageProvider(bitmap),
                contentDescription = "Graphique température",
                modifier = GlanceModifier.fillMaxSize()
            )
        }.remoteViews

        emitter.updateView(remoteViews)
    }
}

