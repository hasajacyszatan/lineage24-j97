package com.j97.booter.ui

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j97.booter.model.BootState
import com.j97.booter.model.CacheStatus
import com.j97.booter.model.DeviceMode
import com.j97.booter.model.PayloadStatus
import com.j97.booter.model.UiState

private enum class StatusTone { OK, WARN, ERROR, NEUTRAL }

@Composable
fun DashboardScreen(
    ui: UiState,
    onStart: () -> Unit,
    onShowProgress: () -> Unit,
    onReset: () -> Unit,
    onImportPayload: () -> Unit,
    onImportCache: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cs.primary,
                contentColor = cs.onPrimary,
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("J97 Booter", style = MaterialTheme.typography.titleLarge)
                Text(
                    "LineageOS 24 • iPad mini 4 (j97)",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
        }

        HeroCard(
            ui = ui,
            onStart = onStart,
            onShowProgress = onShowProgress,
            onReset = onReset
        )

        Text(
            "Status urządzenia",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 4.dp, start = 2.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatusCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Lock,
                title = "Root",
                value = if (ui.rootOk) "OK" else "BRAK",
                supporting = if (ui.rootOk) "Uprawnienia su aktywne"
                else "Wymagany Magisk / KernelSU / APatch",
                tone = if (ui.rootOk) StatusTone.OK else StatusTone.ERROR
            )
            StatusCard(
                modifier = Modifier.weight(1f),
                icon = if (ui.batteryOk) Icons.Default.CheckCircle else Icons.Default.Warning,
                title = "Bateria",
                value = "${ui.batteryPct}%",
                supporting = if (ui.batteryOk) "Próg ≥ 25% spełniony"
                else "Naładuj telefon do min. 25%",
                tone = if (ui.batteryOk) StatusTone.OK else StatusTone.ERROR
            )
        }

        val payloadLabel: String
        val payloadSupport: String
        val payloadTone: StatusTone
        when (val status = ui.payloadStatus) {
            PayloadStatus.Missing -> {
                payloadLabel = "BRAK"
                payloadSupport = "Zaimportuj payload.bin oraz meta.json"
                payloadTone = StatusTone.WARN
            }
            PayloadStatus.Ok -> {
                payloadLabel = "OK"
                payloadSupport = "MD5 + DTB apple,j97 zgodne • ${ui.activePayloadId}"
                payloadTone = StatusTone.OK
            }
            is PayloadStatus.Invalid -> {
                payloadLabel = "BŁĄD"
                payloadSupport = status.message
                payloadTone = StatusTone.ERROR
            }
        }
        StatusCard(
            modifier = Modifier.fillMaxWidth(),
            icon = if (payloadTone == StatusTone.OK) Icons.Default.Build else Icons.Default.Warning,
            title = "Aktywny payload",
            value = payloadLabel,
            supporting = payloadSupport,
            tone = payloadTone
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val cacheLabel: String
            val cacheSupport: String
            val cacheTone: StatusTone
            when (val status = ui.cacheStatus) {
                CacheStatus.Missing -> {
                    cacheLabel = "BRAK"
                    cacheSupport = "Zaimportuj folder boot-cache"
                    cacheTone = StatusTone.WARN
                }
                CacheStatus.Ok -> {
                    cacheLabel = "OK"
                    cacheSupport = "ibss + restore obecne"
                    cacheTone = StatusTone.OK
                }
                is CacheStatus.Invalid -> {
                    cacheLabel = "BŁĄD"
                    cacheSupport = status.message
                    cacheTone = StatusTone.ERROR
                }
            }
            StatusCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Build,
                title = "boot-cache",
                value = cacheLabel,
                supporting = cacheSupport,
                tone = cacheTone
            )
            val detected = ui.detectedDevice
            StatusCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Info,
                title = "Urządzenie",
                value = detected?.label ?: "Brak",
                supporting = detected?.let {
                    "USB ${it.location} • ${it.vid}:${it.pid}" +
                        (it.serial?.takeIf { s -> s.isNotBlank() }?.let { s -> " • $s" } ?: "")
                } ?: "Oczekiwanie na 05ac / 18d1",
                tone = when (detected?.mode) {
                    DeviceMode.DFU -> StatusTone.OK
                    DeviceMode.RECOVERY -> StatusTone.WARN
                    DeviceMode.ADB -> StatusTone.OK
                    else -> StatusTone.NEUTRAL
                }
            )
        }

        Text(
            "Narzędzia",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 4.dp, start = 2.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Add,
                label = "Importuj payload",
                onClick = onImportPayload
            )
            ActionButton(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Build,
                label = "Importuj boot-cache",
                onClick = onImportCache
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Settings,
                label = "Ustawienia",
                onClick = onOpenSettings
            )
            ActionButton(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.List,
                label = "Logi",
                onClick = onOpenLogs
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun HeroCard(
    ui: UiState,
    onStart: () -> Unit,
    onShowProgress: () -> Unit,
    onReset: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val terminal = ui.bootState.isTerminal
    Card(
        shape = RoundedCornerShape(32.dp),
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
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "J97 BOOTER",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onPrimaryContainer.copy(alpha = 0.68f),
                            letterSpacing = 1.6.sp
                        )
                        Text(
                            "Bootuj LineageOS 24",
                            style = MaterialTheme.typography.headlineMedium,
                            color = cs.onPrimaryContainer
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = cs.surface.copy(alpha = 0.72f),
                        contentColor = cs.onSurface
                    ) {
                        Text(
                            "iPad mini 4",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                Text(
                    "Bezpieczny boot przez trasę ibss: izolacja USB, DFU, m1n1 i ADB bez zapisu żadnej partycji iPada.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onPrimaryContainer.copy(alpha = 0.82f)
                )

                val dotColor = when (ui.bootState) {
                    BootState.DONE -> Color(0xFF1B8A3A)
                    BootState.FAILED -> cs.error
                    BootState.CANCELLED -> cs.tertiary
                    BootState.IDLE -> cs.primary
                    else -> cs.primary
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = cs.surface.copy(alpha = 0.78f),
                    contentColor = cs.onSurface
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .background(dotColor, CircleShape)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(ui.bootState.title, style = MaterialTheme.typography.labelLarge)
                    }
                }

                ui.errorMessage?.takeIf { it.isNotBlank() && terminal }?.let { error ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cs.errorContainer.copy(alpha = 0.92f),
                        contentColor = cs.onErrorContainer
                    ) {
                        Text(
                            error,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (ui.bootState.isRunning) {
                    LinearProgressIndicator(
                        progress = { ui.progress.coerceIn(0, 100) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape),
                        color = cs.primary,
                        trackColor = cs.onPrimaryContainer.copy(alpha = 0.15f)
                    )
                    Text(
                        "${ui.progress}% • ${ui.stageMessage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onPrimaryContainer.copy(alpha = 0.82f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = onShowProgress,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Pokaż postęp", style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    if (terminal) {
                        OutlinedButton(
                            onClick = onReset,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Przygotuj do kolejnego bootowania")
                        }
                    }
                    Button(
                        onClick = onStart,
                        enabled = ui.canStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.primary,
                            contentColor = cs.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Uruchom Androida", style = MaterialTheme.typography.titleMedium)
                    }
                    val missing = buildList {
                        if (!ui.rootOk) add("root")
                        if (!ui.batteryOk) add("bateria ≥ 25%")
                        if (!ui.payloadOk) add("payload")
                        if (!ui.cacheOk) add("boot-cache")
                    }
                    if (missing.isNotEmpty()) {
                        Text(
                            "Brakuje: ${missing.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onPrimaryContainer.copy(alpha = 0.82f)
                        )
                    } else if (!terminal) {
                        Text(
                            "Warunki wstępne spełnione — podłącz iPada kablem OTG i uruchom bootowanie.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onPrimaryContainer.copy(alpha = 0.82f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    supporting: String,
    tone: StatusTone
) {
    val cs = MaterialTheme.colorScheme
    val container = when (tone) {
        StatusTone.OK -> cs.secondaryContainer
        StatusTone.WARN -> cs.tertiaryContainer
        StatusTone.ERROR -> cs.errorContainer
        StatusTone.NEUTRAL -> cs.surfaceVariant.copy(alpha = 0.65f)
    }
    val content = when (tone) {
        StatusTone.OK -> cs.onSecondaryContainer
        StatusTone.WARN -> cs.onTertiaryContainer
        StatusTone.ERROR -> cs.onErrorContainer
        StatusTone.NEUTRAL -> cs.onSurfaceVariant
    }
    Card(
        modifier = modifier.heightIn(min = 132.dp),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = content.copy(alpha = 0.78f)
                )
            }
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                supporting,
                style = MaterialTheme.typography.bodySmall,
                color = content.copy(alpha = 0.78f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActionButton(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = 64.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = cs.surfaceVariant.copy(alpha = 0.55f),
            contentColor = cs.onSurface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = cs.primaryContainer,
                contentColor = cs.onPrimaryContainer,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
