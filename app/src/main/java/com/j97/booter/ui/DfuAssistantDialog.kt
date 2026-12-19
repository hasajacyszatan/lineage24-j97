package com.j97.booter.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.j97.booter.model.BootState
import com.j97.booter.model.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Guided DFU assistant shown while the state machine is in WAIT_DFU or
 * ENTER_DFU and no DFU device has been detected yet. It cannot be dismissed
 * manually; it disappears as soon as devices --json reports DFU.
 */
@Composable
fun DfuAssistantDialog(ui: UiState) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val vibrator = remember {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
    var step by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(10) }

    LaunchedEffect(Unit) {
        var current = 0
        while (isActive) {
            step = current
            vibrateStep(vibrator, current)
            countdown = 10
            for (remaining in 10 downTo 1) {
                countdown = remaining
                delay(1000)
            }
            current = 1 - current
        }
    }

    val enteringDfu = ui.bootState == BootState.ENTER_DFU
    val title = if (enteringDfu) "Przechodzenie do DFU" else "Wejdź w tryb DFU"
    val subtitle = when {
        enteringDfu -> "Wykryto Recovery (${ui.detectedDevice?.location ?: "USB"}) — " +
            "wykonaj sekwencję przycisków na iPadzie."
        else -> "Podłącz iPada kablem OTG do telefonu i wykonaj sekwencję przycisków."
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 24.dp),
            shape = RoundedCornerShape(32.dp),
            color = cs.surfaceContainerHigh,
            contentColor = cs.onSurface,
            tonalElevation = 6.dp,
            shadowElevation = 18.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Phone,
                                contentDescription = null,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }

                if (enteringDfu) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer
                    ) {
                        Text(
                            "Urządzenie jest w Recovery. Trzymaj przyciski według kroków poniżej — " +
                                "po pojawieniu się DFU okno zamknie się automatycznie.",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                DfuStepCard(
                    active = step == 0,
                    number = "1",
                    title = "Przytrzymaj Home + Power",
                    description = "Trzymaj oba przyciski przez pełne 10 sekund.",
                    countdown = if (step == 0) countdown else null
                )
                DfuStepCard(
                    active = step == 1,
                    number = "2",
                    title = "Puść Power, dalej trzymaj Home",
                    description = "Nie puszczaj Home. Po 10 sekundach iPad wejdzie w tryb DFU.",
                    countdown = if (step == 1) countdown else null
                )

                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp),
                        tint = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Nie odłączaj kabla. Ekran iPada może pozostać czarny — " +
                            "aplikacja sama wykryje DFU i przejdzie dalej.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun DfuStepCard(
    active: Boolean,
    number: String,
    title: String,
    description: String,
    countdown: Int?
) {
    val cs = MaterialTheme.colorScheme
    val container = if (active) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.5f)
    val content = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = container,
        contentColor = content,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = if (active) cs.primary else cs.surface,
                    contentColor = if (active) cs.onPrimary else cs.onSurfaceVariant,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            number,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = content.copy(alpha = 0.78f)
                    )
                }
                if (countdown != null) {
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        shape = CircleShape,
                        color = cs.primary,
                        contentColor = cs.onPrimary,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                "${countdown}s",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
            if (active && countdown != null) {
                LinearProgressIndicator(
                    progress = { countdown / 10f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = cs.primary,
                    trackColor = content.copy(alpha = 0.15f)
                )
            }
        }
    }
}

private fun vibrateStep(vibrator: Vibrator?, step: Int) {
    val v = vibrator ?: return
    runCatching {
        if (!v.hasVibrator()) return
        val pattern = if (step == 0) {
            longArrayOf(0, 130)
        } else {
            longArrayOf(0, 80, 130, 80)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(pattern, -1)
        }
    }
}
