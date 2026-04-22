package ru.whstock.app.core.scanner

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Опциональный ввод со сканера по USB CDC (serial).
 * Подключается к первому найденному CDC-устройству; строки разделяются \\r, \\n или \\r\\n.
 */
class UsbSerialScanManager(
    private val appContext: Context,
    private val baudRate: Int,
    private val onLine: (String) -> Unit
) {
    private val usbManager get() = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private var connection: android.hardware.usb.UsbDeviceConnection? = null
    private var port: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private val lineBuffer = StringBuilder()
    private var receiverRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val usbPermissionAction = "${appContext.packageName}.USB_SERIAL_PERMISSION"

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != usbPermissionAction) return
            synchronized(this@UsbSerialScanManager) {
                val device: UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && device != null) {
                    openDevice(device)
                }
            }
        }
    }

    private val dataListener = object : SerialInputOutputManager.Listener {
        override fun onNewData(data: ByteArray) {
            if (data.isEmpty()) return
            val chunk = String(data, StandardCharsets.UTF_8)
            for (ch in chunk) {
                when (ch) {
                    '\r', '\n' -> flushLineIfAny()
                    else -> lineBuffer.append(ch)
                }
            }
        }

        override fun onRunError(e: Exception) {
            Log.e(TAG, "USB-serial read/write", e)
        }
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager).firstOrNull() ?: run {
                Log.w(TAG, "USB-serial: CDC-устройство не найдено")
                return@launch
            }
            val device = driver.device
            if (!usbManager.hasPermission(device)) {
                registerPermissionReceiver()
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
                val pi = PendingIntent.getBroadcast(appContext, 0, Intent(usbPermissionAction), flags)
                usbManager.requestPermission(device, pi)
                return@launch
            }
            openDevice(device)
        }
    }

    private fun registerPermissionReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(usbPermissionAction)
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(permissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(permissionReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun openDevice(device: UsbDevice) {
        synchronized(this) {
            stopIoOnly()
            val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
                ?: UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
                    .firstOrNull { it.device.deviceId == device.deviceId } ?: return
            val conn = usbManager.openDevice(driver.device) ?: run {
                Log.e(TAG, "USB-serial: не удалось openDevice")
                return
            }
            val p = driver.ports.firstOrNull() ?: run {
                conn.close()
                Log.e(TAG, "USB-serial: нет порта")
                return
            }
            try {
                p.open(conn)
                p.setParameters(
                    baudRate,
                    8,
                    UsbSerialPort.STOPBITS_1,
                    UsbSerialPort.PARITY_NONE
                )
            } catch (e: Exception) {
                Log.e(TAG, "USB-serial: setParameters", e)
                try {
                    p.close()
                } catch (_: Exception) {}
                conn.close()
                return
            }
            connection = conn
            port = p
            ioManager = SerialInputOutputManager(p, dataListener).also { it.start() }
            Log.i(TAG, "USB-serial: открыто ${device.deviceName} @ $baudRate")
        }
    }

    private fun flushLineIfAny() {
        val line = lineBuffer.toString().trim()
        lineBuffer.setLength(0)
        if (line.isNotBlank()) {
            val deliver = line
            mainHandler.post { onLine(deliver) }
        }
    }

    private fun stopIoOnly() {
        try {
            ioManager?.stop()
        } catch (_: Exception) {}
        ioManager = null
        try {
            port?.close()
        } catch (_: Exception) {}
        port = null
        try {
            connection?.close()
        } catch (_: Exception) {}
        connection = null
    }

    fun stop() {
        synchronized(this) {
            stopIoOnly()
            if (receiverRegistered) {
                try {
                    appContext.unregisterReceiver(permissionReceiver)
                } catch (_: Exception) {}
                receiverRegistered = false
            }
        }
    }

    companion object {
        private const val TAG = "UsbSerialScan"
    }
}
