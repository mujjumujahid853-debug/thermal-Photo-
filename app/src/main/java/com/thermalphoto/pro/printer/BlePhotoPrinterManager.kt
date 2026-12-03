package com.thermalphoto.pro.printer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.thermalphoto.pro.model.ConnectionState
import com.thermalphoto.pro.model.DiscoveredPrinter
import com.thermalphoto.pro.model.PhotoPrintSettings
import com.thermalphoto.pro.model.PrintJobProgress
import com.thermalphoto.pro.model.ProcessedPhotoResult
import com.thermalphoto.pro.model.ProtocolType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class BlePhotoPrinterManager(private val context: Context) {

    companion object {
        private fun uuid16(shortHex: String): UUID =
            UUID.fromString("0000$shortHex-0000-1000-8000-00805F9B34FB")

        val CAT_SERVICE_AF30: UUID = uuid16("AF30")
        val CAT_SERVICE_AE30: UUID = uuid16("AE30")
        val CAT_WRITE_AE01: UUID = uuid16("AE01")
        val CAT_WRITE_AE3B: UUID = uuid16("AE3B")
        val CAT_NOTIFY_AE02: UUID = uuid16("AE02")
        val CCCD_UUID: UUID = uuid16("2902")

        val UART_SERVICE_FFE0: UUID = uuid16("FFE0")
        val UART_CHAR_FFE1: UUID = uuid16("FFE1")
        val UART_SERVICE_AE00: UUID = uuid16("AE00")
        val ISSC_SERVICE: UUID = UUID.fromString("49535343-FE7D-4AE5-8FA9-9FAFD205E455")
        val ISSC_WRITE_CHAR: UUID = UUID.fromString("49535343-8841-43F4-A8D4-ECBE34729BB3")
        val NORDIC_UART_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val NORDIC_UART_RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")

        private val CAT_NAME_PREFIXES = listOf(
            "SC03", "SC04", "GB01", "GB02", "GB03", "GT01", "MX05", "MX06", "MX10", "MX11", "X6H", "PD01", "IP", "CAT"
        )
    }

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val scope = CoroutineScope(Dispatchers.IO)

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _discoveredPrinters = MutableStateFlow<List<DiscoveredPrinter>>(emptyList())
    val discoveredPrinters: StateFlow<List<DiscoveredPrinter>> = _discoveredPrinters.asStateFlow()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _printProgress = MutableStateFlow(PrintJobProgress())
    val printProgress: StateFlow<PrintJobProgress> = _printProgress.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var negotiatedMtu: Int = 23
    private var detectedProtocol: ProtocolType = ProtocolType.CAT_PRINTER
    private var printJob: Job? = null
    private var scanStopJob: Job? = null
    private var pendingWriteAck: CompletableDeferred<Boolean>? = null
    @Volatile
    private var flowPaused: Boolean = false

    fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun hasBlePermissions(): Boolean {
        return requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(durationMs: Long = 12_000L) {
        if (!hasBlePermissions()) {
            _connectionState.value = ConnectionState.Error("Bluetooth permission is required.")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = ConnectionState.Error("Turn on Bluetooth first.")
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            _connectionState.value = ConnectionState.Error("BLE scanner unavailable.")
            return
        }

        stopScan()
        _discoveredPrinters.value = emptyList()
        _isScanning.value = true

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(null, settings, scanCallback)
        scanStopJob = scope.launch {
            delay(durationMs)
            stopScan()
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanStopJob?.cancel()
        scanStopJob = null
        if (_isScanning.value && hasBlePermissions()) {
            try {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
            } catch (_: Exception) {
            }
        }
        _isScanning.value = false
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = result.scanRecord?.deviceName ?: device.name ?: "Unnamed BLE Device"
            val likely = inferLikelyProtocol(name, result)
            val entry = DiscoveredPrinter(name, device.address, result.rssi, likely)

            val current = _discoveredPrinters.value.toMutableList()
            val idx = current.indexOfFirst { it.address == entry.address }
            if (idx >= 0) current[idx] = entry else current.add(entry)
            current.sortWith(
                compareByDescending<DiscoveredPrinter> { it.likelyProtocol != ProtocolType.AUTO }
                    .thenByDescending { it.rssi }
            )
            _discoveredPrinters.value = current
        }
    }

    private fun inferLikelyProtocol(name: String, result: ScanResult): ProtocolType {
        val upper = name.uppercase()
        val uuids = result.scanRecord?.serviceUuids?.map { it.uuid } ?: emptyList()
        if (uuids.contains(CAT_SERVICE_AF30) || uuids.contains(CAT_SERVICE_AE30) ||
            CAT_NAME_PREFIXES.any { upper.startsWith(it) }
        ) {
            return ProtocolType.CAT_PRINTER
        }
        if (uuids.contains(UART_SERVICE_FFE0) || uuids.contains(ISSC_SERVICE) ||
            uuids.contains(NORDIC_UART_SERVICE) || upper.contains("PRINT")
        ) {
            return ProtocolType.ESC_POS_BLE
        }
        return ProtocolType.AUTO
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        if (!hasBlePermissions()) {
            _connectionState.value = ConnectionState.Error("Bluetooth permission is required.")
            return
        }
        val adapter = bluetoothAdapter ?: return
        stopScan()
        disconnect()

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            _connectionState.value = ConnectionState.Error("Invalid Bluetooth address.")
            return
        }

        _connectionState.value = ConnectionState.Connecting(device.name ?: address)
        negotiatedMtu = 23
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        printJob?.cancel()
        printJob = null
        flowPaused = false
        pendingWriteAck?.cancel()
        pendingWriteAck = null
        writeCharacteristic = null
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
        if (_connectionState.value !is ConnectionState.Error) {
            _connectionState.value = ConnectionState.Disconnected
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS && newState != BluetoothProfile.STATE_CONNECTED) {
                writeCharacteristic = null
                _connectionState.value = ConnectionState.Error("Connection failed (GATT $status).")
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.requestMtu(247)
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                writeCharacteristic = null
                _connectionState.value = ConnectionState.Disconnected
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                negotiatedMtu = mtu
                val current = _connectionState.value
                if (current is ConnectionState.Connected) {
                    _connectionState.value = current.copy(mtu = mtu)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = ConnectionState.Error("Service discovery failed ($status).")
                return
            }
            val resolved = resolvePrinterCharacteristic(gatt) ?: run {
                _connectionState.value = ConnectionState.Error("No writable printer characteristic found.")
                return
            }

            writeCharacteristic = resolved.characteristic
            detectedProtocol = resolved.protocol

            resolved.notifyChar?.let { notify ->
                try {
                    gatt.setCharacteristicNotification(notify, true)
                    notify.getDescriptor(CCCD_UUID)?.let { cccd ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        } else {
                            @Suppress("DEPRECATION")
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(cccd)
                        }
                    }
                } catch (_: Exception) {
                }
            }

            val devName = gatt.device?.name ?: gatt.device?.address ?: "Thermal Printer"
            _connectionState.value = ConnectionState.Connected(
                deviceName = devName,
                address = gatt.device?.address.orEmpty(),
                detectedProtocol = resolved.protocol,
                mtu = negotiatedMtu,
                serviceInfo = resolved.info
            )
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            pendingWriteAck?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleNotifyBytes(value)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            characteristic.value?.let { handleNotifyBytes(it) }
        }
    }

    private fun handleNotifyBytes(bytes: ByteArray) {
        if (bytes.size >= 7 && bytes[0] == 0x51.toByte() && bytes[1] == 0x78.toByte() &&
            bytes[2] == 0xAE.toByte()
        ) {
            flowPaused = (bytes[6].toInt() and 0xFF) == 0x10
        }
    }

    private data class ResolvedChar(
        val characteristic: BluetoothGattCharacteristic,
        val notifyChar: BluetoothGattCharacteristic?,
        val protocol: ProtocolType,
        val info: String
    )

    private fun resolvePrinterCharacteristic(gatt: BluetoothGatt): ResolvedChar? {
        val services = gatt.services ?: return null
        for (svc in services) {
            if (svc.uuid == CAT_SERVICE_AF30 || svc.uuid == CAT_SERVICE_AE30) {
                val write = svc.getCharacteristic(CAT_WRITE_AE01)
                    ?: svc.getCharacteristic(CAT_WRITE_AE3B)
                    ?: svc.characteristics.firstOrNull { isWritable(it) }
                if (write != null) {
                    return ResolvedChar(
                        write,
                        svc.getCharacteristic(CAT_NOTIFY_AE02),
                        ProtocolType.CAT_PRINTER,
                        "${shortUuid(svc.uuid)} / ${shortUuid(write.uuid)}"
                    )
                }
            }
        }
        val uartOrder = listOf(
            UART_SERVICE_FFE0 to UART_CHAR_FFE1,
            ISSC_SERVICE to ISSC_WRITE_CHAR,
            NORDIC_UART_SERVICE to NORDIC_UART_RX,
            UART_SERVICE_AE00 to CAT_WRITE_AE01
        )
        for ((svcUuid, charUuid) in uartOrder) {
            val svc = services.firstOrNull { it.uuid == svcUuid } ?: continue
            val write = svc.getCharacteristic(charUuid) ?: svc.characteristics.firstOrNull { isWritable(it) }
            if (write != null) {
                val proto = if (svcUuid == UART_SERVICE_AE00) ProtocolType.CAT_PRINTER else ProtocolType.ESC_POS_BLE
                return ResolvedChar(write, null, proto, "${shortUuid(svc.uuid)} / ${shortUuid(write.uuid)}")
            }
        }
        val genericGap = uuid16("1800")
        val genericGatt = uuid16("1801")
        for (svc in services) {
            if (svc.uuid == genericGap || svc.uuid == genericGatt) continue
            val write = svc.characteristics.firstOrNull { isWritable(it) }
            if (write != null) {
                return ResolvedChar(write, null, ProtocolType.CAT_PRINTER, "${shortUuid(svc.uuid)} / ${shortUuid(write.uuid)}")
            }
        }
        return null
    }

    private fun isWritable(char: BluetoothGattCharacteristic): Boolean {
        val props = char.properties
        return (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 ||
            (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
    }

    private fun shortUuid(uuid: UUID): String {
        val s = uuid.toString().uppercase()
        return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805F9B34FB")) {
            "0x" + s.substring(4, 8)
        } else s.take(8)
    }

    fun effectiveProtocol(settings: PhotoPrintSettings): ProtocolType {
        return when (settings.protocolOverride) {
            ProtocolType.AUTO -> detectedProtocol
            else -> settings.protocolOverride
        }
    }

    fun feedPaper(settings: PhotoPrintSettings, steps: Int = 60) {
        val activeGatt = gatt ?: return
        val activeChar = writeCharacteristic ?: return
        val pkt = if (effectiveProtocol(settings) == ProtocolType.CAT_PRINTER) {
            CatPhotoProtocol.feedPaperPacket(steps)
        } else {
            EscPosPhotoProtocol.feedPaperPacket(steps)
        }
        printJob?.cancel()
        printJob = scope.launch {
            try {
                _printProgress.value = PrintJobProgress(active = true, totalBytes = 1, statusText = "Feeding paper...")
                writeChunked(activeGatt, activeChar, pkt, settings)
                _printProgress.value = PrintJobProgress(active = false, statusText = "Paper fed")
            } catch (e: Exception) {
                _printProgress.value = PrintJobProgress(active = false, statusText = "Feed error: ${e.message}")
            }
        }
    }

    fun printPhoto(image: ProcessedPhotoResult, settings: PhotoPrintSettings) {
        val activeGatt = gatt
        val activeChar = writeCharacteristic
        if (activeGatt == null || activeChar == null) {
            _printProgress.value = PrintJobProgress(active = false, statusText = "Connect sc03h-BBFE first.")
            return
        }

        printJob?.cancel()
        printJob = scope.launch {
            val proto = effectiveProtocol(settings)
            val packets = if (proto == ProtocolType.ESC_POS_BLE) {
                EscPosPhotoProtocol.buildPrintPackets(image, settings)
            } else {
                CatPhotoProtocol.buildPrintPackets(image, settings)
            }
            val totalBytes = packets.sumOf { it.size }
            var sentBytes = 0

            try {
                _printProgress.value = PrintJobProgress(
                    active = true,
                    sentBytes = 0,
                    totalBytes = totalBytes,
                    statusText = "Printing HD photo (${settings.speedMode.label})..."
                )
                for (pkt in packets) {
                    writeChunked(activeGatt, activeChar, pkt, settings)
                    sentBytes += pkt.size
                    _printProgress.value = PrintJobProgress(
                        active = true,
                        sentBytes = sentBytes,
                        totalBytes = totalBytes,
                        statusText = "Printing HD photo (${(sentBytes * 100 / totalBytes.coerceAtLeast(1))}%)..."
                    )
                }
                _printProgress.value = PrintJobProgress(
                    active = false,
                    sentBytes = totalBytes,
                    totalBytes = totalBytes,
                    statusText = "Photo printed!"
                )
            } catch (_: CancellationException) {
                _printProgress.value = PrintJobProgress(active = false, statusText = "Print cancelled.")
            } catch (e: Exception) {
                _printProgress.value = PrintJobProgress(active = false, statusText = "Print failed: ${e.message}")
            }
        }
    }

    fun cancelPrint() {
        printJob?.cancel()
        printJob = null
        _printProgress.value = PrintJobProgress(active = false, statusText = "Print cancelled.")
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeChunked(
        activeGatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        packet: ByteArray,
        settings: PhotoPrintSettings
    ) {
        val maxPayloadByMtu = (negotiatedMtu - 3).coerceAtLeast(20)
        val chunkSize = settings.packetChunkBytes.coerceIn(20, maxPayloadByMtu)
        val writeNoResp =
            (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val writeType = if (writeNoResp) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        var offset = 0
        while (offset < packet.size) {
            var pauseWaitMs = 0L
            while (flowPaused && pauseWaitMs < 4000L) {
                delay(40L)
                pauseWaitMs += 40L
            }
            if (pauseWaitMs >= 4000L) flowPaused = false

            val end = minOf(offset + chunkSize, packet.size)
            val chunk = packet.copyOfRange(offset, end)
            val deferred = if (!writeNoResp) CompletableDeferred<Boolean>() else null
            pendingWriteAck = deferred

            val initiated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activeGatt.writeCharacteristic(characteristic, chunk, writeType) ==
                    android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.writeType = writeType
                @Suppress("DEPRECATION")
                characteristic.value = chunk
                @Suppress("DEPRECATION")
                activeGatt.writeCharacteristic(characteristic)
            }

            if (!initiated) {
                delay(25L)
                val retry = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    activeGatt.writeCharacteristic(characteristic, chunk, writeType) ==
                        android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    activeGatt.writeCharacteristic(characteristic)
                }
                if (!retry) throw IllegalStateException("BLE write rejected")
            }

            if (deferred != null) {
                withTimeoutOrNull(1500L) { deferred.await() }
                pendingWriteAck = null
            }
            delay(settings.lineDelayMs.toLong().coerceIn(4L, 80L))
            offset = end
        }
    }
}
