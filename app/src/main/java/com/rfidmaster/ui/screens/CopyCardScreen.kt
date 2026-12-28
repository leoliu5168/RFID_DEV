package com.rfidmaster.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rfidmaster.viewmodel.UhfViewModel.CopyState

@Composable
fun CopyCardScreen(
    copyState: CopyState,
    isConnected: Boolean,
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
        Text(
            "卡片複製",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        )

        // ── Visual Flow ────────────────────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Step 1: Source Card
                StepIndicator(
                    stepNumber = 1,
                    title = "讀取來源卡",
                    subtitle = "將來源 UHF 卡放在讀卡器上",
                    isActive = copyState is CopyState.Idle || copyState is CopyState.ReadingSource,
                    isComplete = copyState is CopyState.SourceRead ||
                            copyState is CopyState.WritingTarget ||
                            copyState is CopyState.CopySuccess,
                    isLoading = copyState is CopyState.ReadingSource
                )

                // Arrow
                Icon(
                    Icons.Default.ArrowDownward,
                    contentDescription = null,
                    modifier = Modifier.padding(vertical = 8.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )

                // EPC Data Display
                AnimatedVisibility(
                    visible = copyState is CopyState.SourceRead ||
                            copyState is CopyState.WritingTarget ||
                            copyState is CopyState.CopySuccess,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    val epcHex = when (copyState) {
                        is CopyState.SourceRead -> copyState.epcHex
                        is CopyState.WritingTarget -> "--"
                        is CopyState.CopySuccess -> "--"
                        else -> ""
                    }
                    if (copyState is CopyState.SourceRead) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "EPC 數據",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = copyState.epcHex,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                // Arrow
                Icon(
                    Icons.Default.ArrowDownward,
                    contentDescription = null,
                    modifier = Modifier.padding(vertical = 8.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )

                // Step 2: Target Card
                StepIndicator(
                    stepNumber = 2,
                    title = "寫入目標卡",
                    subtitle = "將空白 UHF 卡放在讀卡器上",
                    isActive = copyState is CopyState.SourceRead || copyState is CopyState.WritingTarget,
                    isComplete = copyState is CopyState.CopySuccess,
                    isLoading = copyState is CopyState.WritingTarget
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        // ── Result Message ─────────────────────────────────────────
        AnimatedVisibility(
            visible = copyState is CopyState.CopySuccess || copyState is CopyState.CopyError,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut()
        ) {
            val (icon, color, msg) = when (copyState) {
                is CopyState.CopySuccess -> Triple(Icons.Default.CheckCircle, Color(0xFF16A34A), "卡片複製成功！")
                is CopyState.CopyError -> Triple(Icons.Default.Error, Color(0xFFDC2626), copyState.message)
                else -> Triple(Icons.Default.Info, Color.Gray, "")
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.1f))
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(icon, contentDescription = null, tint = color)
                    Spacer(Modifier.width(12.dp))
                    Text(msg, color = color, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // ── Action Buttons ─────────────────────────────────────────
        when (copyState) {
            is CopyState.Idle, is CopyState.CopyError -> {
                Button(
                    onClick = onReadSource,
                    enabled = isConnected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Default.Nfc, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("讀取來源卡", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            is CopyState.ReadingSource, is CopyState.WritingTarget -> {
                CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                Text("處理中...", style = MaterialTheme.typography.bodyMedium)
            }
            is CopyState.SourceRead -> {
                Button(
                    onClick = onWriteTarget,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("寫入目標卡", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onReset,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("重新開始")
                }
            }
            is CopyState.CopySuccess -> {
                Button(
                    onClick = onReset,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("再複製一張", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun StepIndicator(
    stepNumber: Int,
    title: String,
    subtitle: String,
    isActive: Boolean,
    isComplete: Boolean,
    isLoading: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        // Circle
        val bgColor = when {
            isComplete -> Color(0xFF16A34A)
            isActive -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
        }

        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
            } else if (isComplete) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            } else {
                Text(
                    "$stepNumber",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                color = if (isActive) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
