package com.j97.booter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j97.booter.core.AppSettings
import com.j97.booter.core.Constants

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onBack: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var bootargs by remember(settings) { mutableStateOf(settings.bootargs) }
    var forceHost by remember(settings) { mutableStateOf(settings.forceHost) }
    var waitDfu by remember(settings) { mutableStateOf(settings.waitDfuSec.toString()) }
    var ibss by remember(settings) { mutableStateOf(settings.ibssSec.toString()) }
    var waitAdb by remember(settings) { mutableStateOf(settings.waitAdbSec.toString()) }
    var waitBoot by remember(settings) { mutableStateOf(settings.waitBootSec.toString()) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Wróć")
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("Ustawienia", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Parametry bootowania i timeouty",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
        }

        SettingsCard {
            Text("BOOTARGS", style = MaterialTheme.typography.titleMedium)
            Text(
                "Argumenty przekazywane do jądra Linuksa (--bootargs).",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
            OutlinedTextField(
                value = bootargs,
                onValueChange = {
                    bootargs = it
                    error = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Argumenty jądra") },
                minLines = 4,
                maxLines = 9,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                ),
                shape = RoundedCornerShape(14.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    bootargs = Constants.DEFAULT_BOOTARGS
                    error = null
                }) {
                    Text("Przywróć domyślne")
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${bootargs.length} znaków",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
        }

        SettingsCard {
            Text("USB force-host", style = MaterialTheme.typography.titleMedium)
            Text(
                "Sposób wymuszenia trybu host na kontrolerze USB telefonu " +
                    "(--force-host libusbguard.so).",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                AppSettings.FORCE_HOST_VALUES.forEach { option ->
                    FilterChip(
                        selected = forceHost == option,
                        onClick = {
                            forceHost = option
                            error = null
                        },
                        label = { Text(option) },
                        leadingIcon = if (forceHost == option) {
                            {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }
        }

        SettingsCard {
            Text("Timeouty (sekundy)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Zakres 10–600 s dla każdego etapu.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeoutField(
                    modifier = Modifier.weight(1f),
                    label = "wait_dfu",
                    value = waitDfu,
                    onChange = {
                        waitDfu = it
                        error = null
                    }
                )
                TimeoutField(
                    modifier = Modifier.weight(1f),
                    label = "ibss",
                    value = ibss,
                    onChange = {
                        ibss = it
                        error = null
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeoutField(
                    modifier = Modifier.weight(1f),
                    label = "wait_adb",
                    value = waitAdb,
                    onChange = {
                        waitAdb = it
                        error = null
                    }
                )
                TimeoutField(
                    modifier = Modifier.weight(1f),
                    label = "wait_boot",
                    value = waitBoot,
                    onChange = {
                        waitBoot = it
                        error = null
                    }
                )
            }
        }

        error?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.error,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        Button(
            onClick = {
                val cleanBootargs = bootargs.trim()
                val dfu = parseTimeout(waitDfu)
                val ibssVal = parseTimeout(ibss)
                val adbVal = parseTimeout(waitAdb)
                val bootVal = parseTimeout(waitBoot)
                when {
                    cleanBootargs.isEmpty() ->
                        error = "BOOTARGS nie może być pusty — użyj „Przywróć domyślne”."
                    dfu == null || ibssVal == null || adbVal == null || bootVal == null ->
                        error = "Timeouty muszą być liczbami całkowitymi z zakresu 10–600 s."
                    else -> {
                        error = null
                        onSave(
                            AppSettings(
                                bootargs = cleanBootargs,
                                forceHost = forceHost,
                                waitDfuSec = dfu,
                                ibssSec = ibssVal,
                                waitAdbSec = adbVal,
                                waitBootSec = bootVal
                            )
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(20.dp)
        ) {
            Icon(Icons.Default.Done, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Zapisz ustawienia", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = cs.surfaceVariant.copy(alpha = 0.42f),
            contentColor = cs.onSurface
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun TimeoutField(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { candidate ->
            if (candidate.length <= 4 && candidate.all { it.isDigit() }) {
                onChange(candidate)
            }
        },
        modifier = modifier,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(14.dp)
    )
}

private fun parseTimeout(text: String): Int? =
    text.toIntOrNull()?.takeIf { it in AppSettings.MIN_TIMEOUT_SEC..AppSettings.MAX_TIMEOUT_SEC }
