package com.j97.booter

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.j97.booter.core.AppSettings
import com.j97.booter.core.BootOrchestrator
import com.j97.booter.model.BootState
import com.j97.booter.model.UiState
import com.j97.booter.ui.DashboardScreen
import com.j97.booter.ui.DfuAssistantDialog
import com.j97.booter.ui.J97Theme
import com.j97.booter.ui.LogConsoleSheet
import com.j97.booter.ui.ProgressScreen
import com.j97.booter.ui.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Screen { DASHBOARD, PROGRESS, SETTINGS }

class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val app = application as J97BooterApp
        setContent {
            J97Theme {
                val ui by app.orchestrator.ui.collectAsStateWithLifecycle()
                val settings by app.orchestrator.settingsStore.settings.collectAsStateWithLifecycle()
                BooterRoot(
                    orchestrator = app.orchestrator,
                    ui = ui,
                    settings = settings
                )
            }
        }
    }
}

@Composable
private fun BooterRoot(
    orchestrator: BootOrchestrator,
    ui: UiState,
    settings: AppSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var screenName by rememberSaveable { mutableStateOf(Screen.DASHBOARD.name) }
    var showLogs by remember { mutableStateOf(false) }
    var pendingPayloadUri by remember { mutableStateOf<Uri?>(null) }

    val screen = runCatching { Screen.valueOf(screenName) }.getOrDefault(Screen.DASHBOARD)

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, withDismissAction = true)
        }
    }

    val metaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val payloadUri = pendingPayloadUri
        pendingPayloadUri = null
        if (uri != null && payloadUri != null) {
            scope.launch {
                orchestrator.importPayload(payloadUri, uri)
                    .onSuccess {
                        showMessage("Payload zaimportowany i zweryfikowany (MD5 + DTB apple,j97)")
                    }
                    .onFailure {
                        showMessage("Import payloadu nie powiódł się: ${it.message ?: "błąd"}")
                    }
            }
        }
    }

    val payloadPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingPayloadUri = uri
            runCatching { metaPicker.launch(arrayOf("*/*")) }
                .onFailure {
                    pendingPayloadUri = null
                    showMessage("Nie można otworzyć wyboru meta.json: ${it.message ?: "błąd"}")
                }
        }
    }

    val cachePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                orchestrator.importBootCache(uri)
                    .onSuccess { showMessage("boot-cache zaimportowany i zweryfikowany") }
                    .onFailure {
                        showMessage("Import boot-cache nie powiódł się: ${it.message ?: "błąd"}")
                    }
            }
        }
    }

    val saveLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val state = orchestrator.ui.value
                        val logPath = state.logFilePath
                        val bytes = if (!logPath.isNullOrBlank() && File(logPath).isFile) {
                            File(logPath).readBytes()
                        } else {
                            state.logs.joinToString("\n").toByteArray()
                        }
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: error("Nie można otworzyć pliku docelowego")
                        bytes.size
                    }
                }
                result.onSuccess { showMessage("Zapisano log ($it B)") }
                    .onFailure { showMessage("Nie udało się zapisać logu: ${it.message ?: "błąd"}") }
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var initialRefreshDone by remember { mutableStateOf(false) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val heavy = !initialRefreshDone
            initialRefreshDone = true
            orchestrator.refreshStatus(heavy = heavy)
            while (isActive) {
                delay(2000)
                orchestrator.refreshStatus(heavy = false)
            }
        }
    }

    BackHandler(enabled = screen != Screen.DASHBOARD) {
        if (screen == Screen.PROGRESS && !ui.bootState.isRunning) {
            orchestrator.reset()
        }
        screenName = Screen.DASHBOARD.name
    }

    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        cs.surface,
                        cs.surfaceVariant.copy(alpha = 0.42f),
                        cs.surface
                    )
                )
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (screen) {
                    Screen.DASHBOARD -> DashboardScreen(
                        ui = ui,
                        onStart = {
                            if (ui.canStart) {
                                orchestrator.startBoot()
                                screenName = Screen.PROGRESS.name
                            } else {
                                showMessage("Najpierw spełnij warunki wstępne: root, bateria, payload i boot-cache")
                            }
                        },
                        onShowProgress = { screenName = Screen.PROGRESS.name },
                        onReset = { orchestrator.reset() },
                        onImportPayload = {
                            runCatching { payloadPicker.launch(arrayOf("*/*")) }
                                .onFailure {
                                    showMessage("Nie można otworzyć wyboru payloadu: ${it.message ?: "błąd"}")
                                }
                        },
                        onImportCache = {
                            runCatching { cachePicker.launch(null) }
                                .onFailure {
                                    showMessage("Nie można otworzyć wyboru boot-cache: ${it.message ?: "błąd"}")
                                }
                        },
                        onOpenSettings = { screenName = Screen.SETTINGS.name },
                        onOpenLogs = { showLogs = true }
                    )

                    Screen.PROGRESS -> ProgressScreen(
                        ui = ui,
                        onCancel = { orchestrator.cancelBoot() },
                        onBackToPanel = {
                            orchestrator.reset()
                            screenName = Screen.DASHBOARD.name
                        },
                        onOpenLogs = { showLogs = true }
                    )

                    Screen.SETTINGS -> SettingsScreen(
                        settings = settings,
                        onSave = { updated ->
                            scope.launch {
                                orchestrator.updateSettings(updated)
                                showMessage("Zapisano ustawienia")
                                screenName = Screen.DASHBOARD.name
                            }
                        },
                        onBack = { screenName = Screen.DASHBOARD.name }
                    )
                }
            }
        }

        if (showLogs) {
            LogConsoleSheet(
                logs = ui.logs,
                logFilePath = ui.logFilePath,
                onDismiss = { showLogs = false },
                onCopy = { lines ->
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("J97 Booter log", lines.joinToString("\n"))
                    )
                    Toast.makeText(
                        context,
                        "Skopiowano ${lines.size} linii do schowka",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onSave = {
                    showLogs = false
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    runCatching { saveLogLauncher.launch("j97-boot-$stamp.log") }
                        .onFailure {
                            showMessage("Nie można otworzyć zapisu pliku: ${it.message ?: "błąd"}")
                        }
                }
            )
        }

        if (ui.awaitingDfuPrompt &&
            (ui.bootState == BootState.WAIT_DFU || ui.bootState == BootState.ENTER_DFU)
        ) {
            DfuAssistantDialog(
                ui = ui,
                onRestart = { orchestrator.restartBoot() },
                onCancel = { orchestrator.cancelBoot() }
            )
        }
    }
}
