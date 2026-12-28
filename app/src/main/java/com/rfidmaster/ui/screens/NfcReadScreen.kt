package com.rfidmaster.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rfidmaster.nfc.CardType
import com.rfidmaster.nfc.NfcCardInfo
import com.rfidmaster.viewmodel.NfcViewModel

@Composable
fun NfcReadScreen(
    cards: List<NfcCardInfo>,
    isScanning: Boolean,
    isConnected: Boolean,
    activeCardType: NfcViewModel.ActiveCardType,
    onCardTypeChange: (NfcViewModel.ActiveCardType) -> Unit,
    onRead: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        // Card type selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeCardType == NfcViewModel.ActiveCardType.IC,
                onClick = { onCardTypeChange(NfcViewModel.ActiveCardType.IC) },
                label = { Text("IC 卡 (13.56MHz)") },
                leadingIcon = if (activeCardType == NfcViewModel.ActiveCardType.IC) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = activeCardType == NfcViewModel.ActiveCardType.ID,
                onClick = { onCardTypeChange(NfcViewModel.ActiveCardType.ID) },
                label = { Text("ID 卡 (125KHz)") },
                leadingIcon = if (activeCardType == NfcViewModel.ActiveCardType.ID) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null,
                modifier = Modifier.weight(1f)
            )
        }

        // Stats bar
        if (cards.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "已讀取 ${cards.size} 張卡片",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onClear) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("清除")
                }
            }
        }

        // Card list
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (cards.isEmpty()) {
                item {
                    EmptyNfcState()
                }
            }
            itemsIndexed(cards, key = { _, card -> card.uid }) { index, card ->
                NfcCardItem(index = index + 1, card = card)
            }
        }

        // Read button
        Button(
            onClick = onRead,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .height(56.dp),
            enabled = isConnected && !isScanning,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            )
        ) {
            if (isScanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text("讀取中...")
            } else {
                Icon(Icons.Filled.Nfc, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (activeCardType == NfcViewModel.ActiveCardType.IC) "讀取 IC 卡" else "讀取 ID 卡",
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

@Composable
private fun EmptyNfcState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.Nfc,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.outlineVariant
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "將卡片放在讀卡器上",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "點擊下方按鈕開始讀取",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
private fun NfcCardItem(index: Int, card: NfcCardInfo) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Index badge
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = when (card.cardType) {
                    CardType.IC_MIFARE_CLASSIC, CardType.IC_MIFARE_ULTRALIGHT,
                    CardType.IC_NTAG, CardType.IC_UNKNOWN -> MaterialTheme.colorScheme.primary
                    CardType.ID_EM4100, CardType.ID_T5577,
                    CardType.ID_HID, CardType.ID_UNKNOWN -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.secondary
                },
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "$index",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    card.cardType.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    card.uid,
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
                if (card.atqa.isNotEmpty() || card.sak.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        buildString {
                            if (card.atqa.isNotEmpty()) append("ATQA: ${card.atqa}")
                            if (card.sak.isNotEmpty()) {
                                if (isNotEmpty()) append(" | ")
                                append("SAK: ${card.sak}")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Card type icon
            Icon(
                when {
                    card.cardType.name.startsWith("IC") -> Icons.Filled.CreditCard
                    card.cardType.name.startsWith("ID") -> Icons.Filled.Badge
                    else -> Icons.Filled.Contactless
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}
