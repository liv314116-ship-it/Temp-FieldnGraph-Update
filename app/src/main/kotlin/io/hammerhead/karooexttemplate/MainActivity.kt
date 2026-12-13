package io.hammerhead.karooexttemplate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SettingsScreen()
                }
            }
        }
    }

    @Composable
    fun SettingsScreen() {
        var offset by remember { mutableFloatStateOf(PrefsManager.getOffset(this)) }
        var colorEnabled by remember { mutableStateOf(PrefsManager.isColorEnabled(this)) }
        var lowThresh by remember { mutableFloatStateOf(PrefsManager.getLowThreshold(this)) }
        var highThresh by remember { mutableFloatStateOf(PrefsManager.getHighThreshold(this)) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Réglage Température", style = MaterialTheme.typography.titleLarge)

            StepperRow(
                label = "Décalage capteur",
                value = offset,
                step = 0.1f,
                onValueChange = {
                    val rounded = (it * 10).roundToInt() / 10f
                    offset = rounded
                    PrefsManager.setOffset(this@MainActivity, rounded)
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Couleurs selon température")
                Switch(
                    checked = colorEnabled,
                    onCheckedChange = {
                        colorEnabled = it
                        PrefsManager.setColorEnabled(this@MainActivity, it)
                    }
                )
            }

            if (colorEnabled) {
                StepperRow(
                    label = "Seuil Froid (Bleu <)",
                    value = lowThresh,
                    step = 0.5f,
                    onValueChange = {
                        lowThresh = it
                        PrefsManager.setLowThreshold(this@MainActivity, it)
                    }
                )

                StepperRow(
                    label = "Seuil Chaud (Rouge >)",
                    value = highThresh,
                    step = 0.5f,
                    onValueChange = {
                        highThresh = it
                        PrefsManager.setHighThreshold(this@MainActivity, it)
                    }
                )
            }
        }
    }

    @Composable
    fun StepperRow(label: String, value: Float, step: Float, onValueChange: (Float) -> Unit) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(onClick = { onValueChange(value - step) }) { Text("-") }
                Text(
                    text = String.format(Locale.US, "%+.1f °C", value),
                    style = MaterialTheme.typography.headlineSmall
                )
                Button(onClick = { onValueChange(value + step) }) { Text("+") }
            }
        }
    }
}
