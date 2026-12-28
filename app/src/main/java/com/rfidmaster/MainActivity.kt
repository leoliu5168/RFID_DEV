package com.rfidmaster

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rfidmaster.ui.components.ConnectionStatusBar
import com.rfidmaster.ui.screens.CopyCardScreen
import com.rfidmaster.ui.screens.InventoryScreen
import com.rfidmaster.ui.screens.SettingsScreen
import com.rfidmaster.ui.theme.RFIDMasterTheme
import com.rfidmaster.uhf.UhfConnectionManager
import com.rfidmaster.viewmodel.UhfViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RFIDMasterTheme {
                RFIDMasterApp()
            }
        }
    }
}

enum class Screen(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    INVENTORY("盤存", Icons.Filled.Sensors, Icons.Outlined.Sensors),
    COPY("複製", Icons.Filled.ContentCopy, Icons.Outlined.ContentCopy),
    SETTINGS("設定", Icons.Filled.Settings, Icons.Outlined.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RFIDMasterApp(uhfViewModel: UhfViewModel = viewModel()) {
    var currentScreen by remember { mutableStateOf(Screen.INVENTORY) }

    val connectionState by uhfViewModel.connectionState.collectAsState()
    val inventoryTags by uhfViewModel.inventoryTags.collectAsState()
    val totalReads by uhfViewModel.totalReads.collectAsState()
    val isScanning by uhfViewModel.isScanning.collectAsState()
    val firmware by uhfViewModel.firmwareVersion.collectAsState()
    val power by uhfViewModel.outputPower.collectAsState()
    val temperature by uhfViewModel.temperature.collectAsState()
    val copyState by uhfViewModel.copyState.collectAsState()

    val isConnected = connectionState is UhfConnectionManager.ConnectionState.Connected

    // Snackbar for status messages
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        uhfViewModel.statusMessage.collect { message ->
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("RFID Master") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                Screen.entries.forEach { screen ->
                    val selected = currentScreen == screen
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentScreen = screen },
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
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Connection status bar
            ConnectionStatusBar(
                state = connectionState,
                onConnect = { uhfViewModel.connect() },
                onDisconnect = { uhfViewModel.disconnect() },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )

            // Screen content
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = {
                    fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                },
                label = "screenTransition"
            ) { screen ->
                when (screen) {
                    Screen.INVENTORY -> InventoryScreen(
                        tags = inventoryTags,
                        totalReads = totalReads,
                        isScanning = isScanning,
                        isConnected = isConnected,
                        onStartScan = { uhfViewModel.startInventory() },
                        onStopScan = { uhfViewModel.stopInventory() },
                        onClear = { uhfViewModel.clearInventory() }
                    )
                    Screen.COPY -> CopyCardScreen(
                        copyState = copyState,
                        isConnected = isConnected,
                        onReadSource = { uhfViewModel.readSourceCard() },
                        onWriteTarget = { uhfViewModel.writeTargetCard() },
                        onReset = { uhfViewModel.resetCopyState() }
                    )
                    Screen.SETTINGS -> SettingsScreen(
                        firmware = firmware,
                        power = power,
                        temperature = temperature,
                        isConnected = isConnected,
                        onPowerChange = { uhfViewModel.setOutputPower(it) }
                    )
                }
            }
        }
    }
}
