package io.hammerhead.karooexttemplate

import android.content.Context
import android.graphics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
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
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale

class CustomExtension : KarooExtension("karoo_temp_offset", "1.0") {

    private val karooSystem by lazy { KarooSystemService(applicationContext) }

    override val types: List<DataTypeImpl> by lazy {
        listOf(
            CorrectedTempDataType(karooSystem, extension),
            TempGraphDataType(karooSystem, extension)
        )
    }

    override fun onCreate() {
        super.onCreate()
        karooSystem.connect()
    }

    override fun onDestroy() {
        karooSystem.disconnect()
        super.onDestroy()
    }

    override fun startFit(emitter: Emitter<FitEffect>) {
        val job = CoroutineScope(Dispatchers.IO).launch {
            karooSystem.tempFlow().collect { raw ->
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
        emitter.setCancellable { job.cancel() }
    }
}

fun KarooSystemService.tempFlow(): Flow<Float> = callbackFlow {
    var consumerId: String? = null
    val waitJob = launch {
        while (!connected) {
            delay(250)
        }
        consumerId = addConsumer(
            OnStreamState.StartStreaming(DataType.Type.TEMPERATURE)
        ) { event: OnStreamState ->
            val streaming = event.state as? StreamState.Streaming ?: return@addConsumer
            val dp = streaming.dataPoint
            val raw = (dp.singleValue ?: dp.values[DataType.Field.SINGLE] ?: dp.values.values.firstOrNull())
                ?.toFloat()
            if (raw != null && !raw.isNaN()) {
                trySend(raw)
            }
        }
    }
    awaitClose {
        waitJob.cancel()
        consumerId?.let { removeConsumer(it) }
    }
}

class CorrectedTempDataType(
    private val karooSystem: KarooSystemService,
    extension: String
) : DataTypeImpl(extension, "corrected_temp") {

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val glance = GlanceRemoteViews()
        val job = CoroutineScope(Dispatchers.Main).launch {
            renderView(context, PrefsManager.tempHistory.lastOrNull(), config, glance, emitter)
            karooSystem.tempFlow().collect { rawTemp ->
                val offset = PrefsManager.getOffset(context)
                val displayTemp = PrefsManager.addReading(rawTemp, offset)
                renderView(context, displayTemp, config, glance, emitter)
            }
        }
        emitter.setCancellable { job.cancel() }
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private suspend fun renderView(
        ctx: Context,
        temp: Float?,
        config: ViewConfig,
        glance: GlanceRemoteViews,
        emitter: ViewEmitter
    ) {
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
        val valueFontSize = if (config.viewSize.second < 110) 20.sp else 26.sp

        val result = glance.compose(ctx, DpSize.Unspecified) {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TEMP.",
                    modifier = GlanceModifier.fillMaxWidth(),
                    style = TextStyle(
                        color = ColorProvider(labelColor),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                )
                Text(
                    text = formattedValue,
                    modifier = GlanceModifier.fillMaxWidth(),
                    style = TextStyle(
                        color = ColorProvider(textColor),
                        fontSize = valueFontSize,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                )
            }
        }
        emitter.updateView(result.remoteViews)
    }
}

class TempGraphDataType(
    private val karooSystem: KarooSystemService,
    extension: String
) : DataTypeImpl(extension, "temp_history_graph") {

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val glance = GlanceRemoteViews()
        val job = CoroutineScope(Dispatchers.Main).launch {
            renderGraph(context, PrefsManager.tempHistory.lastOrNull(), config, glance, emitter)
            karooSystem.tempFlow().collect { rawTemp ->
                val offset = PrefsManager.getOffset(context)
                val displayTemp = PrefsManager.addReading(rawTemp, offset)
                renderGraph(context, displayTemp, config, glance, emitter)
            }
        }
        emitter.setCancellable { job.cancel() }
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private suspend fun renderGraph(
        ctx: Context,
        currentTemp: Float?,
        config: ViewConfig,
        glance: GlanceRemoteViews,
        emitter: ViewEmitter
    ) {
        val isNight = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

        val history = PrefsManager.tempHistory.toList()
        val width = config.viewSize.first.coerceAtLeast(100)
        val height = config.viewSize.second.coerceAtLeast(60)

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
val result = glance.compose(ctx, DpSize.Unspecified) {
Image(
provider = ImageProvider(bitmap),
contentDescription = "Graphique température",
modifier = GlanceModifier.fillMaxSize()
)
}
emitter.updateView(result.remoteViews)
}
}
