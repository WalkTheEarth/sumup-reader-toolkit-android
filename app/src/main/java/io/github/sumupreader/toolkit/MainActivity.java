package io.github.sumupreader.toolkit;

import android.Manifest;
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
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MainActivity extends Activity implements SumUpReader.Listener {

    private static final int PERMISSION_REQUEST = 100;
    private static final long SCAN_MILLIS = 8000;
    private static final int MAX_TEXT_BYTES = 19;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, DeviceItem> devices = new LinkedHashMap<>();

    private TextView statusDot;
    private TextView status;
    private TextView statusDetail;
    private TextView scanHint;
    private TextView readerName;
    private TextView readerModel;
    private TextView batteryValue;
    private TextView softwareValue;
    private TextView bluetoothValue;
    private TextView serialValue;
    private TextView partNumberValue;
    private TextView textCount;
    private TextView cardStatusValue;
    private TextView cardStatusDetail;
    private TextView logView;
    private EditText textInput;
    private EditText amountInput;
    private Switch keepSwitch;
    private Button scanButton;
    private Button disconnectButton;
    private Button refreshInfoButton;
    private Button presetHello;
    private Button presetTap;
    private Button presetThanks;
    private Button showTextButton;
    private Button approvedButton;
    private Button declinedButton;
    private Button demoButton;
    private Button checkCardButton;
    private Button clearLogButton;
    private LinearLayout deviceContainer;
    private LinearLayout readerCard;
    private LinearLayout displayCard;
    private LinearLayout toolsCard;
    private ScrollView logScroll;

    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private SumUpReader reader;

    private final StringBuilder logBuffer = new StringBuilder();
    private final Runnable renderLog = () -> {
        logView.setText(logBuffer.toString());
        logScroll.post(() -> logScroll.scrollTo(0,
                Math.max(0, logView.getHeight() - logScroll.getHeight())));
    };

    private static final class DeviceItem {
        final BluetoothDevice device;
        final String name;
        final String model;
        final int rssi;

        DeviceItem(BluetoothDevice device, String name, String model, int rssi) {
            this.device = device;
            this.name = name;
            this.model = model;
            this.rssi = rssi;
        }

        String displayName() {
            return name == null || name.isEmpty() ? "SumUp reader" : name;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        bindViews();

        textInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateTextCount();
            }
        });

        scanButton.setOnClickListener(v -> scan());
        disconnectButton.setOnClickListener(v -> disconnect());
        refreshInfoButton.setOnClickListener(v -> {
            if (reader != null) {
                reader.refreshReaderInfo();
            }
        });
        presetHello.setOnClickListener(v -> setDisplayText("HELLO SUMUP"));
        presetTap.setOnClickListener(v -> setDisplayText("TAP OR INSERT £5"));
        presetThanks.setOnClickListener(v -> setDisplayText("THANK YOU"));
        showTextButton.setOnClickListener(v -> showText());
        approvedButton.setOnClickListener(v -> sendResult(true));
        declinedButton.setOnClickListener(v -> sendResult(false));
        demoButton.setOnClickListener(v -> simulatePayment());
        checkCardButton.setOnClickListener(v -> {
            if (reader != null) {
                reader.queryCardStatus();
            }
        });
        clearLogButton.setOnClickListener(v -> {
            logBuffer.setLength(0);
            logView.setText("");
            log(getString(R.string.log_cleared));
        });

        setReaderUiEnabled(false);
        updateTextCount();
        log(getString(R.string.log_welcome));
        log("This app cannot create, authorise or settle a payment.");
    }

    private void bindViews() {
        statusDot = findViewById(R.id.statusDot);
        status = findViewById(R.id.status);
        statusDetail = findViewById(R.id.statusDetail);
        scanHint = findViewById(R.id.scanHint);
        readerName = findViewById(R.id.readerName);
        readerModel = findViewById(R.id.readerModel);
        batteryValue = findViewById(R.id.batteryValue);
        softwareValue = findViewById(R.id.softwareValue);
        bluetoothValue = findViewById(R.id.bluetoothValue);
        serialValue = findViewById(R.id.serialValue);
        partNumberValue = findViewById(R.id.partNumberValue);
        textCount = findViewById(R.id.textCount);
        cardStatusValue = findViewById(R.id.cardStatusValue);
        cardStatusDetail = findViewById(R.id.cardStatusDetail);
        logView = findViewById(R.id.log);
        textInput = findViewById(R.id.textInput);
        amountInput = findViewById(R.id.amountInput);
        keepSwitch = findViewById(R.id.keepSwitch);
        scanButton = findViewById(R.id.scanButton);
        disconnectButton = findViewById(R.id.disconnectButton);
        refreshInfoButton = findViewById(R.id.refreshInfoButton);
        presetHello = findViewById(R.id.presetHello);
        presetTap = findViewById(R.id.presetTap);
        presetThanks = findViewById(R.id.presetThanks);
        showTextButton = findViewById(R.id.showTextButton);
        approvedButton = findViewById(R.id.approvedButton);
        declinedButton = findViewById(R.id.declinedButton);
        demoButton = findViewById(R.id.demoButton);
        checkCardButton = findViewById(R.id.checkCardButton);
        clearLogButton = findViewById(R.id.clearLogButton);
        deviceContainer = findViewById(R.id.deviceContainer);
        readerCard = findViewById(R.id.readerCard);
        displayCard = findViewById(R.id.displayCard);
        toolsCard = findViewById(R.id.toolsCard);
        logScroll = findViewById(R.id.logScroll);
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
        if (reader != null) {
            return;
        }
        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            log("Bluetooth is off");
            toast("Bluetooth is off");
            return;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            log("no BLE scanner available");
            return;
        }
        stopScan();
        devices.clear();
        deviceContainer.removeAllViews();
        scanHint.setText(R.string.scanning);
        log("scanning for readers...");

        List<ScanFilter> filters = new ArrayList<>();
        for (java.util.UUID uuid : SumUpReader.allServiceUuids()) {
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
                runOnUiThread(() -> {
                    log("scan failed: " + errorCode);
                    stopScan();
                });
            }
        };
        scanner.startScan(filters, settings, scanCallback);
        main.postDelayed(this::stopScan, SCAN_MILLIS);
        scanButton.setEnabled(false);
        scanButton.setText(R.string.scanning);
    }

    private void addResult(ScanResult result) {
        java.util.UUID service = null;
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
        String address = device.getAddress();
        if (devices.containsKey(address)) {
            return;
        }
        String name = null;
        try {
            name = device.getName();
        } catch (SecurityException ignored) {
        }
        if (name == null && result.getScanRecord() != null) {
            name = result.getScanRecord().getDeviceName();
        }
        DeviceItem item = new DeviceItem(device, name, SumUpReader.modelFor(service), result.getRssi());
        devices.put(address, item);
        runOnUiThread(() -> addDeviceRow(item));
    }

    private void addDeviceRow(DeviceItem item) {
        View row = getLayoutInflater().inflate(R.layout.item_device, deviceContainer, false);
        TextView name = row.findViewById(R.id.deviceName);
        TextView meta = row.findViewById(R.id.deviceMeta);
        name.setText(item.displayName());
        meta.setText(getString(R.string.device_meta,
                item.model + " · " + item.device.getAddress(), item.rssi));
        row.setOnClickListener(v -> connect(item));
        deviceContainer.addView(row);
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
        scanButton.setText(R.string.scan);
        if (reader == null && displaysScanControls()) {
            scanHint.setText(devices.isEmpty() ? R.string.scan_hint_empty : R.string.scan_hint_found);
        }
    }

    private boolean displaysScanControls() {
        return scanButton.getVisibility() == View.VISIBLE;
    }

    private void connect(DeviceItem item) {
        if (!hasPermissions()) {
            requestPermissionsIfNeeded();
            return;
        }
        stopScan();
        disconnect();
        log("connecting to " + item.displayName() + "...");
        statusDot.setTextColor(getColor(R.color.status_busy));
        status.setText(R.string.status_connecting);
        statusDetail.setText(R.string.status_detail_connecting);
        scanButton.setVisibility(View.GONE);
        scanHint.setVisibility(View.GONE);
        deviceContainer.setVisibility(View.GONE);
        disconnectButton.setVisibility(View.VISIBLE);
        disconnectButton.setEnabled(true);
        reader = SumUpReader.connect(this, item.device, this);
    }

    private void disconnect() {
        SumUpReader old = reader;
        reader = null;
        if (old != null) {
            old.close();
        }
        setReaderUiEnabled(false);
        readerCard.setVisibility(View.GONE);
        readerName.setText(R.string.reader_name_fallback);
        readerModel.setText(R.string.value_unknown);
        batteryValue.setText(R.string.value_unknown);
        softwareValue.setText(R.string.value_unknown);
        bluetoothValue.setText(R.string.value_unknown);
        serialValue.setText(R.string.value_unknown);
        partNumberValue.setText(R.string.value_unknown);
        cardStatusValue.setText(R.string.card_not_checked);
        cardStatusValue.setTextColor(getColor(R.color.ink));
        cardStatusDetail.setVisibility(View.GONE);
        disconnectButton.setVisibility(View.GONE);
        scanButton.setVisibility(View.VISIBLE);
        scanHint.setVisibility(View.VISIBLE);
        deviceContainer.setVisibility(View.VISIBLE);
        statusDot.setTextColor(getColor(R.color.status_idle));
        status.setText(R.string.status_idle);
        statusDetail.setText(R.string.status_detail_idle);
        updateTextCount();
    }

    private void setDisplayText(String text) {
        textInput.setText(text);
        textInput.setSelection(textInput.getText().length());
    }

    private void updateTextCount() {
        String text = textInput.getText().toString();
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        boolean tooLong = bytes > MAX_TEXT_BYTES;
        textCount.setText(getString(R.string.text_count, bytes, MAX_TEXT_BYTES));
        textCount.setTextColor(getColor(tooLong ? R.color.danger : R.color.muted));
        showTextButton.setEnabled(reader != null && reader.isReady() && bytes > 0 && !tooLong);
    }

    private void showText() {
        if (reader == null || !reader.isReady()) {
            toast(R.string.error_not_ready);
            return;
        }
        String text = textInput.getText().toString();
        if (text.trim().isEmpty()) {
            toast(R.string.text_empty);
            return;
        }
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_TEXT_BYTES) {
            toast(R.string.text_too_long);
            return;
        }
        reader.sendText(text, keepSwitch.isChecked());
    }

    private void sendResult(boolean approved) {
        if (reader == null || !reader.isReady()) {
            toast(R.string.error_not_ready);
            return;
        }
        reader.sendResult(approved);
    }

    private void simulatePayment() {
        if (reader == null || !reader.isReady()) {
            toast(R.string.error_not_ready);
            return;
        }
        String amount = amountInput.getText().toString().trim();
        if (amount.isEmpty()) {
            toast(R.string.amount_empty);
            return;
        }
        String message = "TAP OR INSERT " + amount;
        if (message.getBytes(StandardCharsets.UTF_8).length > MAX_TEXT_BYTES) {
            toast(R.string.text_too_long);
            return;
        }
        reader.sendSimulatedPayment(amount, true);
    }

    private void setReaderUiEnabled(boolean enabled) {
        displayCard.setAlpha(enabled ? 1f : 0.45f);
        toolsCard.setAlpha(enabled ? 1f : 0.45f);
        setGroupEnabled(displayCard, enabled);
        setGroupEnabled(toolsCard, enabled);
        if (!enabled) {
            showTextButton.setEnabled(false);
        }
    }

    private static void setGroupEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                setGroupEnabled(group.getChildAt(i), enabled);
            }
        }
    }

    private void log(String line) {
        main.post(() -> {
            logBuffer.append(line).append('\n');
            if (logBuffer.length() > 20000) {
                logBuffer.delete(0, logBuffer.length() - 20000);
            }
            main.removeCallbacks(renderLog);
            main.postDelayed(renderLog, 80);
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void toast(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onLog(String line) {
        log(line);
    }

    @Override
    public void onReady(SumUpReader readyReader) {
        runOnUiThread(() -> {
            if (readyReader != reader) {
                return;
            }
            statusDot.setTextColor(getColor(R.color.success));
            status.setText(R.string.status_ready);
            statusDetail.setText(R.string.status_detail_ready);
            readerName.setText(readyReader.getReaderName() == null
                    ? getString(R.string.reader_name_fallback)
                    : readyReader.getReaderName());
            readerModel.setText(readyReader.getReaderModel());
            readerCard.setVisibility(View.VISIBLE);
            scanButton.setVisibility(View.GONE);
            scanHint.setVisibility(View.GONE);
            deviceContainer.setVisibility(View.GONE);
            disconnectButton.setVisibility(View.VISIBLE);
            disconnectButton.setEnabled(true);
            setReaderUiEnabled(true);
            updateTextCount();
            log("reader is ready");
        });
    }

    @Override
    public void onReaderInfo(ReaderInfo info) {
        runOnUiThread(() -> {
            batteryValue.setText(info.batteryText());
            softwareValue.setText(info.firmware);
            bluetoothValue.setText(info.bluetooth);
            serialValue.setText(info.serial);
            partNumberValue.setText(info.partNumber);
            readerCard.setVisibility(View.VISIBLE);
        });
    }

    @Override
    public void onCardStatus(CardStatus cardStatus) {
        runOnUiThread(() -> {
            cardStatusValue.setText(cardStatus.summary());
            cardStatusDetail.setText(cardStatus.detail());
            cardStatusDetail.setVisibility(View.VISIBLE);
            if (cardStatus.cardPresent()) {
                cardStatusValue.setTextColor(getColor(R.color.success));
            } else if (cardStatus.cardMute || !cardStatus.ok) {
                cardStatusValue.setTextColor(getColor(R.color.status_busy));
            } else {
                cardStatusValue.setTextColor(getColor(R.color.ink));
            }
        });
    }

    @Override
    public void onDisconnected() {
        runOnUiThread(() -> {
            if (reader == null) {
                return;
            }
            SumUpReader old = reader;
            reader = null;
            old.close();
            disconnect();
            log("reader disconnected");
        });
    }

    @Override
    public void onError(String message) {
        runOnUiThread(() -> {
            log("error: " + message);
            toast(message);
            if (reader == null || !reader.isReady()) {
                statusDot.setTextColor(getColor(R.color.status_error));
                status.setText(R.string.status_error);
                statusDetail.setText(message);
            }
        });
    }
}
