package com.example.ledcontrol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Minimal BLE central for the LED controller.
 * Service 0000a950 / write 0000a951 / notify 0000a953 (falls back to FFE0 or Nordic UART).
 */
@SuppressLint("MissingPermission")
class BleManager(private val app: Context, private val scope: CoroutineScope) {

    private val btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private fun main(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }

    private val conns = ConcurrentHashMap<String, Conn>()

    val scanResults: SnapshotStateMap<String, ScannedDevice> = mutableStateMapOf()
    var scanning by mutableStateOf(false)
        private set
    val connections: SnapshotStateMap<String, ConnectionInfo> = mutableStateMapOf()
    var error by mutableStateOf<String?>(null)
    val notifications = MutableSharedFlow<String>(extraBufferCapacity = 128)

    data class ScannedDevice(val address: String, val name: String, val rssi: Int)
    data class ConnectionInfo(val address: String, val name: String, val status: ConnStatus, val note: String = "")
    enum class ConnStatus { CONNECTING, CONNECTED, READY }

    val isEnabled: Boolean get() = try { adapter?.isEnabled == true } catch (e: SecurityException) { false }
    val readyCount: Int get() = connections.values.count { it.status == ConnStatus.READY }

    private class Conn(
        val address: String,
        val name: String,
        val device: BluetoothDevice,
        var retries: Int
    ) {
        @Volatile var gatt: BluetoothGatt? = null
        @Volatile var writeChar: BluetoothGattCharacteristic? = null
        @Volatile var notifyChar: BluetoothGattCharacteristic? = null
        @Volatile var ready = false
        @Volatile var manual = false
        @Volatile var notifyStarted = false
        @Volatile var pendingWrite: CompletableDeferred<Boolean>? = null
        val writeMutex = Mutex()
    }

    // ---------------------------------------------------------------- scanning

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val dev = result.device ?: return
            val addr = dev.address ?: return
            val name = try { result.scanRecord?.deviceName ?: dev.name } catch (e: SecurityException) { null } ?: ""
            main {
                val prev = scanResults[addr]
                if (prev == null || (name.isNotEmpty() && prev.name.isEmpty())) {
                    scanResults[addr] = ScannedDevice(addr, name, result.rssi)
                } else if (prev.rssi != result.rssi) {
                    scanResults[addr] = prev.copy(rssi = result.rssi)
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main {
                scanning = false
                error = "BLE scan failed (code $errorCode)"
            }
        }
    }

    fun startScan() {
        if (scanning) return
        if (!isEnabled) { error = "Bluetooth is turned off"; return }
        val scanner = try { adapter?.bluetoothLeScanner } catch (e: SecurityException) { null }
        if (scanner == null) { error = "Bluetooth scanner unavailable"; return }
        scanResults.clear()
        try {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, scanCallback)
            scanning = true
            scope.launch {
                delay(12_000)
                if (scanning) stopScan()
            }
        } catch (e: Exception) {
            error = "Scan failed: ${e.message}"
        }
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCallback) } catch (e: Exception) { }
    }

    // ---------------------------------------------------------------- connection

    fun connect(address: String, name: String) {
        if (conns.containsKey(address)) return
        val dev = try { adapter?.getRemoteDevice(address) } catch (e: Exception) { null } ?: return
        val conn = Conn(address, name.ifBlank { address }, dev, 3)
        conns[address] = conn
        connections[address] = ConnectionInfo(address, conn.name, ConnStatus.CONNECTING)
        openGatt(conn)
    }

    private fun openGatt(conn: Conn) {
        val gatt = try {
            conn.device.connectGatt(app, false, gattCallback(conn), BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) { null }
        if (gatt == null) { fail(conn, "Could not open GATT connection"); return }
        conn.gatt = gatt
        scope.launch {
            delay(12_000)
            if (conns[conn.address] === conn && !conn.ready && connections[conn.address]?.status == ConnStatus.CONNECTING) {
                fail(conn, "Connection timed out")
            }
        }
    }

    fun disconnect(address: String) {
        val conn = conns.remove(address) ?: return
        conn.manual = true
        conn.ready = false
        val g = conn.gatt
        conn.gatt = null
        runCatching { g?.disconnect() }
        runCatching { g?.close() }
        main { connections.remove(address) }
    }

    fun closeAll() {
        stopScan()
        conns.keys.toList().forEach { disconnect(it) }
    }

    private fun fail(conn: Conn, message: String) {
        conn.manual = true
        conn.ready = false
        val g = conn.gatt
        conn.gatt = null
        runCatching { g?.disconnect() }
        runCatching { g?.close() }
        if (conns[conn.address] === conn) conns.remove(conn.address)
        main {
            connections.remove(conn.address)
            error = "${conn.name}: $message"
        }
    }

    private fun gattCallback(conn: Conn) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                main {
                    if (conns[conn.address] === conn) connections[conn.address] =
                        ConnectionInfo(conn.address, conn.name, ConnStatus.CONNECTED)
                }
                runCatching { gatt.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                conn.ready = false
                conn.notifyStarted = false
                runCatching { gatt.close() }
                if (conn.gatt === gatt) conn.gatt = null
                if (conns[conn.address] !== conn) return
                if (conn.manual || conn.retries <= 0) {
                    conns.remove(conn.address)
                    main { connections.remove(conn.address) }
                } else {
                    conn.retries--
                    main {
                        if (conns[conn.address] === conn) connections[conn.address] =
                            ConnectionInfo(conn.address, conn.name, ConnStatus.CONNECTING, "Reconnecting…")
                    }
                    scope.launch {
                        delay(1000)
                        if (conns[conn.address] === conn && !conn.manual) openGatt(conn)
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { fail(conn, "Service discovery failed ($status)"); return }
            val services = gatt.services ?: emptyList()
            val preferredKeys = listOf("a950", "ffe0", "6e400001")
            val service = preferredKeys.firstNotNullOfOrNull { key ->
                services.firstOrNull { s ->
                    s.uuid.toString().lowercase().contains(key) && s.characteristics.any { isWritable(it) }
                }
            } ?: services.firstOrNull { s -> s.characteristics.any { isWritable(it) } }
                ?: services.firstOrNull()
            if (service == null) { fail(conn, "No BLE service found"); return }
            val chars = service.characteristics
            conn.writeChar = chars.firstOrNull { it.uuid.toString().lowercase().contains("a951") && isWritable(it) }
                ?: chars.firstOrNull { isWritable(it) }
            conn.notifyChar = chars.firstOrNull { it.uuid.toString().lowercase().contains("a953") && isNotifiable(it) }
                ?: chars.firstOrNull { isNotifiable(it) }
            if (conn.writeChar == null) { fail(conn, "No writable characteristic found"); return }

            val mtuRequested = runCatching { gatt.requestMtu(185) }.getOrDefault(false)
            if (!mtuRequested) enableNotify(conn)
            // Fallback in case onMtuChanged never arrives on this phone/device.
            scope.launch {
                delay(1500)
                if (conns[conn.address] === conn && !conn.notifyStarted) enableNotify(conn)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            enableNotify(conn)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            onReady(conn)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            conn.pendingWrite?.complete(status == BluetoothGatt.GATT_SUCCESS)
            conn.pendingWrite = null
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            emitNotify(conn, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val v = characteristic.value ?: return
            emitNotify(conn, v)
        }
    }

    private fun isWritable(c: BluetoothGattCharacteristic): Boolean =
        (c.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0

    private fun isNotifiable(c: BluetoothGattCharacteristic): Boolean =
        (c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0

    private fun emitNotify(conn: Conn, value: ByteArray) {
        val hex = value.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        notifications.tryEmit(hex)
    }

    private fun enableNotify(conn: Conn) {
        if (conn.notifyStarted) return
        conn.notifyStarted = true
        val gatt = conn.gatt ?: return
        val ch = conn.notifyChar
        if (ch == null) { onReady(conn); return }
        try {
            gatt.setCharacteristicNotification(ch, true)
            val cccd = ch.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            if (cccd != null) {
                val started = if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
                if (!started) onReady(conn)
            } else {
                onReady(conn)
            }
        } catch (e: Exception) {
            onReady(conn)
        }
    }

    private fun onReady(conn: Conn) {
        if (conn.ready || conns[conn.address] !== conn) return
        conn.ready = true
        main {
            if (conns[conn.address] === conn) connections[conn.address] =
                ConnectionInfo(conn.address, conn.name, ConnStatus.READY)
        }
        // Ask the device for its current state (battery, mode, colors...).
        scope.launch {
            delay(200)
            sendTo(conn, Proto.getStateFrame())
        }
    }

    // ---------------------------------------------------------------- writing

    /** Send to every ready (fully set up) connection. Frames longer than 100 bytes are split. */
    fun broadcast(hex: String) {
        conns.values.filter { it.ready }.forEach { c ->
            scope.launch { sendTo(c, hex) }
        }
    }

    private suspend fun sendTo(conn: Conn, hex: String) {
        if (!conn.ready) return
        conn.writeMutex.withLock {
            for (chunk in hex.chunked(200)) {
                val gatt = conn.gatt ?: return
                val ch = conn.writeChar ?: return
                val bytes = ByteArray(chunk.length / 2) { i -> chunk.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
                val type = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                else
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                val ok = writeChunk(conn, gatt, ch, bytes, type)
                if (!ok) return
                delay(15)
            }
        }
    }

    private suspend fun writeChunk(
        conn: Conn,
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        bytes: ByteArray,
        type: Int
    ): Boolean {
        if (type == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
            val started = withContext(Dispatchers.Main) {
                try {
                    if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(ch, bytes, type) == BluetoothStatusCodes.SUCCESS
                    else {
                        @Suppress("DEPRECATION")
                        ch.value = bytes
                        @Suppress("DEPRECATION")
                        ch.writeType = type
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(ch)
                    }
                } catch (e: Exception) { false }
            }
            if (started) delay(25)
            return started
        }
        val deferred = CompletableDeferred<Boolean>()
        val started = withContext(Dispatchers.Main) {
            try {
                conn.pendingWrite = deferred
                val ok = if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(ch, bytes, type) == BluetoothStatusCodes.SUCCESS
                else {
                    @Suppress("DEPRECATION")
                    ch.value = bytes
                    @Suppress("DEPRECATION")
                    ch.writeType = type
                    @Suppress("DEPRECATION")
                    gatt.writeCharacteristic(ch)
                }
                if (!ok) conn.pendingWrite = null
                ok
            } catch (e: Exception) {
                conn.pendingWrite = null
                false
            }
        }
        if (!started) return false
        return withTimeoutOrNull(2000) { deferred.await() } ?: false
    }
}
