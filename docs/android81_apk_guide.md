# Android 8.1 APK Build Guide (H20/M99) — subagent output

Source: subagent `ses_dcd41b6b5ffcVbn3nbXj4ZexEn` (2026-12-01). Read-only/guide content; no changes made to the device.

## Workspace context (observed, read-only)

The workspace already contains `watch-apk/`, `gadgetbridge/`, `m99_reverse_engineering/`, and various reports. The guide below proposes a **new separate watch app project**, without touching existing files. APK installation on the device is treated as an already-resolved external step.

---

## 1) Minimal project structure

### Recommended choices

| Item | Recommendation | Rationale |
|---|---|---|
| Language | **Kotlin** (primary) or Java | Kotlin reduces boilerplate; Java is fine if the team prefers it. Both are OK for API 27. |
| `minSdk` | **27** | Dedicated target Android 8.1/Oreo MR1. Avoids unnecessary compatibility. |
| `targetSdk` | **27** (initial) / 28 max if tested | For a dedicated device/vendor ROM, `targetSdk 27` reduces behavior-change surprises. If raised, verify permissions/background/BLE. |
| `compileSdk` | **34** (or 33) | Enables a modern toolchain; does not change the device runtime. Requires compatible AGP/JDK. |
| AGP | 8.2+ | With Gradle 8.2+. Verify compatibility with JDK 17. |
| JDK | **17** | Standard for modern AGP. |
| Build system | Gradle Kotlin DSL (`build.gradle.kts`) or Groovy | Kotlin DSL is more typed; Groovy is more common in legacy examples. |
| Dependencies | Minimal: AndroidX core/appcompat, lifecycle/service if needed | Avoid heavy libraries on the watch. |

> Note: for an internal prototype on a known ROM, you can also use `compileSdk 27/28` with an old toolchain, but it is inconvenient. Better a modern toolchain, prudent `targetSdk`.

### Minimal structure

```text
h20-watch-app/
├── .gitignore
├── build.gradle.kts                # root
├── settings.gradle.kts
├── gradle.properties
├── gradlew
├── gradlew.bat
├── gradle/
│   └── wrapper/
│       ├── gradle-wrapper.jar
│       └── gradle-wrapper.properties
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        └── main/
            ├── AndroidManifest.xml
            ├── java/com/example/h20watch/
            │   ├── MainActivity.kt
            │   ├── sensor/
            │   │   └── SensorCollector.kt
            │   ├── service/
            │   │   └── SensorForegroundService.kt
            │   └── ble/
            │       ├── BleGattServerManager.kt
            │       └── BleConstants.kt
            └── res/
                ├── layout/activity_main.xml
                ├── values/strings.xml
                ├── values/themes.xml
                └── drawable/ic_stat_watch.xml
```

### Scaffolding commands (from shell)

```bash
# From the workspace
cd "/mnt/home/Scaricati/test/smartwhatch rom"
mkdir -p h20-watch-app/app/src/main/{java/com/example/h20watch/{sensor,service,ble},res/{layout,values,drawable}}
cd h20-watch-app

# If you have Gradle installed: create wrapper
gradle wrapper --gradle-version 8.7

# Or copy gradlew/gradle wrapper from a trusted existing Android project.
# Then initialize the Gradle/manifest files as in the snippets below.
```

> Android Studio “New Project (Empty Views Activity/No Activity)” generates the structure faster. From pure CLI, create the files manually and use `./gradlew assembleDebug`.

---

## 2) Essential Gradle and Manifest

### `settings.gradle.kts` (root)

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "h20-watch-app"
include(":app")
```

### `build.gradle.kts` (root)

```kotlin
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
```

### `app/build.gradle.kts`

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.h20watch"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.h20watch"
        minSdk = 27          // Android 8.1 watch target
        targetSdk = 27       // prudent for dedicated device; reassess after testing
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4") // optional, useful for LifecycleService

    // Minimal tests
    testImplementation("junit:junit:4.13.2")
}
```

> Dependencies intentionally minimal. No mandatory BLE library: for a GATT server you can use the Android `BluetoothGattServer` API. The Nordic BLE library is mainly useful on the client/central side; it is not necessary for a simple peripheral/server.

### `AndroidManifest.xml`

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <!-- BLE: API 27. ACCESS_FINE_LOCATION often needed for scan;
         for advertising/GATT server on some ROMs it may not be required,
         but declaring it avoids surprises and simplifies debug. -->
    <uses-permission android:name="android.permission.BLUETOOTH" />
    <uses-permission android:name="android.permission.BLUETOOTH_ADMIN" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />

    <!-- Foreground service / boot / wake -->
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.WAKE_LOCK" />

    <!-- Sensors -->
    <uses-permission android:name="android.permission.BODY_SENSORS" />
    <!-- ACTIVITY_RECOGNITION exists from API 29; on API 27 the step counter
         usually does not require this runtime permission. Verify on vendor ROM. -->

    <!-- Feature declarations: required=false to avoid blocking install,
         then check at runtime. -->
    <uses-feature android:name="android.hardware.bluetooth_le" android:required="false" />
    <uses-feature android:name="android.hardware.sensor.heartrate" android:required="false" />
    <uses-feature android:name="android.hardware.sensor.accelerometer" android:required="false" />
    <uses-feature android:name="android.hardware.sensor.stepcounter" android:required="false" />

    <application
        android:allowBackup="false"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@style/Theme.AppCompat.DayNight.NoActionBar">

        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <service
            android:name=".service.SensorForegroundService"
            android:enabled="true"
            android:exported="false" />

        <!-- Optional: restart after boot -->
        <receiver
            android:name=".service.BootReceiver"
            android:enabled="true"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
            </intent-filter>
        </receiver>

    </application>
</manifest>
```

---

## 3) Sensor reading with `SensorManager`

### Typical sensors to verify on the device

| Goal | `Sensor` type | Notes |
|---|---|---|
| Heart rate | `Sensor.TYPE_HEART_RATE` | Requires `BODY_SENSORS` runtime on API 23+. Vendor may use a custom HAL or not expose it in a standard way. |
| Accelerometer | `Sensor.TYPE_ACCELEROMETER` | Almost always present. |
| Cumulative steps | `Sensor.TYPE_STEP_COUNTER` | Cumulative counter since boot; not all watches expose it. |
| Step/event | `Sensor.TYPE_STEP_DETECTOR` | Single events. |
| Raw beat/PPG | Often **not** standard | Many watches use proprietary vendor drivers/services. |

### Minimal pattern

```kotlin
class SensorCollector(
    context: Context,
    private val onReading: (type: Int, values: FloatArray, tsNanos: Long) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    fun availableSensors(): Map<String, Boolean> = mapOf(
        "heart_rate" to (sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE) != null),
        "accelerometer" to (sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null),
        "step_counter" to (sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null),
    )

    fun start() {
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.also {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)?.also {
            // HR may require a specific delay; some vendors ignore the requested rate.
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        onReading(event.sensor.type, event.values.clone(), event.timestamp)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
```

### Runtime permissions (API 27)

```kotlin
private val runtimePerms = arrayOf(
    Manifest.permission.BODY_SENSORS,
    Manifest.permission.ACCESS_FINE_LOCATION, // useful for BLE scan/compatibility
)

fun hasAllPerms(ctx: Context) = runtimePerms.all {
    ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
}

// In Activity:
ActivityCompat.requestPermissions(this, runtimePerms, 1001)
```

> On Android 8.1, check the permission before registering HR. If denied, degrade gracefully (accel/steps only).

---

## 4) Foreground Service for continuous collection

Android 8.1 limits background execution: for continuous collection use a **foreground service** with a persistent notification.

### Key rules for API 27

- Start with `ContextCompat.startForegroundService(...)` when the app is not in the foreground.
- Call `startForeground(NOTIF_ID, notification)` within ~5 seconds of `onCreate/onStartCommand`.
- Create a **Notification Channel** before `startForeground` (required since API 26).
- The service can be killed under memory/Doze/aggressive vendor conditions; design for restart.

### Skeleton

```kotlin
class SensorForegroundService : Service() {
    private lateinit var collector: SensorCollector

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Collecting sensors"))
        collector = SensorCollector(this) { type, values, ts ->
            // TODO: buffer and send via BLE notify / local log
        }
        collector.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        collector.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID, "Sensor collection",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("H20 Watch")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_watch) // monochrome icon
            .setOngoing(true)
            .build()

    companion object {
        const val CHANNEL_ID = "sensor_fg"
        const val NOTIF_ID = 100
    }
}
```

> For restart after boot: `BOOT_COMPLETED` receiver + foreground service start. Some ROMs require manual battery/autostart whitelist; document as an operational limitation.

---

## 5) BLE GATT Server (peripheral) / Nordic UART / custom profile

### Profile choice

| Option | When to use it | Pros |
|---|---|---|
| **Nordic UART Service (NUS)** | Rapid prototype, byte/JSON/CBOR stream | Simple, many tools/ESP/clients know it |
| **Custom GATT profile** | Stable integration with Gadgetbridge/defined protocol | Clear contract, typed characteristics, extensible |

**Practical recommendation**: start with **NUS-like** to validate transport, then migrate to a custom profile with your own UUIDs and separate characteristics (HR, steps, accel batch, control, status).

### Nordic UART UUIDs (known)

```kotlin
object NusUuids {
    val SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val RX: UUID      = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // phone -> watch (write)
    val TX: UUID      = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // watch -> phone (notify)
    val CCCD: UUID    = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}
```

### BLE peripheral runtime checklist

1. `BluetoothManager`/`BluetoothAdapter` present.
2. `adapter.isMultipleAdvertisementSupported()` and/or `bluetoothLeAdvertiser != null`.
3. Bluetooth enabled.
4. Permissions granted.
5. Open GATT server: `bluetoothManager.openGattServer(context, callback)`.
6. Add service with characteristics.
7. Start advertising with `AdvertiseSettings` + `AdvertiseData` (include service UUID).
8. Handle `onDescriptorWriteRequest` for CCCD (notifications enabled).

### GATT server skeleton

```kotlin
class BleGattServerManager(private val ctx: Context) {
    private val btMgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = btMgr.adapter
    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private val subscribed = mutableSetOf<BluetoothDevice>()

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) subscribed.remove(device)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            if (descriptor.uuid == NusUuids.CCCD) {
                if (value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                    subscribed.add(device)
                } else {
                    subscribed.remove(device)
                }
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            // RX: incoming command from phone/Gadgetbridge
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
        }
    }

    fun start(): Boolean {
        val adv = adapter?.bluetoothLeAdvertiser ?: return false
        advertiser = adv
        gattServer = btMgr.openGattServer(ctx, callback) ?: return false

        val service = BluetoothGattService(NusUuids.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val tx = BluetoothGattCharacteristic(
            NusUuids.TX,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        tx.addDescriptor(BluetoothGattDescriptor(NusUuids.CCCD,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        val rx = BluetoothGattCharacteristic(
            NusUuids.RX,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        service.addCharacteristic(tx)
        service.addCharacteristic(rx)
        gattServer?.addService(service)

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(NusUuids.SERVICE))
            .build()
        adv.startAdvertising(settings, data, advertiseCallback)
        return true
    }

    fun notify(payload: ByteArray) {
        val server = gattServer ?: return
        val svc = server.getService(NusUuids.SERVICE) ?: return
        val tx = svc.getCharacteristic(NusUuids.TX) ?: return
        tx.value = payload
        for (dev in subscribed) {
            server.notifyCharacteristicChanged(dev, tx, false)
        }
    }

    fun stop() {
        advertiser?.stopAdvertising(advertiseCallback)
        gattServer?.close()
        gattServer = null
        subscribed.clear()
    }

    private val advertiseCallback = object : AdvertiseCallback() {}
}
```

> This is a didactic skeleton: in production add queues, MTU, fragmentation, connection state, `addService` retry, `onMtuChanged` handling, and logging.

---

## 6) Android 8.1 / vendor watch limitations

| Area | Limitation | Mitigation |
|---|---|---|
| Background execution | API 26+ limits background services | Foreground service + notification; test Doze/app standby. |
| Boot/startup | Some ROMs block autostart | `BOOT_COMPLETED`, vendor-specific battery/autostart whitelist. |
| BLE peripheral | Not all chipsets/ROMs support advertising/peripheral well | Check `bluetoothLeAdvertiser`, `isMultipleAdvertisementSupported`; fallback to central-only or alternative protocol. |
| BLE stability | Vendor BLE stack can be fragile | Timeouts, reconnect, small MTUs, chunking, extensive logging. |
| HR/steps sensors | May not be exposed via standard `SensorManager` | Enumerate real sensors; if absent, vendor/HAL integration needed (out of scope, device-dependent). |
| Permissions | `BODY_SENSORS` runtime; location for BLE in many cases | Request on-demand, explain to user, degrade. |
| Battery | FG service + BLE + HR = high consumption | Configurable sampling, batching, disable HR when not needed. |
| API 27 | No typed `FOREGROUND_SERVICE` like API 29+, no `BLUETOOTH_CONNECT/SCAN` API 31+ | Use correct legacy permissions; keep targetSdk prudent. |
| Multi-process/vendor services | Watch ROMs often have proprietary services | Do not assume the same behavior as a Pixel/AOSP. |

**Critical point to validate early**: real *peripheral/GATT server + advertising* support on H20/M99. Do a minimal POC before building the full protocol.

---

## 7) Recommended repo/folder layout in the workspace

Since the workspace already contains reverse engineering and Gadgetbridge, separate clearly:

```text
/mnt/home/Scaricati/test/smartwhatch rom/
├── gadgetbridge/                      # existing: Android client/companion side
├── m99_reverse_engineering/           # existing: RE, logs, experiments
├── research/                          # existing
├── docs/                              # existing
├── watch-app/                         # NEW: watch app to install on H20/M99
│   ├── README.md
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   ├── gradle.properties
│   ├── gradle/wrapper/...
│   └── app/
│       └── src/main/...
├── protocol/                          # NEW optional: shared watch<->phone spec
│   ├── README.md
│   ├── gatt-profile.md
│   └── examples/
└── tools/                             # NEW optional: BLE/logcat test scripts
    ├── ble_smoke_test.md
    └── adb_logcat.sh
```

### Separation rules

- **`watch-app/`**: only watch APK code (sensors, FG service, GATT server). No dependency on Gadgetbridge code.
- **`gadgetbridge/`**: companion-side changes in separate branches/forks; consumes the spec in `protocol/`.
- **`protocol/`**: neutral contract (UUIDs, characteristics, payload, versioning). This avoids “random” coupling.
- **`m99_reverse_engineering/`**: RE artifacts and tests; does not become production code.

---

## 8) Implementation checklist

### Setup
- [ ] Create `watch-app/` with Gradle/Android structure.
- [ ] Configure `minSdk 27`, `targetSdk 27`, `compileSdk 34`, JDK 17.
- [ ] Add monochrome notification icon (`ic_stat_watch`).

### Permissions and minimal UX
- [ ] Request `BODY_SENSORS` and `ACCESS_FINE_LOCATION` at runtime.
- [ ] Show status: permissions, available sensors, BLE advertising, connected client.
- [ ] Handle graceful degradation if a sensor is missing.

### Sensors
- [ ] Enumerate real sensors with `SensorManager.getSensorList(Sensor.TYPE_ALL)` on first launch.
- [ ] Verify presence of HR / accelerometer / step counter.
- [ ] Log `onAccuracyChanged` for HR (often indicates quality/contact).

### Foreground service
- [ ] Create Notification Channel before `startForeground`.
- [ ] Start service from Activity with `startForegroundService`.
- [ ] Return `START_STICKY`; evaluate boot restart.
- [ ] Verify behavior with screen off/Doze.

### BLE GATT server
- [ ] Verify peripheral/advertiser support at runtime.
- [ ] GATT service + TX notify + RX write + CCCD.
- [ ] Track MTU and fragment payloads > MTU-3.
- [ ] Define versioned payload (e.g., `[ver][type][len][data]` or JSON only in POC).
- [ ] Test with nRF Connect / LightBlue before Gadgetbridge.

### Quality/diagnostics
- [ ] Logging with consistent tag (`H20Watch`).
- [ ] Logcat export: `adb logcat -s H20Watch`.
- [ ] Test manual install/ADB separately from build.
- [ ] POC: 1 sensor -> 1 BLE notification -> verified end-to-end.

### Useful commands

```bash
# Build debug
cd "/mnt/home/Scaricati/test/smartwhatch rom/h20-watch-app"
./gradlew :app:assembleDebug

# APK output
ls app/build/outputs/apk/debug/

# Install (when the installation channel is available)
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Log
adb logcat -c
adb logcat -s H20Watch AndroidRuntime
```

## Main risks (validate immediately)

1. **BLE peripheral not supported/unstable** on chipset/ROM: blocks the GATT server architecture.
2. **HR/step not exposed via standard APIs**: may require a vendor-specific path.
3. **Aggressive background killing**: FG service may not be enough without vendor whitelist.
4. **Premature protocol coupling**: first define a minimal versioned `protocol/` spec before integrating Gadgetbridge.