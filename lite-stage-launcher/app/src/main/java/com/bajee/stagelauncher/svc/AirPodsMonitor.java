package com.bajee.stagelauncher.svc;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Set;

/**
 * Ultra-lightweight Apple AirPods / Clone Proximity Pairing (0x004C / 0x07) BLE monitor
 * and classic A2DP connection helper for Android TV.
 *
 * Uses SCAN_MODE_LOW_POWER (~0% CPU, ~200 KB RAM) and filters for Apple Proximity Pairing
 * beacons with strong nearby RSSI so neighbors' pods never trigger false pop-ups.
 */
public final class AirPodsMonitor {

    private static final String TAG = "AirPodsMonitor";
    private static final int APPLE_COMPANY_ID = 0x004C;
    private static final int MIN_RSSI_DBM = -76;
    private static final long LID_REOPEN_GAP_MS = 9_000L;
    private static final String PREFS = "lite_airpods_prefs";
    private static final String KEY_SAVED_MAC = "saved_pod_mac";
    private static final String KEY_SAVED_NAME = "saved_pod_name";

    public static final class PodState {
        public String model = "AirPods";
        public int leftPct = -1;     // 0..100 or -1 if unknown
        public int rightPct = -1;
        public int casePct = -1;
        public boolean leftCharging = false;
        public boolean rightCharging = false;
        public boolean caseCharging = false;
        public int rssi = -99;
        public boolean connected = false;
        public String bondedName = null;
        public String bondedMac = null;

        public String displayTitle() {
            if (bondedName != null && !bondedName.trim().isEmpty()) return bondedName.trim();
            return model;
        }

        public boolean hasAnyBattery() {
            return leftPct >= 0 || rightPct >= 0 || casePct >= 0;
        }
    }

    public interface Listener {
        void onPodPopupTriggered(PodState state);
        void onPodStateUpdated(PodState state);
        void onPodConnected(PodState state);
        void onPodDisconnected();
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;

    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothA2dp a2dpProxy;
    private boolean scanning = false;
    private boolean receiverRegistered = false;

    private long lastBeaconAt = 0L;
    private long lastLogAt = 0L;
    private final PodState latest = new PodState();

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = (BluetoothA2dp) proxy;
                refreshBondedInfo();
                if (isPodA2dpConnected()) {
                    latest.connected = true;
                }
            }
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == BluetoothProfile.A2DP) a2dpProxy = null;
        }
    };

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (result == null) return;
            handleScanResult(result);
        }

        @Override
        public void onScanFailed(int errorCode) {
            Log.w(TAG, "BLE scan failed: code=" + errorCode);
            scanning = false;
            handler.postDelayed(() -> startScanning(), 15_000L);
        }
    };

    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String act = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(act)) {
                int st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (st == BluetoothAdapter.STATE_ON) {
                    handler.postDelayed(() -> startScanning(), 1500L);
                } else if (st == BluetoothAdapter.STATE_OFF) {
                    stopScanning();
                }
            } else if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(act)) {
                int st = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
                BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (dev != null && isLikelyPodDevice(dev)) {
                    saveBondedPod(dev);
                    if (st == BluetoothProfile.STATE_CONNECTED) {
                        latest.connected = true;
                        latest.bondedName = safeName(dev);
                        latest.bondedMac = dev.getAddress();
                        Log.i(TAG, "A2DP connected: " + latest.bondedName + " (" + latest.bondedMac + ")");
                        handler.post(() -> listener.onPodConnected(copyState()));
                    } else if (st == BluetoothProfile.STATE_DISCONNECTED) {
                        latest.connected = false;
                        Log.i(TAG, "A2DP disconnected: " + safeName(dev));
                        handler.post(listener::onPodDisconnected);
                    }
                }
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(act)) {
                int bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (bond == BluetoothDevice.BOND_BONDED && dev != null && isLikelyPodDevice(dev)) {
                    saveBondedPod(dev);
                    refreshBondedInfo();
                    Log.i(TAG, "Pod bonded: " + safeName(dev) + " (" + dev.getAddress() + ")");
                    handler.postDelayed(() -> connectBondedPod(), 500L);
                }
            }
        }
    };

    public AirPodsMonitor(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        this.prefs = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void start() {
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
            adapter = (bm != null) ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                Log.w(TAG, "No BluetoothAdapter available");
                return;
            }
            try {
                adapter.getProfileProxy(ctx, profileListener, BluetoothProfile.A2DP);
            } catch (Throwable ignored) { }

            if (!receiverRegistered) {
                IntentFilter f = new IntentFilter();
                f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
                f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
                f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
                if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(btReceiver, f, Context.RECEIVER_EXPORTED);
                else ctx.registerReceiver(btReceiver, f);
                receiverRegistered = true;
            }
            refreshBondedInfo();
            startScanning();
        } catch (Throwable t) {
            Log.w(TAG, "AirPodsMonitor start error: " + t.getMessage());
        }
    }

    public void stop() {
        handler.removeCallbacksAndMessages(null);
        stopScanning();
        if (receiverRegistered) {
            try { ctx.unregisterReceiver(btReceiver); } catch (Throwable ignored) { }
            receiverRegistered = false;
        }
        if (adapter != null && a2dpProxy != null) {
            try { adapter.closeProfileProxy(BluetoothProfile.A2DP, a2dpProxy); } catch (Throwable ignored) { }
            a2dpProxy = null;
        }
    }

    private void startScanning() {
        if (scanning || adapter == null) return;
        try {
            if (!adapter.isEnabled()) return;
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) return;
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                    .build();
            scanner.startScan(null, settings, scanCallback);
            scanning = true;
            Log.i(TAG, "BLE Proximity scan started (LOW_POWER)");
        } catch (SecurityException se) {
            Log.w(TAG, "Missing BLUETOOTH_SCAN permission: " + se.getMessage());
        } catch (Throwable t) {
            Log.w(TAG, "startScanning error: " + t.getMessage());
        }
    }

    private void stopScanning() {
        if (!scanning) return;
        scanning = false;
        try {
            if (scanner != null && adapter != null && adapter.isEnabled()) {
                scanner.stopScan(scanCallback);
            }
        } catch (Throwable ignored) { }
    }

    private void handleScanResult(ScanResult result) {
        ScanRecord rec = result.getScanRecord();
        if (rec == null) return;
        byte[] data = rec.getManufacturerSpecificData(APPLE_COMPANY_ID);
        if (data == null || data.length < 16) return;

        int type = data[0] & 0xFF;
        // Apple Proximity Pairing message is type 0x07 (typically 27 bytes, some clones send 25-27 bytes)
        if (type != 0x07) return;

        int rssi = result.getRssi();
        long now = SystemClock.uptimeMillis();

        if (now - lastLogAt > 4000L) {
            lastLogAt = now;
            Log.i(TAG, "Apple 0x07 beacon rssi=" + rssi + " len=" + data.length + " hex=" + toHex(data));
        }

        if (rssi < MIN_RSSI_DBM) return;

        parseAppleProximity(data, rssi);
        refreshBondedInfo();
        latest.connected = isPodA2dpConnected();

        boolean newlyOpened = (now - lastBeaconAt) > LID_REOPEN_GAP_MS;
        lastBeaconAt = now;

        PodState snap = copyState();
        if (newlyOpened) {
            Log.i(TAG, "Lid opened! model=" + snap.model
                    + " L=" + snap.leftPct + "% R=" + snap.rightPct + "% Case=" + snap.casePct
                    + "% connected=" + snap.connected + " rssi=" + rssi);
            handler.post(() -> listener.onPodPopupTriggered(snap));
        } else {
            handler.post(() -> listener.onPodStateUpdated(snap));
        }
    }

    private void parseAppleProximity(byte[] d, int rssi) {
        latest.rssi = rssi;
        if (d.length >= 5) {
            int modelId = ((d[3] & 0xFF) << 8) | (d[4] & 0xFF);
            latest.model = modelNameFor(modelId);
        }
        if (d.length >= 8) {
            int status = d[5] & 0xFF;
            boolean flipped = (status & 0x02) == 0;
            int b6 = d[6] & 0xFF;
            int b7 = d[7] & 0xFF;

            int rawLeft = flipped ? ((b6 >> 4) & 0x0F) : (b6 & 0x0F);
            int rawRight = flipped ? (b6 & 0x0F) : ((b6 >> 4) & 0x0F);
            int rawCase = b7 & 0x0F;
            int charge = (b7 >> 4) & 0x0F;

            latest.leftPct = decodeBatt(rawLeft);
            latest.rightPct = decodeBatt(rawRight);
            latest.casePct = decodeBatt(rawCase);
            latest.leftCharging = (charge & (flipped ? 0x01 : 0x02)) != 0;
            latest.rightCharging = (charge & (flipped ? 0x02 : 0x01)) != 0;
            latest.caseCharging = (charge & 0x04) != 0;
        }
    }

    private static int decodeBatt(int nibble) {
        if (nibble < 0 || nibble > 10) return -1;
        return nibble * 10;
    }

    private static String modelNameFor(int id) {
        switch (id) {
            case 0x0220: return "AirPods";
            case 0x0F20: return "AirPods (2nd Gen)";
            case 0x1320: return "AirPods (3rd Gen)";
            case 0x1920: return "AirPods 4";
            case 0x1B20: return "AirPods 4 (ANC)";
            case 0x0E20: return "AirPods Pro";
            case 0x1420: return "AirPods Pro 2";
            case 0x2420: return "AirPods Pro 2";
            case 0x0A20: return "AirPods Max";
            default: return "AirPods";
        }
    }

    /**
     * Attempts to connect the already-paired pods via A2DP; if not paired yet or if OEM restricts
     * direct A2DP connect, opens the TV's floating Bluetooth panel cleanly so pairing/connect is 1 click.
     *
     * @return true if direct A2DP connection request was accepted, false if Bluetooth settings panel was opened.
     */
    public boolean connectOrOpenPairing() {
        if (connectBondedPod()) return true;
        openBluetoothPanel();
        return false;
    }

    public boolean connectBondedPod() {
        BluetoothDevice pod = findBondedPod();
        if (pod == null || a2dpProxy == null) return false;
        try {
            Method m = BluetoothA2dp.class.getMethod("connect", BluetoothDevice.class);
            Object res = m.invoke(a2dpProxy, pod);
            boolean ok = (res instanceof Boolean) && (Boolean) res;
            Log.i(TAG, "A2DP connect(" + safeName(pod) + ") -> " + ok);
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "Direct A2DP connect unavailable: " + t.getMessage());
            return false;
        }
    }

    public void openBluetoothPanel() {
        try {
            Intent tvBt = new Intent("android.settings.Bluetooth_SETTINGS")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(tvBt);
            return;
        } catch (Throwable ignored) { }
        try {
            ctx.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) { }
    }

    public boolean isPodA2dpConnected() {
        if (a2dpProxy == null) return false;
        try {
            BluetoothDevice pod = findBondedPod();
            if (pod != null) {
                return a2dpProxy.getConnectionState(pod) == BluetoothProfile.STATE_CONNECTED;
            }
            for (BluetoothDevice d : a2dpProxy.getConnectedDevices()) {
                if (isLikelyPodDevice(d)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    public boolean hasBondedPod() {
        return findBondedPod() != null;
    }

    private void refreshBondedInfo() {
        BluetoothDevice pod = findBondedPod();
        if (pod != null) {
            latest.bondedName = safeName(pod);
            latest.bondedMac = pod.getAddress();
        } else {
            latest.bondedName = null;
            latest.bondedMac = null;
        }
    }

    private BluetoothDevice findBondedPod() {
        if (adapter == null) return null;
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return null;
            String savedMac = prefs.getString(KEY_SAVED_MAC, null);
            if (savedMac != null) {
                for (BluetoothDevice d : bonded) {
                    if (savedMac.equalsIgnoreCase(d.getAddress())) return d;
                }
            }
            for (BluetoothDevice d : bonded) {
                if (isLikelyPodDevice(d)) return d;
            }
            // Fallback: if there is only 1 bonded audio headphone device, assume it's the pods
            BluetoothDevice soleAudio = null;
            int audioCount = 0;
            for (BluetoothDevice d : bonded) {
                BluetoothClass bc = d.getBluetoothClass();
                if (bc != null && bc.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO) {
                    soleAudio = d;
                    audioCount++;
                }
            }
            if (audioCount == 1) return soleAudio;
        } catch (Throwable ignored) { }
        return null;
    }

    private boolean isLikelyPodDevice(BluetoothDevice d) {
        if (d == null) return false;
        String savedMac = prefs.getString(KEY_SAVED_MAC, null);
        if (savedMac != null && savedMac.equalsIgnoreCase(d.getAddress())) return true;
        String name = safeName(d);
        if (name != null) {
            String low = name.toLowerCase(Locale.US);
            if (low.contains("airpod") || low.contains("pods") || low.contains("earbud")
                    || low.contains("tws") || low.contains("pro 2") || low.contains("pro2")
                    || low.contains("i12") || low.contains("ap ")) {
                return true;
            }
        }
        try {
            BluetoothClass bc = d.getBluetoothClass();
            if (bc != null && bc.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO) {
                return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private void saveBondedPod(BluetoothDevice d) {
        if (d == null) return;
        prefs.edit()
                .putString(KEY_SAVED_MAC, d.getAddress())
                .putString(KEY_SAVED_NAME, safeName(d))
                .apply();
    }

    private static String safeName(BluetoothDevice d) {
        try {
            return d.getName();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private PodState copyState() {
        PodState s = new PodState();
        s.model = latest.model;
        s.leftPct = latest.leftPct;
        s.rightPct = latest.rightPct;
        s.casePct = latest.casePct;
        s.leftCharging = latest.leftCharging;
        s.rightCharging = latest.rightCharging;
        s.caseCharging = latest.caseCharging;
        s.rssi = latest.rssi;
        s.connected = latest.connected;
        s.bondedName = latest.bondedName;
        s.bondedMac = latest.bondedMac;
        return s;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }
}
