package com.m99.customwatchapp.ble;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.ParcelUuid;
import android.util.Log;

import com.m99.customwatchapp.banglejs.BangleJsCompat;
import com.m99.customwatchapp.protocol.Envelope;
import com.m99.customwatchapp.protocol.ProtocolCodec;
import com.m99.customwatchapp.protocol.ProtocolHandler;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * BLE NUS GATT peripheral.
 * - Advertises NUS service
 * - RX characteristic: write/write-no-response from phone
 * - TX characteristic: notify to phone
 * - Reassembles incoming lines and forwards to Bangle.js compat handler and/or legacy ProtocolHandler
 */
public class NusGattServer implements ProtocolHandler.Sender {
    private static final String TAG = "GBW/NUS";

    public static final UUID UUID_NUS_SERVICE = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID UUID_NUS_RX      = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID UUID_NUS_TX      = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID UUID_CCCD        = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public interface Listener {
        void onLog(String message);
        void onLineReceived(String line);
        default void onDeviceConnected(String address) {}
        default void onDeviceDisconnected(String address) {}
    }

    private final Context context;
    private final Listener listener;
    private final StringBuilder rxBuffer = new StringBuilder();
    private final ConcurrentLinkedQueue<byte[]> outQueue = new ConcurrentLinkedQueue<>();

    private BluetoothManager bluetoothManager;
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothGattServer gattServer;
    private BluetoothGattCharacteristic txCharacteristic;
    private BluetoothDevice connectedDevice;
    private boolean notifyingEnabled = false;
    private int mtu = 23;

    private ProtocolHandler protocolHandler;
    private BangleJsCompat bangleJsCompat;

    public NusGattServer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void setProtocolHandler(ProtocolHandler protocolHandler) {
        this.protocolHandler = protocolHandler;
    }

    public void setBangleJsCompat(BangleJsCompat bangleJsCompat) {
        this.bangleJsCompat = bangleJsCompat;
    }

    public boolean start() {
        bluetoothManager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        if (bluetoothManager == null) {
            log("BluetoothManager unavailable");
            return false;
        }
        bluetoothAdapter = bluetoothManager.getAdapter();
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            log("Bluetooth adapter unavailable/disabled");
            return false;
        }
        try {
            gattServer = bluetoothManager.openGattServer(context, gattCallback);
            if (gattServer == null) {
                log("openGattServer failed");
                return false;
            }
            BluetoothGattService service = new BluetoothGattService(UUID_NUS_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);

            BluetoothGattCharacteristic rx = new BluetoothGattCharacteristic(
                    UUID_NUS_RX,
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);
            txCharacteristic = new BluetoothGattCharacteristic(
                    UUID_NUS_TX,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    BluetoothGattCharacteristic.PERMISSION_READ);
            BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(UUID_CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE);
            txCharacteristic.addDescriptor(cccd);

            service.addCharacteristic(rx);
            service.addCharacteristic(txCharacteristic);
            gattServer.addService(service);
            log("NUS GATT service add requested");
            return true;
        } catch (SecurityException se) {
            log("Missing BLE permission: " + se.getMessage());
            return false;
        } catch (Exception e) {
            log("GATT start failed: " + e.getMessage());
            Log.e(TAG, "start failed", e);
            return false;
        }
    }

    public void stop() {
        try { stopAdvertising(); } catch (Exception ignored) { }
        try {
            if (gattServer != null) {
                gattServer.clearServices();
                gattServer.close();
            }
        } catch (Exception ignored) { }
        gattServer = null;
        connectedDevice = null;
        notifyingEnabled = false;
        outQueue.clear();
        synchronized (rxBuffer) { rxBuffer.setLength(0); }
        log("NUS GATT server stopped");
    }

    @Override
    public void send(Envelope envelope) {
        try {
            String json = ProtocolCodec.encode(envelope);
            sendRaw(json + "\n");
        } catch (Exception e) {
            Log.e(TAG, "send failed", e);
        }
    }

    public synchronized boolean isConnected() {
        return gattServer != null && connectedDevice != null;
    }

    public synchronized boolean sendRaw(String data) {
        if (data == null || data.isEmpty()) return false;
        if (gattServer == null || connectedDevice == null || txCharacteristic == null) {
            log("TX drop (not ready): connected=" + (connectedDevice != null)
                    + " notifying=" + notifyingEnabled
                    + " gatt=" + (gattServer != null)
                    + " txChar=" + (txCharacteristic != null)
                    + " len=" + data.length());
            return false;
        }
        if (!notifyingEnabled) {
            // Some GB sessions don't re-enable CCCD but RX still works; try notify anyway.
            log("TX notify fallback (CCCD not enabled) len=" + data.length());
        }
        byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
        int chunkSize = Math.max(20, mtu - 3);
        for (int offset = 0; offset < bytes.length; offset += chunkSize) {
            int end = Math.min(bytes.length, offset + chunkSize);
            outQueue.add(Arrays.copyOfRange(bytes, offset, end));
        }
        return flushOutQueue();
    }

    private synchronized boolean flushOutQueue() {
        if (gattServer == null || connectedDevice == null || txCharacteristic == null) {
            return false;
        }
        boolean allOk = true;
        try {
            byte[] chunk;
            while ((chunk = outQueue.poll()) != null) {
                txCharacteristic.setValue(chunk);
                boolean ok = gattServer.notifyCharacteristicChanged(connectedDevice, txCharacteristic, false);
                if (!ok) {
                    log("notifyCharacteristicChanged failed");
                    allOk = false;
                    break;
                }
            }
        } catch (SecurityException se) {
            log("notify missing permission: " + se.getMessage());
            allOk = false;
        } catch (Exception e) {
            Log.e(TAG, "flushOutQueue failed", e);
            allOk = false;
        }
        return allOk;
    }

    private void startAdvertising() {
        try {
            if (bluetoothAdapter == null) return;
            BluetoothLeAdvertiser advertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
            if (advertiser == null) {
                log("BLE advertiser unavailable");
                return;
            }
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setConnectable(true)
                    .setTimeout(0)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .build();
            AdvertiseData data = new AdvertiseData.Builder()
                    .setIncludeDeviceName(true)
                    .addServiceUuid(new ParcelUuid(UUID_NUS_SERVICE))
                    .build();
            advertiser.startAdvertising(settings, data, advertiseCallback);
        } catch (SecurityException se) {
            log("Advertising missing permission: " + se.getMessage());
        } catch (Exception e) {
            log("Advertising failed: " + e.getMessage());
        }
    }

    private void stopAdvertising() {
        try {
            if (bluetoothAdapter == null) return;
            BluetoothLeAdvertiser advertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
            if (advertiser != null) advertiser.stopAdvertising(advertiseCallback);
        } catch (Exception ignored) { }
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override public void onStartSuccess(AdvertiseSettings settingsInEffect) { log("Advertising started"); }
        @Override public void onStartFailure(int errorCode) { log("Advertising failed: " + errorCode); }
    };

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                log("NUS GATT service added");
                startAdvertising();
            } else {
                log("NUS GATT service add failed: " + status);
            }
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                connectedDevice = device;
                String addr = safeAddr(device);
                log("Device connected: " + addr);
                if (listener != null) listener.onDeviceConnected(addr);
            } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
                String addr = safeAddr(device);
                log("Device disconnected: " + addr);
                if (connectedDevice != null && device != null && connectedDevice.getAddress().equals(device.getAddress())) {
                    connectedDevice = null;
                    notifyingEnabled = false;
                    outQueue.clear();
                }
                if (listener != null) listener.onDeviceDisconnected(addr);
                try { startAdvertising(); } catch (Exception ignored) {}
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            NusGattServer.this.mtu = mtu;
            log("MTU=" + mtu);
        }

        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattDescriptor descriptor) {
            try {
                if (UUID_CCCD.equals(descriptor.getUuid()) && gattServer != null) {
                    byte[] v = notifyingEnabled ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
                    gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, v);
                    return;
                }
                if (gattServer != null) gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null);
            } catch (Exception ignored) {}
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId, BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            if (UUID_CCCD.equals(descriptor.getUuid())) {
                notifyingEnabled = value != null && value.length > 0 && value[0] == BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE[0];
                log("TX notifications " + (notifyingEnabled ? "enabled" : "disabled"));
                if (responseNeeded && gattServer != null) {
                    try { gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null); } catch (Exception ignored) { }
                }
                if (notifyingEnabled) flushOutQueue();
                return;
            }
            if (responseNeeded && gattServer != null) {
                try { gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null); } catch (Exception ignored) { }
            }
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic,
                                                  boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            if (UUID_NUS_RX.equals(characteristic.getUuid())) {
                if (responseNeeded && gattServer != null) {
                    try { gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value); } catch (Exception ignored) { }
                }
                handleRxBytes(value);
                return;
            }
            if (responseNeeded && gattServer != null) {
                try { gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null); } catch (Exception ignored) { }
            }
        }
    };

    private void handleRxBytes(byte[] value) {
        if (value == null || value.length == 0) return;
        String chunk = new String(value, StandardCharsets.UTF_8);
        synchronized (rxBuffer) {
            rxBuffer.append(chunk);
            int nl;
            while ((nl = rxBuffer.indexOf("\n")) >= 0) {
                String line = rxBuffer.substring(0, nl).trim();
                rxBuffer.delete(0, nl + 1);
                if (line.isEmpty()) continue;
                dispatchLine(line);
            }
            // Fallback: if buffer looks like complete JSON object and no newline protocol, try parse.
            String buffered = rxBuffer.toString().trim();
            if (!buffered.isEmpty()) {
                if (buffered.startsWith("{") && buffered.endsWith("}")) {
                    try {
                        ProtocolCodec.decode(buffered); // validate envelope
                        rxBuffer.setLength(0);
                        dispatchLine(buffered);
                        return;
                    } catch (Exception ignored) { /* maybe bangle json or incomplete */ }
                }
                // Bangle commands may arrive as complete GB(...) without newline
                if (BangleJsCompat.looksLikeBangleLine(buffered)) {
                    // Heuristic: GB(...) is complete when parentheses are balanced or it ends with ')'
                    if (buffered.endsWith(")") || buffered.endsWith(");") || buffered.endsWith("}")) {
                        rxBuffer.setLength(0);
                        dispatchLine(buffered);
                    }
                }
            }
        }
    }

    private void dispatchLine(String line) {
        log("RX " + line);
        if (listener != null) listener.onLineReceived(line);
        // Bangle.js-only RX: route to Bangle compat handler.
        if (bangleJsCompat != null) {
            bangleJsCompat.handleLine(line);
            return;
        }
        log("No Bangle handler configured; dropping RX line");
    }

    private String safeAddr(BluetoothDevice device) {
        try { return device != null ? device.getAddress() : "unknown"; }
        catch (SecurityException e) { return "hidden"; }
    }

    private void log(String msg) {
        Log.i(TAG, msg);
        if (listener != null) listener.onLog(msg);
    }
}
