package com.thermalphoto.pro

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.InvertColors
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thermalphoto.pro.model.AspectPreset
import com.thermalphoto.pro.model.ConnectionState
import com.thermalphoto.pro.model.PaperWidth
import com.thermalphoto.pro.model.PhotoDitherMode
import com.thermalphoto.pro.model.PhotoPreset
import com.thermalphoto.pro.model.PhotoPrintSettings
import com.thermalphoto.pro.model.PrintSpeedMode
import com.thermalphoto.pro.ui.PhotoPrinterSheet
import com.thermalphoto.pro.ui.PhotoViewModel
import com.thermalphoto.pro.ui.theme.ThermalPhotoTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val viewModel: PhotoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        setContent {
            ThermalPhotoTheme {
                PhotoStudioScreen(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        uri?.let { viewModel.loadImage(it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoStudioScreen(viewModel: PhotoViewModel) {
    val settings by viewModel.settings.collectAsState()
    val preview by viewModel.preview.collectAsState()
    val photoDims by viewModel.photoDimensions.collectAsState()
    val isProcessing by viewModel.isProcessing.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()

    val connectionState by viewModel.printerManager.connectionState.collectAsState()
    val isScanning by viewModel.printerManager.isScanning.collectAsState()
    val discovered by viewModel.printerManager.discoveredPrinters.collectAsState()
    val progress by viewModel.printerManager.printProgress.collectAsState()

    var showPrinterSheet by remember { mutableStateOf(false) }
    var showEnhancedTone by remember { mutableStateOf(false) }
    var expandClarity by remember { mutableStateOf(true) }
    var expandHardware by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) viewModel.printerManager.startScan()
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { viewModel.loadImage(it) }
    }

    fun openPrinterSetup() {
        showPrinterSheet = true
        if (viewModel.printerManager.hasBlePermissions()) {
            if (connectionState !is ConnectionState.Connected) {
                viewModel.printerManager.startScan()
            }
        } else {
            permissionLauncher.launch(viewModel.printerManager.requiredPermissions())
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Thermal Photo Pro", fontWeight = FontWeight.Bold) },
                actions = {
                    val connected = connectionState as? ConnectionState.Connected
                    AssistChip(
                        onClick = { openPrinterSetup() },
                        label = { Text(connected?.deviceName ?: "Connect BLE") },
                        leadingIcon = {
                            Icon(
                                if (connected != null) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                                contentDescription = null
                            )
                        },
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 6.dp, shadowElevation = 8.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (progress.active || progress.statusText.isNotBlank()) {
                        if (progress.active) {
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Text(progress.statusText, style = MaterialTheme.typography.bodySmall)
                    }

                    if (progress.active) {
                        OutlinedButton(
                            onClick = { viewModel.printerManager.cancelPrint() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Cancel Print")
                        }
                    } else if (connectionState !is ConnectionState.Connected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { imagePicker.launch("image/*") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Pick Photo")
                            }
                            Button(
                                onClick = { openPrinterSetup() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Bluetooth, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Connect Printer")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { imagePicker.launch("image/*") },
                                modifier = Modifier.weight(0.9f)
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Photo")
                            }
                            Button(
                                onClick = { viewModel.printCurrentPhoto() },
                                enabled = preview != null,
                                modifier = Modifier.weight(1.4f)
                            ) {
                                Icon(Icons.Default.Print, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Print HD Photo")
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            errorBanner?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(msg, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.dismissError() }) { Text("OK") }
                    }
                }
            }

            // Live HD Thermal Preview Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("HD Thermal Preview", fontWeight = FontWeight.Bold)
                            val meta = if (preview != null) {
                                "Output: ${preview!!.widthPx} × ${preview!!.heightPx} px (Src: ${photoDims.orEmpty()})"
                            } else {
                                "Select or share any photo to begin"
                            }
                            Text(meta, style = MaterialTheme.typography.bodySmall)
                        }
                        if (preview != null) {
                            FilterChip(
                                selected = showEnhancedTone,
                                onClick = { showEnhancedTone = !showEnhancedTone },
                                leadingIcon = { Icon(Icons.Default.Compare, contentDescription = null) },
                                label = { Text(if (showEnhancedTone) "Grayscale" else "1-Bit Dots") }
                            )
                        }
                    }

                    if (isProcessing) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    if (preview == null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Button(onClick = { imagePicker.launch("image/*") }) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Choose Photo from Gallery")
                            }
                        }
                    } else {
                        val bmp = if (showEnhancedTone) preview!!.toneAdjustedBitmap else preview!!.thermalPreviewBitmap
                        val imgBmp = remember(bmp) { bmp.asImageBitmap() }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFFE2E8F0))
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = imgBmp,
                                contentDescription = "Thermal Photo Preview",
                                contentScale = ContentScale.FillWidth,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier
                                    .fillMaxWidth(0.88f)
                                    .heightIn(max = 460.dp)
                                    .border(1.dp, Color(0xFF94A3B8))
                            )
                        }
                    }
                }
            }

            // 1-Tap HD Photo Presets
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("1-Tap Photo Clarity Presets", fontWeight = FontWeight.SemiBold)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = settings.preset == preset,
                                onClick = { viewModel.applyPreset(preset) },
                                label = { Text(preset.label) }
                            )
                        }
                    }
                }
            }

            // Crop, Orientation & Frame
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Framing & Orientation", fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AspectPreset.entries.forEach { aspect ->
                            FilterChip(
                                selected = settings.aspectPreset == aspect,
                                onClick = { viewModel.updateSettings(settings.copy(aspectPreset = aspect)) },
                                label = { Text(aspect.label) }
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.updateSettings(
                                    settings.copy(rotationDeg = (settings.rotationDeg + 90) % 360)
                                )
                            }
                        ) {
                            Icon(Icons.Default.RotateRight, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Rotate ${settings.rotationDeg}°")
                        }
                        FilterChip(
                            selected = settings.mirrorHorizontal,
                            onClick = { viewModel.updateSettings(settings.copy(mirrorHorizontal = !settings.mirrorHorizontal)) },
                            leadingIcon = { Icon(Icons.Default.Flip, contentDescription = null) },
                            label = { Text("Mirror") }
                        )
                        FilterChip(
                            selected = settings.autoRotateLandscape,
                            onClick = {
                                viewModel.updateSettings(
                                    settings.copy(autoRotateLandscape = !settings.autoRotateLandscape)
                                )
                            },
                            label = { Text("Auto-Rotate Wide") }
                        )
                        FilterChip(
                            selected = settings.invertColors,
                            onClick = { viewModel.updateSettings(settings.copy(invertColors = !settings.invertColors)) },
                            leadingIcon = { Icon(Icons.Default.InvertColors, contentDescription = null) },
                            label = { Text("Invert") }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Polaroid Border & Caption", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.polaroidFrame,
                            onCheckedChange = { viewModel.updateSettings(settings.copy(polaroidFrame = it)) }
                        )
                    }
                    if (settings.polaroidFrame) {
                        OutlinedTextField(
                            value = settings.polaroidCaption,
                            onValueChange = { viewModel.updateSettings(settings.copy(polaroidCaption = it)) },
                            label = { Text("Caption under photo (optional)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Clarity & Detail Enhancement Controls
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Tune, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Clarity, Detail & Dithering", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { expandClarity = !expandClarity }) {
                            Text(if (expandClarity) "Hide" else "Show")
                            Icon(
                                if (expandClarity) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }

                    AnimatedVisibility(visible = expandClarity) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("HD Dithering Engine", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PhotoDitherMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = settings.ditherMode == mode,
                                        onClick = { viewModel.updateSettings(settings.copy(ditherMode = mode)) },
                                        label = { Text(mode.label) }
                                    )
                                }
                            }
                            Text(settings.ditherMode.subtitle, style = MaterialTheme.typography.bodySmall)

                            PhotoSlider(
                                label = "Local Detail Boost (CLAHE): ${(settings.claheStrength * 100).roundToInt()}%",
                                value = settings.claheStrength,
                                range = 0f..1f,
                                onValueChange = { viewModel.updateSettings(settings.copy(claheStrength = it)) }
                            )
                            PhotoSlider(
                                label = "Edge Sharpen (Unsharp Mask): ${(settings.sharpenAmount * 100).roundToInt()}%",
                                value = settings.sharpenAmount,
                                range = 0f..1.5f,
                                onValueChange = { viewModel.updateSettings(settings.copy(sharpenAmount = it)) }
                            )
                            PhotoSlider(
                                label = "Dot-Gain Gamma (opens midtones): ${String.format("%.2f", settings.gamma)}",
                                value = settings.gamma,
                                range = 0.65f..1.90f,
                                onValueChange = { viewModel.updateSettings(settings.copy(gamma = it)) }
                            )
                            PhotoSlider(
                                label = "Shadow Detail Lift: ${(settings.shadowLift * 100).roundToInt()}%",
                                value = settings.shadowLift,
                                range = 0f..0.6f,
                                onValueChange = { viewModel.updateSettings(settings.copy(shadowLift = it)) }
                            )
                            PhotoSlider(
                                label = "Highlight Protection: ${(settings.highlightProtect * 100).roundToInt()}%",
                                value = settings.highlightProtect,
                                range = 0f..0.5f,
                                onValueChange = { viewModel.updateSettings(settings.copy(highlightProtect = it)) }
                            )
                            PhotoSlider(
                                label = "Contrast: ${String.format("%.2f", settings.contrast)}x",
                                value = settings.contrast,
                                range = 0.6f..1.9f,
                                onValueChange = { viewModel.updateSettings(settings.copy(contrast = it)) }
                            )
                            PhotoSlider(
                                label = "Brightness: ${settings.brightness.roundToInt()}",
                                value = settings.brightness,
                                range = -50f..50f,
                                onValueChange = { viewModel.updateSettings(settings.copy(brightness = it)) }
                            )

                            if (preview != null && connectionState is ConnectionState.Connected) {
                                OutlinedButton(
                                    onClick = { viewModel.print4ModeComparison() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Print 4-Mode Comparison Strip on Paper")
                                }
                            }
                        }
                    }
                }
            }

            // Printhead Heat & Speed Settings
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Thermal Head (Heat ${settings.darknessPercent}% • ${settings.speedMode.label})",
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { expandHardware = !expandHardware }) {
                            Text(if (expandHardware) "Hide" else "Adjust")
                            Icon(
                                if (expandHardware) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }

                    AnimatedVisibility(visible = expandHardware) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PhotoSlider(
                                label = "Print Darkness / Heat Energy: ${settings.darknessPercent}%",
                                value = settings.darknessPercent.toFloat(),
                                range = 15f..100f,
                                onValueChange = { viewModel.updateSettings(settings.copy(darknessPercent = it.roundToInt())) }
                            )
                            Text("Print Speed (Slower = Sharper Dots)", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PrintSpeedMode.entries.forEach { spd ->
                                    FilterChip(
                                        selected = settings.speedMode == spd,
                                        onClick = {
                                            viewModel.updateSettings(
                                                settings.copy(speedMode = spd, lineDelayMs = spd.defaultDelayMs)
                                            )
                                        },
                                        label = { Text(spd.label) }
                                    )
                                }
                            }
                            Text("Paper Width", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PaperWidth.entries.forEach { pw ->
                                    FilterChip(
                                        selected = settings.paperWidth == pw,
                                        onClick = { viewModel.updateSettings(settings.copy(paperWidth = pw)) },
                                        label = { Text(pw.label) }
                                    )
                                }
                            }
                            PhotoSlider(
                                label = "Feed Paper After Print: ${settings.feedAfterLines} lines",
                                value = settings.feedAfterLines.toFloat(),
                                range = 0f..140f,
                                onValueChange = { viewModel.updateSettings(settings.copy(feedAfterLines = it.roundToInt())) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPrinterSheet) {
        PhotoPrinterSheet(
            connectionState = connectionState,
            isScanning = isScanning,
            discovered = discovered,
            settings = settings,
            hasPhoto = preview != null,
            onDismiss = { showPrinterSheet = false },
            onScan = {
                if (viewModel.printerManager.hasBlePermissions()) {
                    viewModel.printerManager.startScan()
                } else {
                    permissionLauncher.launch(viewModel.printerManager.requiredPermissions())
                }
            },
            onConnect = { viewModel.printerManager.connect(it) },
            onDisconnect = { viewModel.printerManager.disconnect() },
            onSettingsChange = { viewModel.updateSettings(it) },
            onFeedPaper = { viewModel.printerManager.feedPaper(settings) },
            onPrintComparisonStrip = { viewModel.print4ModeComparison() }
        )
    }
}

@Composable
private fun PhotoSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}
