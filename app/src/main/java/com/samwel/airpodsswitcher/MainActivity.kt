package com.samwel.airpodsswitcher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.lang.reflect.Method

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var a2dpProxy: BluetoothA2dp? = null
    private val httpClient = OkHttpClient()
    private val handler = Handler(Looper.getMainLooper())

    // Badilisha na URL yako halisi ya Firebase Realtime Database ikihitajika
    private val firebaseUrl = "https://airpodsswitcher-default-rtdb.firebaseio.com/airpods/active_device.json"

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.all { it }
        tvStatus.text = if (granted) {
            "Status: Ruhusa za Bluetooth zimekubaliwa"
        } else {
            "Status: Baadhi ya ruhusa za Bluetooth zimekataliwa"
        }
        initBluetoothProfile()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        val btnConnect: Button = findViewById(R.id.btnConnect)
        val btnDisconnect: Button = findViewById(R.id.btnDisconnect)
        val btnSync: Button = findViewById(R.id.btnSync)

        val manager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = manager?.adapter

        requestBluetoothPermissionsIfNeeded()

        btnConnect.setOnClickListener {
            val target = findAirPodsDevice()
            if (target == null) {
                tvStatus.text = "Status: Hakuna AirPods zilizopatikana kwenye paired devices"
            } else {
                connectA2dp(target)
                syncActiveDevice("Simu_A_connect")
            }
        }

        btnDisconnect.setOnClickListener {
            val target = findAirPodsDevice()
            if (target == null) {
                tvStatus.text = "Status: Hakuna AirPods zilizopatikana kwenye paired devices"
            } else {
                disconnectA2dp(target)
                syncActiveDevice("none")
            }
        }

        btnSync.setOnClickListener {
            syncActiveDevice("ping")
        }
    }

    private fun requestBluetoothPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }

        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            initBluetoothProfile()
        }
    }

    @SuppressLint("MissingPermission")
    private fun initBluetoothProfile() {
        val adapter = bluetoothAdapter ?: run {
            tvStatus.text = "Status: Bluetooth haipatikani kwenye kifaa hiki"
            return
        }
        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.A2DP) {
                    a2dpProxy = proxy as BluetoothA2dp
                    tvStatus.text = "Status: A2DP proxy tayari"
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                if (profile == BluetoothProfile.A2DP) {
                    a2dpProxy = null
                }
            }
        }, BluetoothProfile.A2DP)
    }

    @SuppressLint("MissingPermission")
    private fun findAirPodsDevice(): BluetoothDevice? {
        val adapter = bluetoothAdapter ?: return null
        val bonded = try {
            adapter.bondedDevices
        } catch (_: SecurityException) {
            null
        } ?: return null

        return bonded.firstOrNull { device ->
            val name = device.name ?: ""
            name.contains("AirPods", ignoreCase = true)
        } ?: bonded.firstOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun connectA2dp(device: BluetoothDevice) {
        val proxy = a2dpProxy ?: run {
            tvStatus.text = "Status: A2DP proxy bado haijaunganishwa"
            return
        }
        try {
            val connectMethod: Method = BluetoothA2dp::class.java.getMethod("connect", BluetoothDevice::class.java)
            connectMethod.invoke(proxy, device)
            tvStatus.text = "Status: Ina-connect kwa ${device.name ?: device.address}..."
        } catch (e: Exception) {
            tvStatus.text = "Force connect imeshindikana: ${e.message}"
        }
    }

    @SuppressLint("MissingPermission")
    private fun disconnectA2dp(device: BluetoothDevice) {
        val proxy = a2dpProxy ?: run {
            tvStatus.text = "Status: A2DP proxy bado haijaunganishwa"
            return
        }
        try {
            val disconnectMethod: Method = BluetoothA2dp::class.java.getMethod("disconnect", BluetoothDevice::class.java)
            disconnectMethod.invoke(proxy, device)
            tvStatus.text = "Status: Ime-disconnect kutoka ${device.name ?: device.address}"
        } catch (e: Exception) {
            tvStatus.text = "Disconnect imeshindikana: ${e.message}"
        }
    }

    private fun syncActiveDevice(value: String) {
        if (firebaseUrl.contains("YOUR-PROJECT")) {
            tvStatus.text = "Status: Weka URL halisi ya Firebase kwanza"
            return
        }
        val body = "\"$value\"".toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(firebaseUrl)
            .put(body)
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post { tvStatus.text = "Sync imefeli: ${e.message}" }
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
                handler.post { tvStatus.text = "Status: Sync imetumwa ($value)" }
            }
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        a2dpProxy?.let { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.A2DP, it) }
    }
}
