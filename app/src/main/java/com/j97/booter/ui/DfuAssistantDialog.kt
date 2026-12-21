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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/**
 * Guided recovery -> DFU assistant shown while the state machine is in
 * WAIT_DFU or ENTER_DFU. The sequence mirrors libj97boot.so's `dfu-enter`:
 * no host-side iBoot reboot is sent. The user holds Home + Power through the
 * ~10 s hardware reset (the app waits for the iPad to drop off USB), releases
 * Power while keeping Home until DFU appears, and then lets go of Home.
 *
 * Holding Home much longer after Power release makes the iPad fall back into
 * recovery ("Home held with a cable attached is itself the way into
 * recovery"), so the app polls and closes the dialog as soon as DFU shows.
 */
@Composable
fun DfuAssistantDialog(ui: UiState, onRestart: () -> Unit, onCancel: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val vibrator = remember {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
    val phase = ui.dfuPhase
    val enteringDfu = ui.bootState == BootState.ENTER_DFU
    val step = DfuStep.fromPhase(phase, enteringDfu)
    val countdownTotal = phaseCountdown(phase)

    var countdown by remember { mutableIntStateOf(countdownTotal) }
    LaunchedEffect(phase) {
        val total = countdownTotal
        if (total <= 0) {
            countdown = 0
            return@LaunchedEffect
        }
        vibratePhase(vibrator, phase)
        countdown = total
        for (remaining in total - 1 downTo 0) {
            delay(1000)
            countdown = remaining
        }
    }

    val title = when (step) {
        DfuStep.CONNECT -> "Podłącz iPada"
        DfuStep.READY -> if (phase == "dfu_retry") "Puść przyciski" else "Przygotuj się"
        DfuStep.HOLD_BOTH, DfuStep.RESTARTED -> "Trzymaj Home + Power"
        DfuStep.RELEASE_POWER -> "Puść Power, trzymaj Home"
        DfuStep.RELEASE_HOME -> "Puść Home i czekaj"
    }
    val subtitle = when (step) {
        DfuStep.CONNECT -> "Podłącz iPada kablem OTG do telefonu. Po wykryciu Recovery " +
            "aplikacja poprowadzi Cię przez przyciski."
        DfuStep.READY -> if (phase == "dfu_retry") {
            "Zaraz zaczniemy od nowa — nie trzymaj jeszcze żadnego przycisku."
        } else {
            "Nie naciskaj jeszcze. Za chwilę pojawi się odliczanie przytrzymania."
        }
        else -> "Wykryto Recovery (${ui.detectedDevice?.location ?: "USB"}) — wykonaj sekwencję."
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
                            "Telefon nie restartuje iPada sam — restart wymusza przytrzymanie " +
                                "Home + Power przez ok. 10 s. Gdy iPad zniknie z USB, puść Power " +
                                "i trzymaj Home, aż aplikacja wykryje DFU. Okno zamknie się automatycznie.",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                DfuStepCard(
                    active = step == DfuStep.READY ||
                        step == DfuStep.HOLD_BOTH ||
                        step == DfuStep.RESTARTED,
                    number = "1",
                    title = "Przytrzymaj Home + Power",
                    description = when (step) {
                        DfuStep.HOLD_BOTH -> "Trzymaj oba przyciski, aż ekran zgaśnie (ok. 10 s). " +
                            "Nie puszczaj ich, dopóki krok się nie zmieni."
                        DfuStep.RESTARTED -> "iPad się restartuje — nadal trzymaj oba przyciski."
                        else -> "Po sygnale trzymaj oba przyciski przez ok. 10 s, aż iPad się zrestartuje."
                    },
                    countdown = countdown.takeIf {
                        it > 0 && (phase == "dfu_ready" || phase == "dfu_hold" || phase == "dfu_restarted")
                    },
                    countdownTotal = countdownTotal
                )
                DfuStepCard(
                    active = step == DfuStep.RELEASE_POWER,
                    number = "2",
                    title = "Puść Power, dalej trzymaj Home",
                    description = "Puść tylko Power. Trzymaj Home przez ok. 6–8 sekund, aż iPad " +
                        "pojawi się w DFU. Nie puszczaj Home za wcześnie.",
                    countdown = countdown.takeIf { it > 0 && phase == "dfu_let_go" },
                    countdownTotal = countdownTotal
                )
                DfuStepCard(
                    active = step == DfuStep.RELEASE_HOME,
                    number = "3",
                    title = "Puść Home i nic nie dotykaj",
                    description = "Puść Home i nic nie naciskaj. Ekran może pozostać czarny. " +
                        "Jeśli iPad wróci do Recovery, sekwencja powtórzy się automatycznie.",
                    countdown = countdown.takeIf { it > 0 && phase == "dfu_waiting" },
                    countdownTotal = countdownTotal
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
                        "Nie odłączaj kabla. Nie trzymaj Home dłużej niż trzeba — zbyt długie " +
                            "przytrzymanie Home przy podłączonym kablu wraca do Recovery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onRestart) {
                        Text("Zacznij od nowa")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onCancel,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError
                        )
                    ) {
                        Text("Anuluj")
                    }
                }
            }
        }
    }
}

private enum class DfuStep {
    CONNECT,
    READY,
    HOLD_BOTH,
    RESTARTED,
    RELEASE_POWER,
    RELEASE_HOME;

    companion object {
        fun fromPhase(phase: String, enteringDfu: Boolean): DfuStep {
            if (!enteringDfu) return CONNECT
            return when (phase) {
                "dfu_ready" -> READY
                "dfu_hold" -> HOLD_BOTH
                "dfu_restarted" -> RESTARTED
                "dfu_let_go" -> RELEASE_POWER
                "dfu_waiting" -> RELEASE_HOME
                "dfu_retry" -> READY
                "enter_dfu" -> RELEASE_HOME
                else -> CONNECT
            }
        }
    }
}

private fun phaseCountdown(phase: String): Int = when (phase) {
    "dfu_ready" -> 3
    "dfu_hold" -> 10
    "dfu_restarted" -> 2
    "dfu_let_go" -> 12
    "dfu_waiting" -> 30
    else -> 0
}

@Composable
private fun DfuStepCard(
    active: Boolean,
    number: String,
    title: String,
    description: String,
    countdown: Int?,
    countdownTotal: Int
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
                if (countdown != null && active) {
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
            if (active && countdown != null && countdownTotal > 0) {
                LinearProgressIndicator(
                    progress = { countdown / countdownTotal.toFloat() },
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

private fun vibratePhase(vibrator: Vibrator?, phase: String) {
    val v = vibrator ?: return
    runCatching {
        if (!v.hasVibrator()) return
        val pattern = when (phase) {
            "dfu_hold" -> longArrayOf(0, 150)
            "dfu_let_go" -> longArrayOf(0, 90, 120, 90)
            "dfu_waiting" -> longArrayOf(0, 70, 100, 70, 100, 70)
            "dfu_retry" -> longArrayOf(0, 200)
            else -> return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(pattern, -1)
        }
    }
}
