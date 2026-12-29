package com.rfidmaster.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rfidmaster.nfc.NfcCardInfo
import com.rfidmaster.viewmodel.NfcCopyState
import com.rfidmaster.viewmodel.NfcViewModel

@Composable
fun NfcCopyScreen(
    copyState: NfcCopyState,
    isConnected: Boolean,
    activeCardType: NfcViewModel.ActiveCardType,
    onCardTypeChange: (NfcViewModel.ActiveCardType) -> Unit,
    onReadSource: () -> Unit,
    onWriteTarget: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Card type selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeCardType == NfcViewModel.ActiveCardType.IC,
                onClick = {
                    onCardTypeChange(NfcViewModel.ActiveCardType.IC)
                    if (copyState !is NfcCopyState.Idle) onReset()
                },
                label = { Text("IC 卡") },
                leadingIcon = if (activeCardType == NfcViewModel.ActiveCardType.IC) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = activeCardType == NfcViewModel.ActiveCardType.ID,
                onClick = {
                    onCardTypeChange(NfcViewModel.ActiveCardType.ID)
                    if (copyState !is NfcCopyState.Idle) onReset()
                },
                label = { Text("ID 卡") },
                leadingIcon = if (activeCardType == NfcViewModel.ActiveCardType.ID) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(24.dp))

        // Step indicators
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NfcStepIndicator(
                step = 1,
                label = "讀取來源卡",
                isActive = copyState is NfcCopyState.Idle || copyState is NfcCopyState.ReadingSource,
                isComplete = copyState is NfcCopyState.SourceRead ||
                        copyState is NfcCopyState.WritingTarget ||
                        copyState is NfcCopyState.CopySuccess
            )
            Divider(
                modifier = Modifier
                    .width(40.dp)
                    .padding(horizontal = 8.dp),
                thickness = 2.dp,
                color = if (copyState is NfcCopyState.SourceRead ||
                    copyState is NfcCopyState.WritingTarget ||
                    copyState is NfcCopyState.CopySuccess
                ) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant
            )
            NfcStepIndicator(
                step = 2,
                label = "寫入目標卡",
                isActive = copyState is NfcCopyState.SourceRead || copyState is NfcCopyState.WritingTarget,
                isComplete = copyState is NfcCopyState.CopySuccess
            )
        }

        Spacer(Modifier.height(32.dp))

        // Content area
        AnimatedContent(
            targetState = copyState,
            transitionSpec = {
                fadeIn() togetherWith fadeOut()
            },
            label = "nfcCopyState"
        ) { state ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (state) {
                    is NfcCopyState.Idle -> {
                        NfcCopyIdleState(activeCardType)
                    }
                    is NfcCopyState.ReadingSource -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(48.dp),
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.height(16.dp))
                        Text("正在讀取來源卡片...", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "請將卡片放在讀卡器上",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is NfcCopyState.SourceRead -> {
                        NfcCardDataDisplay(state.card)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "請放上空白卡片，點擊「寫入」",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    is NfcCopyState.WritingTarget -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(48.dp),
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.height(16.dp))
                        Text("正在寫入目標卡片...", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "請勿移動卡片",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    is NfcCopyState.CopySuccess -> {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "複製成功！",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(8.dp))
                        NfcCardDataDisplay(state.card)
                    }
                    is NfcCopyState.CopyError -> {
                        Icon(
                            Icons.Filled.Error,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            state.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // Action button
        when (copyState) {
            is NfcCopyState.Idle, is NfcCopyState.CopyError -> {
                Button(
                    onClick = onReadSource,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    enabled = isConnected,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Filled.Nfc, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("讀取來源卡", style = MaterialTheme.typography.titleMedium)
                }
            }
            is NfcCopyState.SourceRead -> {
                Button(
                    onClick = onWriteTarget,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    enabled = isConnected,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary
                    )
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("寫入目標卡", style = MaterialTheme.typography.titleMedium)
                }
            }
            is NfcCopyState.CopySuccess -> {
                OutlinedButton(
                    onClick = onReset,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("重新開始", style = MaterialTheme.typography.titleMedium)
                }
            }
            else -> {}
        }
    }
}

@Composable
private fun NfcStepIndicator(step: Int, label: String, isActive: Boolean, isComplete: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = RoundedCornerShape(50),
            color = when {
                isComplete -> MaterialTheme.colorScheme.primary
                isActive -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isComplete) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Text(
                        "$step",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isActive || isComplete) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
private fun NfcCopyIdleState(activeCardType: NfcViewModel.ActiveCardType) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            if (activeCardType == NfcViewModel.ActiveCardType.IC) Icons.Filled.CreditCard
            else Icons.Filled.Badge,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.outlineVariant
        )
        Spacer(Modifier.height(16.dp))
        Text(
            if (activeCardType == NfcViewModel.ActiveCardType.IC) "IC 卡複製模式"
            else "ID 卡複製模式",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "先讀取來源卡，再寫入空白卡",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
private fun NfcCardDataDisplay(card: NfcCardInfo) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                card.cardType.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "UID: ${card.uid}",
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            if (card.atqa.isNotEmpty() || card.sak.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    buildString {
                        if (card.atqa.isNotEmpty()) append("ATQA: ${card.atqa}")
                        if (card.sak.isNotEmpty()) {
                            if (isNotEmpty()) append("  |  ")
                            append("SAK: ${card.sak}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
