package io.github.sumupreader.toolkit;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class MainActivity extends Activity implements SumUpReader.Listener {

    private static final int PERMISSION_REQUEST = 100;
    private static final long SCAN_MILLIS = 8000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, DeviceItem> devices = new LinkedHashMap<>();
    private final List<DeviceItem> deviceList = new ArrayList<>();

    private TextView status;
    private TextView logView;
    private ScrollView scroll;
    private EditText textInput;
    private Button scanButton;
    private Button showTextButton;
    private Button approvedButton;
    private Button declinedButton;
    private Button demoButton;
    private Button disconnectButton;
    private ListView deviceListView;

    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private ArrayAdapter<String> deviceAdapter;
    private SumUpReader reader;
    private final StringBuilder logBuffer = new StringBuilder();
    private final Runnable renderLog = () -> {
        logView.setText(logBuffer.toString());
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    };

    private static final class DeviceItem {
        final BluetoothDevice device;
        final UUID serviceUuid;
        final String name;
        final String model;
        int rssi;

        DeviceItem(BluetoothDevice device, UUID serviceUuid, String name, String model, int rssi) {
            this.device = device;
            this.serviceUuid = serviceUuid;
            this.name = name;
            this.model = model;
            this.rssi = rssi;
        }

        String label() {
            return String.format(Locale.ROOT, "%s (%s)  %ddBm\n%s",
                    name == null || name.isEmpty() ? "SumUp reader" : name,
                    model, rssi, device.getAddress());
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = findViewById(R.id.status);
        logView = findViewById(R.id.log);
        scroll = findViewById(R.id.scroll);
        textInput = findViewById(R.id.textInput);
        scanButton = findViewById(R.id.scanButton);
        showTextButton = findViewById(R.id.showTextButton);
        approvedButton = findViewById(R.id.approvedButton);
        declinedButton = findViewById(R.id.declinedButton);
        demoButton = findViewById(R.id.demoButton);
        disconnectButton = findViewById(R.id.disconnectButton);
        deviceListView = findViewById(R.id.deviceList);

        deviceAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        deviceListView.setAdapter(deviceAdapter);
        deviceListView.setOnItemClickListener((parent, view, position, id) -> connect(deviceList.get(position)));

        scanButton.setOnClickListener(v -> scan());
        showTextButton.setOnClickListener(v -> {
            if (reader == null) {
                return;
            }
            String text = textInput.getText().toString().trim();
            reader.sendText(text.isEmpty() ? "Hello from Android" : text);
        });
        approvedButton.setOnClickListener(v -> {
            if (reader != null) {
                reader.sendResult(true);
            }
        });
        declinedButton.setOnClickListener(v -> {
            if (reader != null) {
                reader.sendResult(false);
            }
        });
        demoButton.setOnClickListener(v -> {
            if (reader != null) {
                reader.sendSimulatedPayment("£5");
            }
        });
        disconnectButton.setOnClickListener(v -> disconnect());

        setControlsEnabled(false);
        log("Unofficial demo. This app only draws on the reader display.");
        log("It cannot create, authorise or settle a payment.");
    }

    @Override
    protected void onDestroy() {
        stopScan();
        disconnect();
        super.onDestroy();
    }

    private boolean hasPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPermissionsIfNeeded() {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), PERMISSION_REQUEST);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST && hasPermissions()) {
            scan();
        } else {
            log("Bluetooth permissions are required");
        }
    }

    private void scan() {
        if (!hasPermissions()) {
            requestPermissionsIfNeeded();
            return;
        }
        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            log("Bluetooth is off");
            return;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            log("no BLE scanner available");
            return;
        }
        stopScan();
        devices.clear();
        deviceList.clear();
        deviceAdapter.clear();
        log("scanning for readers...");

        List<ScanFilter> filters = new ArrayList<>();
        for (UUID uuid : SumUpReader.allServiceUuids()) {
            filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(uuid)).build());
        }
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        scanCallback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                addResult(result);
            }

            @Override
            public void onBatchScanResults(List<ScanResult> results) {
                for (ScanResult result : results) {
                    addResult(result);
                }
            }

            @Override
            public void onScanFailed(int errorCode) {
                log("scan failed: " + errorCode);
            }
        };
        scanner.startScan(filters, settings, scanCallback);
        main.postDelayed(this::stopScan, SCAN_MILLIS);
        scanButton.setEnabled(false);
    }

    private void addResult(ScanResult result) {
        UUID service = null;
        if (result.getScanRecord() != null && result.getScanRecord().getServiceUuids() != null) {
            for (ParcelUuid parcel : result.getScanRecord().getServiceUuids()) {
                if (SumUpReader.allServiceUuids().contains(parcel.getUuid())) {
                    service = parcel.getUuid();
                    break;
                }
            }
        }
        if (service == null) {
            return;
        }
        BluetoothDevice device = result.getDevice();
        String name = null;
        try {
            name = device.getName();
        } catch (SecurityException ignored) {
        }
        if (name == null && result.getScanRecord() != null) {
            name = result.getScanRecord().getDeviceName();
        }
        DeviceItem item = devices.get(device.getAddress());
        if (item == null) {
            item = new DeviceItem(device, service, name, SumUpReader.modelFor(service), result.getRssi());
            devices.put(device.getAddress(), item);
            deviceList.add(item);
        } else {
            item.rssi = result.getRssi();
        }
        final DeviceItem updated = item;
        runOnUiThread(() -> {
            deviceAdapter.clear();
            for (DeviceItem deviceItem : deviceList) {
                deviceAdapter.add(deviceItem.label());
            }
        });
    }

    private void stopScan() {
        if (scanner != null && scanCallback != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (Exception ignored) {
            }
            scanCallback = null;
        }
        scanButton.setEnabled(true);
    }

    private void connect(DeviceItem item) {
        if (!hasPermissions()) {
            requestPermissionsIfNeeded();
            return;
        }
        stopScan();
        disconnect();
        log("connecting to " + item.name + " (" + item.device.getAddress() + ")...");
        status.setText("Connecting...");
        reader = SumUpReader.connect(this, item.device, this);
        disconnectButton.setEnabled(true);
    }

    private void disconnect() {
        if (reader != null) {
            reader.close();
            reader = null;
        }
        setControlsEnabled(false);
        disconnectButton.setEnabled(false);
        status.setText(R.string.status_idle);
    }

    private void setControlsEnabled(boolean enabled) {
        showTextButton.setEnabled(enabled);
        approvedButton.setEnabled(enabled);
        declinedButton.setEnabled(enabled);
        demoButton.setEnabled(enabled);
    }

    private void log(String line) {
        main.post(() -> {
            logBuffer.append(line).append('\n');
            if (logBuffer.length() > 12000) {
                logBuffer.delete(0, logBuffer.length() - 12000);
            }
            main.removeCallbacks(renderLog);
            main.postDelayed(renderLog, 80);
        });
    }

    @Override
    public void onLog(String line) {
        log(line);
    }

    @Override
    public void onReady(SumUpReader readyReader) {
        runOnUiThread(() -> {
            status.setText("Ready: " + (readyReader.getReaderName() == null ? "reader" : readyReader.getReaderName()));
            setControlsEnabled(true);
            log("reader is ready");
        });
    }

    @Override
    public void onDisconnected() {
        runOnUiThread(() -> {
            setControlsEnabled(false);
            status.setText(R.string.status_idle);
            log("reader disconnected");
        });
    }

    @Override
    public void onError(String message) {
        runOnUiThread(() -> {
            log("error: " + message);
            status.setText("Error");
        });
    }
}
