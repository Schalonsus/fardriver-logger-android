package de.fardriver.logger

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.util.Log
import java.util.UUID

/**
 * Eine BLE-Verbindung mit automatischem Wiederverbinden.
 * Ablauf: verbinden -> Dienste suchen -> Notify einschalten -> onReady.
 */
@SuppressLint("MissingPermission")
class BleLink(
    private val ctx: Context,
    val tag: String,
    private val handler: Handler,
    private val service: UUID,
    private val notifyChar: UUID,
    private val writeChar: UUID,
    private val onData: (ByteArray) -> Unit,
    private val onReady: () -> Unit
) {
    companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        fun uuid16(x: Int): UUID = UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", x))
    }

    enum class State { IDLE, CONNECTING, DISCOVERING, READY, WAITING }

    @Volatile var state = State.IDLE; private set
    @Volatile var detail = ""; private set
    @Volatile var rssi = 0; private set
    private var mac: String? = null
    private var gatt: BluetoothGatt? = null
    private var wChar: BluetoothGattCharacteristic? = null
    private var wanted = false
    private var attempt = 0
    private val timeout = Runnable {
        if (state == State.CONNECTING || state == State.DISCOVERING) {
            Log.w(tag, "Timeout"); detail = "Zeitüberschreitung"; drop(); scheduleReconnect()
        }
    }
    private val rssiPoll = object : Runnable {
        override fun run() { if (state == State.READY) { try { gatt?.readRemoteRssi() } catch (_: Exception) {}; handler.postDelayed(this, 5000) } }
    }

    fun start(address: String) {
        handler.post {
            wanted = true; mac = address; attempt = 0
            connect()
        }
    }

    fun stop() {
        handler.post {
            wanted = false
            handler.removeCallbacks(timeout); handler.removeCallbacks(reconnect)
            drop(); state = State.IDLE; detail = ""
        }
    }

    private val reconnect = Runnable { if (wanted) connect() }

    private fun scheduleReconnect() {
        if (!wanted) { state = State.IDLE; return }
        state = State.WAITING
        val delay = (1000L * (1 shl attempt.coerceAtMost(4))).coerceAtMost(10_000L)
        attempt++
        handler.removeCallbacks(reconnect)
        handler.postDelayed(reconnect, delay)
    }

    private fun drop() {
        val g = gatt; gatt = null; wChar = null
        try { g?.disconnect() } catch (_: Exception) {}
        try { g?.close() } catch (_: Exception) {}
    }

    private fun connect() {
        val a = mac ?: return
        drop()
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val ad = bm.adapter
        if (ad == null || !ad.isEnabled) { detail = "Bluetooth aus"; scheduleReconnect(); return }
        val dev: BluetoothDevice = try { ad.getRemoteDevice(a) } catch (e: Exception) { detail = "Ungültige Adresse"; return }
        state = State.CONNECTING; detail = "verbinde …"
        handler.removeCallbacks(timeout); handler.postDelayed(timeout, 15_000)
        gatt = try {
            dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) { detail = "Fehler: ${e.message}"; null }
        if (gatt == null) scheduleReconnect()
    }

    fun write(data: ByteArray) {
        handler.post {
            val g = gatt ?: return@post
            val c = wChar ?: return@post
            val type = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeCharacteristic(c, data, type)
                } else {
                    @Suppress("DEPRECATION")
                    run { c.writeType = type; c.value = data; g.writeCharacteristic(c) }
                }
            } catch (e: Exception) { Log.w(tag, "write: ${e.message}") }
        }
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (g != gatt) { try { g.close() } catch (_: Exception) {}; return@post }
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    state = State.DISCOVERING; detail = "suche Dienste …"
                    try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) } catch (_: Exception) {}
                    handler.postDelayed({ if (g == gatt) g.discoverServices() }, 300)
                } else {
                    detail = if (status != 0) "getrennt (Status $status)" else "getrennt"
                    handler.removeCallbacks(timeout)
                    drop(); scheduleReconnect()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                if (g != gatt) return@post
                val s = g.getService(service)
                val n = s?.getCharacteristic(notifyChar)
                if (n == null) { detail = "Dienst/Characteristic nicht gefunden"; drop(); scheduleReconnect(); return@post }
                wChar = s.getCharacteristic(writeChar) ?: n
                g.setCharacteristicNotification(n, true)
                val d = n.getDescriptor(CCCD)
                if (d == null) { ready(); return@post }
                val v = if ((n.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0)
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(d, v)
                } else {
                    @Suppress("DEPRECATION")
                    d.value = v
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(d)
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            handler.post { if (g == gatt) ready() }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onData(value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val v = c.value ?: return
            onData(v.copyOf())
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, r: Int, status: Int) { if (status == 0) rssi = r }
    }

    private fun ready() {
        if (state == State.READY) return
        handler.removeCallbacks(timeout)
        state = State.READY; detail = "verbunden"; attempt = 0
        handler.postDelayed(rssiPoll, 1000)
        onReady()
    }
}
