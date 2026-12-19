package com.j97.booter.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j97.booter.model.BootState
import com.j97.booter.model.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@Composable
fun ProgressScreen(
    ui: UiState,
    onCancel: () -> Unit,
    onBackToPanel: () -> Unit,
    onOpenLogs: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var confirmCancel by remember { mutableStateOf(false) }

    val elapsedMs by produceState(
        initialValue = currentElapsedMs(ui),
        key1 = ui.bootStartedAtElapsedMs,
        key2 = ui.bootState.isRunning,
        key3 = ui.elapsedMs
    ) {
        if (ui.bootState.isRunning && ui.bootStartedAtElapsedMs != null) {
            while (isActive) {
                value = (SystemClock.elapsedRealtime() - ui.bootStartedAtElapsedMs).coerceAtLeast(0L)
                delay(100)
            }
        } else {
            value = ui.elapsedMs
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val headerIcon = when (ui.bootState) {
                BootState.DONE -> Icons.Default.CheckCircle
                BootState.FAILED -> Icons.Default.Warning
                BootState.CANCELLED -> Icons.Default.Info
                else -> Icons.Default.PlayArrow
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = when (ui.bootState) {
                    BootState.FAILED -> cs.errorContainer
                    BootState.DONE -> cs.secondaryContainer
                    else -> cs.primaryContainer
                },
                contentColor = when (ui.bootState) {
                    BootState.FAILED -> cs.onErrorContainer
                    BootState.DONE -> cs.onSecondaryContainer
                    else -> cs.onPrimaryContainer
                },
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(headerIcon, contentDescription = null, modifier = Modifier.size(26.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Postęp bootowania", style = MaterialTheme.typography.titleLarge)
                Text(
                    ui.bootState.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
        }

        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(cs.primaryContainer, cs.tertiaryContainer)
                        )
                    )
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val heroContent = cs.onPrimaryContainer
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            ui.bootState.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = heroContent,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = CircleShape,
                            color = cs.surface.copy(alpha = 0.75f),
                            contentColor = cs.onSurface
                        ) {
                            Text(
                                "${ui.progress.coerceIn(0, 100)}%",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { ui.progress.coerceIn(0, 100) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(CircleShape),
                        color = cs.primary,
                        trackColor = heroContent.copy(alpha = 0.16f)
                    )
                    Text(
                        ui.stageMessage.ifBlank { ui.bootState.title },
                        style = MaterialTheme.typography.bodyMedium,
                        color = heroContent.copy(alpha = 0.85f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Czas",
                            style = MaterialTheme.typography.labelMedium,
                            color = heroContent.copy(alpha = 0.72f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            formatElapsed(elapsedMs),
                            style = MaterialTheme.typography.titleMedium,
                            color = heroContent,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        if (ui.bootState.isRunning) {
            if (ui.awaitingDfuPrompt) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cs.tertiaryContainer,
                    contentColor = cs.onTertiaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Trwa oczekiwanie na DFU. Postępuj według kroków w oknie asystenta — " +
                                "zamknie się automatycznie po wykryciu urządzenia.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Button(
                onClick = { confirmCancel = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer
                )
            ) {
                Text("Anuluj bootowanie", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(
                onClick = onOpenLogs,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Text("Pokaż logi")
            }
        } else {
            TerminalCard(ui = ui)
            Button(
                onClick = onBackToPanel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Text("Wróć do panelu", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(
                onClick = onOpenLogs,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Text("Pokaż logi")
            }
        }

        DetailsCard(ui = ui)

        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = cs.surfaceVariant.copy(alpha = 0.5f),
                contentColor = cs.onSurface
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Ostatnie logi",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onOpenLogs) {
                        Text("Pełna konsola")
                    }
                }
                if (ui.logs.isEmpty()) {
                    Text(
                        "Brak logów",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                } else {
                    ui.logs.takeLast(6).forEach { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("Anulować bootowanie?") },
            text = {
                Text(
                    "Proces zostanie zatrzymany, a libusbguard.so zawsze przywróci " +
                        "oryginalny stan USB i ładowania telefonu."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmCancel = false
                        onCancel()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError
                    )
                ) {
                    Text("Anuluj bootowanie")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) {
                    Text("Kontynuuj")
                }
            }
        )
    }
}

@Composable
private fun TerminalCard(ui: UiState) {
    val cs = MaterialTheme.colorScheme
    val style = when (ui.bootState) {
        BootState.DONE -> TerminalStyle(
            cs.secondaryContainer,
            cs.onSecondaryContainer,
            Icons.Default.CheckCircle,
            "Android uruchomiony"
        )
        BootState.CANCELLED -> TerminalStyle(
            cs.tertiaryContainer,
            cs.onTertiaryContainer,
            Icons.Default.Info,
            "Bootowanie anulowane"
        )
        else -> TerminalStyle(
            cs.errorContainer,
            cs.onErrorContainer,
            Icons.Default.Warning,
            "Bootowanie nie powiodło się"
        )
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = style.container,
        contentColor = style.content,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(style.icon, contentDescription = null, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Text(style.title, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                when (ui.bootState) {
                    BootState.DONE -> "sys.boot_completed=1 — LineageOS 24 wystartował na iPadzie mini 4."
                    BootState.CANCELLED -> ui.errorMessage ?: "Anulowano przez użytkownika."
                    else -> ui.errorMessage ?: "Nieznany błąd."
                },
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

private data class TerminalStyle(
    val container: Color,
    val content: Color,
    val icon: ImageVector,
    val title: String
)

@Composable
private fun DetailsCard(ui: UiState) {
    val cs = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = cs.surfaceContainerHigh,
            contentColor = cs.onSurface
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Szczegóły", style = MaterialTheme.typography.titleMedium)
            DetailRow("Payload", ui.activePayloadId)
            DetailRow("Serial ADB", ui.serial ?: "—")
            DetailRow("Kod run-ibss", ui.ibssExitCode?.toString() ?: "—")
            DetailRow("Plik logu", ui.logFilePath ?: "—", maxLines = 2)
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, maxLines: Int = 1) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun currentElapsedMs(ui: UiState): Long {
    if (ui.bootState.isRunning && ui.bootStartedAtElapsedMs != null) {
        return (SystemClock.elapsedRealtime() - ui.bootStartedAtElapsedMs).coerceAtLeast(0L)
    }
    return ui.elapsedMs
}

private fun formatElapsed(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    val tenths = (ms % 1000) / 100
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}
