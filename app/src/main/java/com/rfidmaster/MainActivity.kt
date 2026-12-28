package com.rfidmaster

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rfidmaster.nfc.NfcConnectionState
import com.rfidmaster.ui.screens.*
import com.rfidmaster.ui.theme.RFIDMasterTheme
import com.rfidmaster.uhf.UhfConnectionManager
import com.rfidmaster.viewmodel.NfcViewModel
import com.rfidmaster.viewmodel.UhfViewModel

class MainActivity : ComponentActivity() {

    private var pendingBleAction: (() -> Unit)? = null

    private val blePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            pendingBleAction?.invoke()
        }
        pendingBleAction = null
    }

    fun requestBlePermissionsAndRun(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val needed = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (needed.isEmpty()) {
                action()
            } else {
                pendingBleAction = action
                blePermissionLauncher.launch(needed.toTypedArray())
            }
        } else {
            val needed = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (needed.isEmpty()) {
                action()
            } else {
                pendingBleAction = action
                blePermissionLauncher.launch(needed.toTypedArray())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RFIDMasterTheme {
                RFIDMasterApp(activity = this)
            }
        }
    }
}

enum class DeviceMode(val label: String, val icon: ImageVector) {
    UHF("UHF 超高頻", Icons.Filled.SettingsInputAntenna),
    NFC("NFC IC/ID", Icons.Filled.Nfc)
}

enum class UhfScreen(val label: String, val selectedIcon: ImageVector, val unselectedIcon: ImageVector) {
    INVENTORY("盤存", Icons.Filled.Sensors, Icons.Outlined.Sensors),
    COPY("複製", Icons.Filled.ContentCopy, Icons.Outlined.ContentCopy),
    SETTINGS("設定", Icons.Filled.Settings, Icons.Outlined.Settings),
}

enum class NfcScreen(val label: String, val selectedIcon: ImageVector, val unselectedIcon: ImageVector) {
    READ("讀卡", Icons.Filled.Nfc, Icons.Outlined.Nfc),
    COPY("複製", Icons.Filled.ContentCopy, Icons.Outlined.ContentCopy),
    DEBUG("除錯", Icons.Filled.Code, Icons.Outlined.Code),
    SETTINGS("設定", Icons.Filled.Settings, Icons.Outlined.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RFIDMasterApp(
    activity: MainActivity,
    uhfViewModel: UhfViewModel = viewModel(),
    nfcViewModel: NfcViewModel = viewModel()
) {
    var deviceMode by remember { mutableStateOf(DeviceMode.UHF) }
    var currentUhfScreen by remember { mutableStateOf(UhfScreen.INVENTORY) }
    var currentNfcScreen by remember { mutableStateOf(NfcScreen.READ) }

    // UHF state
    val uhfConnectionState by uhfViewModel.connectionState.collectAsState()
    val inventoryTags by uhfViewModel.inventoryTags.collectAsState()
    val totalReads by uhfViewModel.totalReads.collectAsState()
    val uhfIsScanning by uhfViewModel.isScanning.collectAsState()
    val firmware by uhfViewModel.firmwareVersion.collectAsState()
    val power by uhfViewModel.outputPower.collectAsState()
    val temperature by uhfViewModel.temperature.collectAsState()
    val uhfCopyState by uhfViewModel.copyState.collectAsState()
    val uhfIsConnected = uhfConnectionState is UhfConnectionManager.ConnectionState.Connected

    // NFC state
    val nfcConnectionState by nfcViewModel.connectionState.collectAsState()
    val nfcCards by nfcViewModel.scannedCards.collectAsState()
    val nfcIsScanning by nfcViewModel.isScanning.collectAsState()
    val nfcCopyState by nfcViewModel.copyState.collectAsState()
    val nfcActiveCardType by nfcViewModel.activeCardType.collectAsState()
    val nfcDeviceInfo by nfcViewModel.deviceInfo.collectAsState()
    val nfcIsConnected = nfcConnectionState is NfcConnectionState.Connected
    val bleLog by nfcViewModel.bleLog.collectAsState()
    val probeResults by nfcViewModel.probeResults.collectAsState()
    val nfcIsProbing by nfcViewModel.isProbing.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(deviceMode) {
        when (deviceMode) {
            DeviceMode.UHF -> uhfViewModel.statusMessage.collect { message ->
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            }
            DeviceMode.NFC -> nfcViewModel.statusMessage.collect { message ->
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("RFID Master", style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    DeviceModeSwitcher(
                        currentMode = deviceMode,
                        onModeChange = { deviceMode = it }
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            when (deviceMode) {
                DeviceMode.UHF -> NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    UhfScreen.entries.forEach { screen ->
                        val selected = currentUhfScreen == screen
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentUhfScreen = screen },
                            icon = {
                                Icon(
                                    if (selected) screen.selectedIcon else screen.unselectedIcon,
                                    contentDescription = screen.label
                                )
                            },
                            label = { Text(screen.label) }
                        )
                    }
                }
                DeviceMode.NFC -> NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    NfcScreen.entries.forEach { screen ->
                        val selected = currentNfcScreen == screen
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentNfcScreen = screen },
                            icon = {
                                Icon(
                                    if (selected) screen.selectedIcon else screen.unselectedIcon,
                                    contentDescription = screen.label
                                )
                            },
                            label = { Text(screen.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (deviceMode) {
                DeviceMode.UHF -> UhfConnectionBar(
                    state = uhfConnectionState,
                    onConnect = { uhfViewModel.connect() },
                    onDisconnect = { uhfViewModel.disconnect() }
                )
                DeviceMode.NFC -> NfcConnectionBar(
                    state = nfcConnectionState,
                    onConnect = {
                        activity.requestBlePermissionsAndRun {
                            nfcViewModel.connect()
                        }
                    },
                    onDisconnect = { nfcViewModel.disconnect() }
                )
            }

            AnimatedContent(
                targetState = if (deviceMode == DeviceMode.UHF) "uhf_$currentUhfScreen" else "nfc_$currentNfcScreen",
                transitionSpec = {
                    fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                },
                label = "screenTransition"
            ) { screenKey ->
                when {
                    screenKey.startsWith("uhf_") -> when (currentUhfScreen) {
                        UhfScreen.INVENTORY -> InventoryScreen(
                            tags = inventoryTags,
                            totalReads = totalReads,
                            isScanning = uhfIsScanning,
                            isConnected = uhfIsConnected,
                            onStartScan = { uhfViewModel.startInventory() },
                            onStopScan = { uhfViewModel.stopInventory() },
                            onClear = { uhfViewModel.clearInventory() }
                        )
                        UhfScreen.COPY -> CopyCardScreen(
                            copyState = uhfCopyState,
                            isConnected = uhfIsConnected,
                            onReadSource = { uhfViewModel.readSourceCard() },
                            onWriteTarget = { uhfViewModel.writeTargetCard() },
                            onReset = { uhfViewModel.resetCopyState() }
                        )
                        UhfScreen.SETTINGS -> SettingsScreen(
                            firmware = firmware,
                            power = power,
                            temperature = temperature,
                            isConnected = uhfIsConnected,
                            onPowerChange = { uhfViewModel.setOutputPower(it) }
                        )
                    }
                    screenKey.startsWith("nfc_") -> when (currentNfcScreen) {
                        NfcScreen.READ -> NfcReadScreen(
                            cards = nfcCards,
                            isScanning = nfcIsScanning,
                            isConnected = nfcIsConnected,
                            activeCardType = nfcActiveCardType,
                            onCardTypeChange = { nfcViewModel.setActiveCardType(it) },
                            onRead = { nfcViewModel.readCard() },
                            onClear = { nfcViewModel.clearScannedCards() }
                        )
                        NfcScreen.COPY -> NfcCopyScreen(
                            copyState = nfcCopyState,
                            isConnected = nfcIsConnected,
                            activeCardType = nfcActiveCardType,
                            onCardTypeChange = { nfcViewModel.setActiveCardType(it) },
                            onReadSource = { nfcViewModel.readSourceCard() },
                            onWriteTarget = { nfcViewModel.writeTargetCard() },
                            onReset = { nfcViewModel.resetCopyState() }
                        )
                        NfcScreen.DEBUG -> BleDebugScreen(
                            isConnected = nfcIsConnected,
                            bleLog = bleLog,
                            probeResults = probeResults,
                            isProbing = nfcIsProbing,
                            onRunProbe = { nfcViewModel.runProbe() },
                            onSendCommand = { nfcViewModel.sendRawCommand(it) },
                            onClearLog = { nfcViewModel.clearLog() },
                            onClearProbe = { nfcViewModel.clearProbeResults() }
                        )
                        NfcScreen.SETTINGS -> NfcSettingsScreen(
                            deviceInfo = nfcDeviceInfo,
                            isConnected = nfcIsConnected,
                            onFetchInfo = { nfcViewModel.fetchDeviceInfo() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceModeSwitcher(
    currentMode: DeviceMode,
    onModeChange: (DeviceMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.padding(end = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DeviceMode.entries.forEach { mode ->
                val selected = mode == currentMode
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant,
                    onClick = { onModeChange(mode) },
                    modifier = Modifier.height(32.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            mode.icon,
                            contentDescription = mode.label,
                            modifier = Modifier.size(16.dp),
                            tint = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            mode.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UhfConnectionBar(
    state: UhfConnectionManager.ConnectionState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val (statusText, statusColor, isConnected) = when (state) {
        is UhfConnectionManager.ConnectionState.Connected -> Triple(
            "UHF 已連接",
            MaterialTheme.colorScheme.primary,
            true
        )
        is UhfConnectionManager.ConnectionState.Connecting -> Triple(
            "正在連接 USB...",
            MaterialTheme.colorScheme.tertiary,
            false
        )
        is UhfConnectionManager.ConnectionState.Error -> Triple(
            state.message,
            MaterialTheme.colorScheme.error,
            false
        )
        else -> Triple("UHF 未連接", MaterialTheme.colorScheme.outline, false)
    }

    ConnectionBarContent(
        statusText = statusText,
        statusColor = statusColor,
        isConnected = isConnected,
        onConnect = onConnect,
        onDisconnect = onDisconnect
    )
}

@Composable
private fun NfcConnectionBar(
    state: NfcConnectionState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val (statusText, statusColor, isConnected) = when (state) {
        is NfcConnectionState.Connected -> Triple(
            "NFC-Max 已連接: ${state.deviceName}",
            MaterialTheme.colorScheme.primary,
            true
        )
        is NfcConnectionState.Scanning -> Triple(
            "正在搜尋 NFC-Max...",
            MaterialTheme.colorScheme.tertiary,
            false
        )
        is NfcConnectionState.Connecting -> Triple(
            "正在連接 BLE...",
            MaterialTheme.colorScheme.tertiary,
            false
        )
        is NfcConnectionState.Error -> Triple(
            state.message,
            MaterialTheme.colorScheme.error,
            false
        )
        else -> Triple("NFC-Max 未連接", MaterialTheme.colorScheme.outline, false)
    }

    ConnectionBarContent(
        statusText = statusText,
        statusColor = statusColor,
        isConnected = isConnected,
        onConnect = onConnect,
        onDisconnect = onDisconnect
    )
}

@Composable
private fun ConnectionBarContent(
    statusText: String,
    statusColor: androidx.compose.ui.graphics.Color,
    isConnected: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = statusColor.copy(alpha = 0.1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = statusColor,
                modifier = Modifier.size(8.dp)
            ) {}
            Spacer(Modifier.width(8.dp))
            Text(
                statusText,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
                modifier = Modifier.weight(1f)
            )
            if (isConnected) {
                TextButton(onClick = onDisconnect, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("中斷", style = MaterialTheme.typography.labelSmall)
                }
            } else {
                TextButton(onClick = onConnect, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("連接", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
