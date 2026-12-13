package io.hammerhead.karooexttemplate

import androidx.glance.layout.ContentScale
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

    private var cachedBitmap: Bitmap? = null
    private var cachedCanvas: Canvas? = null
    private var lastRenderKey: String? = null
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val glance = GlanceRemoteViews()
        lastRenderKey = null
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

        var bgColor = android.graphics.Color.TRANSPARENT
        var textColor = if (isNight) android.graphics.Color.WHITE else android.graphics.Color.BLACK

        if (colorEnabled && temp != null) {
            when {
                temp < lowT -> {
                    if (isNight) textColor = android.graphics.Color.parseColor("#4FC3F7")
                    else bgColor = android.graphics.Color.parseColor("#402196F3")
                }
                temp > highT -> {
                    if (isNight) textColor = android.graphics.Color.parseColor("#FF6E6E")
                    else bgColor = android.graphics.Color.parseColor("#40F44336")
                }
            }
        }

        val width = (config.viewSize.first * 2).coerceAtLeast(240)
        val height = (config.viewSize.second * 2).coerceAtLeast(80)
        val formattedValue = if (temp != null) String.format(Locale.US, "%.1f°", temp) else "--.-°"

        val renderKey = "$formattedValue|$bgColor|$textColor|$width|$height"
        if (renderKey == lastRenderKey) return
        lastRenderKey = renderKey

        val bitmap = cachedBitmap?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                cachedBitmap = it
                cachedCanvas = Canvas(it)
            }
        val canvas = cachedCanvas ?: Canvas(bitmap).also { cachedCanvas = it }
        bitmap.eraseColor(android.graphics.Color.TRANSPARENT)

        if (bgColor != android.graphics.Color.TRANSPARENT) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgColor
                style = Paint.Style.FILL
            }
            val verticalMargin = height * 0.08f
            val cornerRadius = height * 0.12f
            canvas.drawRoundRect(
                0f,
                verticalMargin,
                width.toFloat(),
                height - verticalMargin,
                cornerRadius,
                cornerRadius,
                bgPaint
            )
        }

        textPaint.color = textColor
        textPaint.letterSpacing = -0.04f
        textPaint.textSize = height * 0.80f

        val maxTextWidth = width * 0.96f
        val measured = textPaint.measureText(formattedValue)
        if (measured > maxTextWidth && measured > 0f) {
            textPaint.textSize *= (maxTextWidth / measured)
        }

        val fm = textPaint.fontMetrics
        val centerY = (height / 2f) - ((fm.ascent + fm.descent) / 2f)
        canvas.drawText(formattedValue, width / 2f, centerY, textPaint)

        val result = glance.compose(ctx, DpSize.Unspecified) {
            Image(
                provider = ImageProvider(bitmap),
                contentDescription = formattedValue,
                contentScale = ContentScale.FillBounds,
                modifier = GlanceModifier.fillMaxSize()
            )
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
