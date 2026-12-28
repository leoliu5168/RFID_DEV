package com.rfidmaster.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rfidmaster.nfc.NfcMaxConnectionManager.BleLogEntry
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun BleDebugScreen(
    isConnected: Boolean,
    bleLog: List<BleLogEntry>,
    probeResults: List<Pair<String, String>>,
    isProbing: Boolean,
    onRunProbe: () -> Unit,
    onSendCommand: (String) -> Unit,
    onClearLog: () -> Unit,
    onClearProbe: () -> Unit
) {
    var manualHex by remember { mutableStateOf("") }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Auto-probe button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onRunProbe,
                enabled = isConnected && !isProbing,
                modifier = Modifier.weight(1f)
            ) {
                if (isProbing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("探測中...")
                } else {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("自動探測協議")
                }
            }
            OutlinedButton(
                onClick = { onClearLog(); onClearProbe() },
                modifier = Modifier.width(80.dp)
            ) {
                Text("清除")
            }
        }

        Spacer(Modifier.height(8.dp))

        // Manual hex input
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = manualHex,
                onValueChange = { manualHex = it.uppercase().filter { c -> c in "0123456789ABCDEF " } },
                modifier = Modifier.weight(1f),
                label = { Text("Hex 指令") },
                placeholder = { Text("AB 01 00 AA") },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Send
                ),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (manualHex.isNotBlank() && isConnected) {
                            onSendCommand(manualHex)
                            manualHex = ""
                        }
                    }
                )
            )
            FilledTonalButton(
                onClick = {
                    if (manualHex.isNotBlank()) {
                        onSendCommand(manualHex)
                        manualHex = ""
                    }
                },
                enabled = isConnected && manualHex.isNotBlank()
            ) {
                Icon(Icons.Filled.Send, contentDescription = "Send")
            }
        }

        if (!isConnected) {
            Spacer(Modifier.height(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "請先連接 NFC-Max 設備",
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Probe results
        if (probeResults.isNotEmpty()) {
            Text(
                "探測結果",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp)
            ) {
                LazyColumn(modifier = Modifier.padding(8.dp)) {
                    items(probeResults) { (name, result) ->
                        val hasResponse = result.startsWith("Response:")
                        Column(modifier = Modifier.padding(vertical = 2.dp)) {
                            Text(
                                name,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                result,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (hasResponse) FontWeight.Bold else FontWeight.Normal,
                                color = if (hasResponse) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // BLE log
        Text(
            "BLE 通訊日誌 (${bleLog.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))

        Surface(
            color = Color(0xFF1E1E1E),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (bleLog.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "等待通訊資料...",
                        color = Color(0xFF666666),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                val listState = rememberLazyListState()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(bleLog) { entry ->
                        val isTx = entry.direction == "TX"
                        Row {
                            Text(
                                timeFormat.format(Date(entry.timestamp)),
                                color = Color(0xFF666666),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                entry.direction,
                                color = if (isTx) Color(0xFF60A5FA) else Color(0xFF34D399),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "[${entry.length}]",
                                color = Color(0xFF999999),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                entry.hex,
                                color = if (isTx) Color(0xFF93C5FD) else Color(0xFF6EE7B7),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
