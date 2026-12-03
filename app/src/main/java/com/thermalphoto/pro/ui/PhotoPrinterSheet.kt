package com.thermalphoto.pro.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thermalphoto.pro.model.ConnectionState
import com.thermalphoto.pro.model.DiscoveredPrinter
import com.thermalphoto.pro.model.PhotoPrintSettings
import com.thermalphoto.pro.model.ProtocolType
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoPrinterSheet(
    connectionState: ConnectionState,
    isScanning: Boolean,
    discovered: List<DiscoveredPrinter>,
    settings: PhotoPrintSettings,
    hasPhoto: Boolean,
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onSettingsChange: (PhotoPrintSettings) -> Unit,
    onFeedPaper: () -> Unit,
    onPrintComparisonStrip: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Bluetooth Photo Printer",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (connectionState) {
                        is ConnectionState.Connected -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.BluetoothConnected,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(connectionState.deviceName, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${connectionState.address} • MTU ${connectionState.mtu}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text(
                                        "${connectionState.detectedProtocol.label} (${connectionState.serviceInfo})",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(onClick = onFeedPaper, modifier = Modifier.weight(1f)) {
                                    Text("Feed Paper")
                                }
                                OutlinedButton(
                                    onClick = onPrintComparisonStrip,
                                    enabled = hasPhoto,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("4-Mode Test")
                                }
                            }
                            OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                                Text("Disconnect")
                            }
                        }
                        is ConnectionState.Connecting -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text("Connecting to ${connectionState.deviceName}...")
                            }
                        }
                        is ConnectionState.Error -> {
                            Text(connectionState.message, color = MaterialTheme.colorScheme.error)
                        }
                        ConnectionState.Disconnected -> {
                            Text("Not connected. Power on sc03h-BBFE and tap Scan BLE.")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Nearby Printers", style = MaterialTheme.typography.titleMedium)
                Button(onClick = onScan, enabled = !isScanning) {
                    if (isScanning) {
                        CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Scanning...")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Scan BLE")
                    }
                }
            }

            if (discovered.isEmpty()) {
                Text(
                    if (isScanning) "Searching for BLE printers..." else "Tap Scan BLE to find sc03h-BBFE.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                discovered.forEach { device ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onConnect(device.address) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(device.name, fontWeight = FontWeight.SemiBold)
                                Text("${device.address} • ${device.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                if (device.likelyProtocol == ProtocolType.AUTO) "BLE" else "Thermal",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            Text("Driver & Cooling Tuning", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProtocolType.entries.forEach { proto ->
                    FilterChip(
                        selected = settings.protocolOverride == proto,
                        onClick = { onSettingsChange(settings.copy(protocolOverride = proto)) },
                        label = { Text(proto.label) }
                    )
                }
            }

            Column {
                Text("BLE Chunk Size: ${settings.packetChunkBytes} bytes", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = settings.packetChunkBytes.toFloat(),
                    onValueChange = { onSettingsChange(settings.copy(packetChunkBytes = it.roundToInt())) },
                    valueRange = 20f..240f
                )
            }

            Column {
                Text(
                    "Line Cooling Delay: ${settings.lineDelayMs} ms (higher = cleaner dots, less smear)",
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = settings.lineDelayMs.toFloat(),
                    onValueChange = { onSettingsChange(settings.copy(lineDelayMs = it.roundToInt())) },
                    valueRange = 6f..45f
                )
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
