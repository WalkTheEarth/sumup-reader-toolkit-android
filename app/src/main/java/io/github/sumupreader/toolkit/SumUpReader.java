package io.github.sumupreader.toolkit;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Minimal BLE transport for SumUp readers, based on static analysis of the
 * SumUp Business app and a public HCI capture.  Display commands only.
 */
public final class SumUpReader {

    public interface Listener {
        void onLog(String line);

        void onReady(SumUpReader reader);

        void onDisconnected();

        void onError(String message);

        void onReaderInfo(ReaderInfo info);

        void onCardStatus(CardStatus status);
    }

    public interface ReplyCallback {
        void onReply(byte[] frame);
    }

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final UUID GAP_NAME = UUID.fromString("00002a00-0000-1000-8000-00805f9b34fb");

    private static final UUID AIR_WRITE = UUID.fromString("b378db85-4ec3-4daa-828e-1b99607bd6a0");
    private static final UUID AIR_READ = UUID.fromString("1f6b14c9-97fa-4f1e-aaa6-7e152fdd04f4");
    private static final UUID AIR_STATUS = UUID.fromString("22ffc547-1bef-48e2-aa87-b87e23ac0bbd");
    private static final UUID AIR_WAKE = UUID.fromString("f953144b-e33a-4079-b202-e3d7c1f3dbb0");
    private static final UUID GMX_DATA = UUID.fromString("d1f4c2d0-f8c2-4565-9349-e0312effd1ee");
    private static final UUID GMX_STATUS = UUID.fromString("d329a8cb-b872-4c13-971b-72bca85ef0cd");
    private static final UUID GMX_WAKE = UUID.fromString("4e6efab4-7028-49d4-8458-95e69a93607d");
    private static final UUID GMX_SINGLE = UUID.fromString("06d1e5e7-79ad-4a71-8faa-373789f7d93c");

    private static final String[][] AIR_SERVICES = {
            {"d839fc3c-84dd-4c36-9126-187b07255125", "3G"},
            {"d839fc3c-84dd-4c36-9126-187b07255126", "Air Lite"},
            {"d839fc3c-84dd-4c36-9126-187b07255127", "Air Pin"},
            {"d839fc3c-84dd-4c36-9126-187b07255128", "Air Lite v2"},
            {"d839fc3c-84dd-4c36-9126-187b07255129", "Air v3"},
            {"d839fc3c-84dd-4c36-9126-187b07255130", "Air v4"},
            {"134441a1-384e-4100-9c1d-d0cff27c5a60", "Solo"},
            {"2d9d68c9-52fa-407b-8a8f-ca406ac390b7", "Solo UL"},
    };
    private static final String[][] PINPLUS_SERVICES = {
            {"bc2f4cc6-aaef-4351-9034-d66268e328f0", "Pin+"},
            {"bc2f4cc6-aaef-4351-9034-d66268e328f1", "Pin+ Wuble"},
            {"e3bbc0ac-6ab5-4d40-a86c-f6ab146c9b4b", "Pin+ CSR"},
            {"e3bbc0ac-6ab5-4d40-a86c-f6ab146c9b4c", "Pin+ CSR wake fix"},
            {"11a7a236-d841-42d1-a99c-061c6e909bf9", "Pin+ Lite"},
            {"11a7a236-d841-42d1-a99c-061c6e909bfa", "Pin+ Lite v2"},
            {"11a7a236-d841-42d1-a99c-061c6e909bfb", "Pin+ CLess"},
    };

    private final Context context;
    private final BluetoothDevice device;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<WriteOp> writeQueue = new ArrayDeque<>();
    private final ByteArrayOutputStream rx = new ByteArrayOutputStream();

    private BluetoothGatt gatt;
    private String family = "";
    private UUID serviceUuid;
    private BluetoothGattCharacteristic writeChar;
    private BluetoothGattCharacteristic dataChar;
    private BluetoothGattCharacteristic statusChar;
    private BluetoothGattCharacteristic wakeChar;
    private String readerName;
    private int seq = 1;
    private boolean ready;
    private boolean dataNotifyEnabled;
    private boolean writing;
    private UUID descriptorTarget;
    private boolean nameReadPending;
    private boolean bondWaitStarted;
    private boolean closed;
    private int lastStatus = -1;

    private int pendingSeq = -1;
    private int pendingModule = -1;
    private int pendingCommand = -1;
    private ReplyCallback pendingCallback;
    private Runnable pendingTimeout;

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothGatt.STATE_CONNECTED) {
                log("connected; discovering services");
                g.discoverServices();
            } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
                log("disconnected");
                ready = false;
                if (!closed) {
                    listener.onDisconnected();
                }
            } else if (status != BluetoothGatt.GATT_SUCCESS && !closed) {
                log("connection state error: " + status);
                listener.onError("connection failed: status " + status);
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onError("service discovery failed: status " + status);
                return;
            }
            pickService(g);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onError("notification setup failed: status " + status);
                return;
            }
            if (descriptorTarget != null && descriptorTarget.equals(descriptor.getCharacteristic().getUuid())) {
                if (dataChar != null && descriptorTarget.equals(dataChar.getUuid())) {
                    dataNotifyEnabled = true;
                    onTransportReady();
                } else {
                    main.postDelayed(SumUpReader.this::readStatus, 300);
                }
            }
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS || ch.getValue() == null) {
                return;
            }
            if (GAP_NAME.equals(ch.getUuid())) {
                readerName = new String(ch.getValue(), StandardCharsets.UTF_8).trim();
                log("reader name: " + readerName);
                if (nameReadPending) {
                    nameReadPending = false;
                    startNotifications();
                }
            } else if (statusChar != null && ch.getUuid().equals(statusChar.getUuid())) {
                handleStatus(ch.getValue());
            }
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] value = ch.getValue();
            if (value == null || value.length == 0) {
                return;
            }
            if (statusChar != null && ch.getUuid().equals(statusChar.getUuid())) {
                handleStatus(value);
            } else if (dataChar != null && ch.getUuid().equals(dataChar.getUuid())) {
                onData(value);
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            writing = false;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onError("write failed: status " + status);
            }
            writeNext();
        }
    };

    private static final class WriteOp {
        final UUID characteristic;
        final byte[] value;

        WriteOp(UUID characteristic, byte[] value) {
            this.characteristic = characteristic;
            this.value = value;
        }
    }

    private SumUpReader(Context context, BluetoothDevice device, Listener listener) {
        this.context = context.getApplicationContext();
        this.device = device;
        this.listener = listener;
    }

    public static SumUpReader connect(Context context, BluetoothDevice device, Listener listener) {
        SumUpReader reader = new SumUpReader(context, device, listener);
        reader.start();
        return reader;
    }

    public static List<UUID> allServiceUuids() {
        List<UUID> result = new ArrayList<>();
        for (String[] entry : AIR_SERVICES) {
            result.add(UUID.fromString(entry[0]));
        }
        for (String[] entry : PINPLUS_SERVICES) {
            result.add(UUID.fromString(entry[0]));
        }
        return result;
    }

    public static String modelFor(UUID serviceUuid) {
        if (serviceUuid == null) {
            return "SumUp reader";
        }
        for (String[][] table : Arrays.asList(AIR_SERVICES, PINPLUS_SERVICES)) {
            for (String[] entry : table) {
                if (UUID.fromString(entry[0]).equals(serviceUuid)) {
                    return entry[1];
                }
            }
        }
        return "SumUp reader";
    }

    public String getReaderName() {
        return readerName;
    }

    public String getReaderModel() {
        return modelFor(serviceUuid);
    }

    public boolean isReady() {
        return ready;
    }

    @SuppressWarnings("MissingPermission")
    private void start() {
        try {
            readerName = device.getName();
        } catch (SecurityException ignored) {
            readerName = null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
        } else {
            gatt = device.connectGatt(context, false, callback);
        }
        if (gatt == null) {
            listener.onError("could not start GATT connection");
        }
    }

    private void pickService(BluetoothGatt g) {
        BluetoothGattService chosen = null;
        for (BluetoothGattService service : g.getServices()) {
            String uuid = service.getUuid().toString().toLowerCase(Locale.ROOT);
            if (classify(uuid) != null) {
                chosen = service;
                family = classify(uuid);
                break;
            }
        }
        if (chosen == null) {
            listener.onError("no known SumUp reader service found");
            return;
        }
        serviceUuid = chosen.getUuid();
        log("service " + serviceUuid + " (" + family + ")");
        if (readerName == null || readerName.isEmpty()) {
            BluetoothGattCharacteristic nameChar = characteristic(GAP_NAME);
            if (nameChar != null && gatt != null) {
                nameReadPending = true;
                if (!gatt.readCharacteristic(nameChar)) {
                    nameReadPending = false;
                }
            }
        }

        if ("air".equals(family)) {
            writeChar = chosen.getCharacteristic(AIR_WRITE);
            dataChar = chosen.getCharacteristic(AIR_READ);
            statusChar = chosen.getCharacteristic(AIR_STATUS);
            wakeChar = chosen.getCharacteristic(AIR_WAKE);
        } else if ("pinplus".equals(family)) {
            writeChar = dataChar = chosen.getCharacteristic(GMX_DATA);
            statusChar = chosen.getCharacteristic(GMX_STATUS);
            wakeChar = chosen.getCharacteristic(GMX_WAKE);
        } else {
            writeChar = dataChar = chosen.getCharacteristic(GMX_SINGLE);
        }

        if (writeChar == null || dataChar == null) {
            listener.onError("reader is missing the expected data characteristics");
            return;
        }
        if (!nameReadPending) {
            startNotifications();
        }
    }

    private void startNotifications() {
        if ("pinplus-single".equals(family)) {
            enableNotifications(dataChar);
        } else if (statusChar != null) {
            enableNotifications(statusChar);
        } else {
            listener.onError("reader is missing the status characteristic");
        }
    }

    private static String classify(String uuid) {
        for (String[] entry : AIR_SERVICES) {
            if (entry[0].equals(uuid)) {
                return "air";
            }
        }
        for (String[] entry : PINPLUS_SERVICES) {
            if (entry[0].equals(uuid)) {
                if (entry[0].startsWith("bc2f4cc6")) {
                    return "pinplus-single";
                }
                return "pinplus";
            }
        }
        return null;
    }

    private BluetoothGattCharacteristic characteristic(UUID uuid) {
        if (gatt == null) {
            return null;
        }
        for (BluetoothGattService service : gatt.getServices()) {
            BluetoothGattCharacteristic ch = service.getCharacteristic(uuid);
            if (ch != null) {
                return ch;
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private void enableNotifications(BluetoothGattCharacteristic characteristic) {
        if (gatt == null || characteristic == null) {
            return;
        }
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            listener.onError("could not enable notifications");
            return;
        }
        BluetoothGattDescriptor descriptor = characteristic.getDescriptor(CCCD);
        if (descriptor == null) {
            listener.onError("notification descriptor missing");
            return;
        }
        descriptorTarget = characteristic.getUuid();
        descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!gatt.writeDescriptor(descriptor)) {
            listener.onError("could not write notification descriptor");
        }
    }

    @SuppressWarnings("MissingPermission")
    private void readStatus() {
        if (gatt == null || statusChar == null) {
            return;
        }
        if (!gatt.readCharacteristic(statusChar)) {
            main.postDelayed(this::readStatus, 400);
        }
    }

    private void handleStatus(byte[] value) {
        if (value.length == 0) {
            return;
        }
        int status = value[0] & 0xFF;
        if (status != lastStatus) {
            lastStatus = status;
            log(String.format(Locale.ROOT, "status 0x%02X", status));
        }
        if (status == 0x30 || status == 0x33) {
            if (wakeChar == null) {
                listener.onError("reader is missing the wake characteristic");
                return;
            }
            if (readerName == null || readerName.isEmpty()) {
                main.postDelayed(() -> handleStatus(value), 500);
                return;
            }
            enqueueWrite(wakeChar.getUuid(), wakePayload());
        } else if (status == 0x31) {
            waitForBondOrReady();
        } else if (status == 0x34) {
            // Official app behaviour: '4' means awake/ready, skip bonding.
            enableDataNotify();
        }
    }

    @SuppressWarnings("MissingPermission")
    private void waitForBondOrReady() {
        if (bondWaitStarted) {
            return;
        }
        int state = device.getBondState();
        if (state == BluetoothDevice.BOND_BONDED) {
            enableDataNotify();
            return;
        }
        bondWaitStarted = true;
        if (state != BluetoothDevice.BOND_BONDING) {
            log("requesting Bluetooth pairing");
            device.createBond();
        }
        pollBond(0);
    }
    @SuppressWarnings("MissingPermission")
    private void pollBond(int attempt) {
        if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
            log("paired");
            enableDataNotify();
            return;
        }
        if (attempt >= 40) {
            listener.onError("pairing timed out; reset the reader's Bluetooth and retry");
            return;
        }
        main.postDelayed(() -> pollBond(attempt + 1), 500);
    }

    private void enableDataNotify() {
        if (dataNotifyEnabled) {
            return;
        }
        log("enabling data notifications");
        enableNotifications(dataChar);
    }

    private void onTransportReady() {
        ready = true;
        listener.onReady(this);
        sendDeviceInfo();
    }

    private byte[] wakePayload() {
        byte[] raw = (readerName == null ? "" : readerName).getBytes(StandardCharsets.UTF_8);
        if ("pinplus".equals(family)) {
            int crc = Protocol.crc16(raw, 0, raw.length);
            return new byte[]{(byte) crc, (byte) (crc >> 8)};
        }
        return raw;
    }

    private int nextSeq() {
        int value = seq;
        seq = (seq + 1) & 0xFF;
        return value;
    }

    public void sendText(String text) {
        sendText(text, false);
    }

    /** Draw text.  keep=true uses timeout 0, which leaves it on screen. */
    public void sendText(String text, boolean keep) {
        if (!ready) {
            listener.onError("reader is not ready");
            return;
        }
        sendCommand(Protocol.displayText(text, keep ? 0 : 8, nextSeq()), frame ->
                log("text reply: " + (frame == null ? "(none)" : Protocol.hex(frame))));
    }

    public void sendResult(boolean approved) {
        if (!ready) {
            listener.onError("reader is not ready");
            return;
        }
        sendCommand(Protocol.showResult(approved, 10, nextSeq()), frame ->
                log("result reply: " + (frame == null ? "(none)" : Protocol.hex(frame))));
    }

    public void sendSimulatedPayment(String amountText) {
        sendSimulatedPayment(amountText, true);
    }

    public void sendSimulatedPayment(String amountText, boolean approved) {
        sendText("TAP OR INSERT " + amountText, true);
        main.postDelayed(() -> {
            if (ready) {
                sendResult(approved);
            }
        }, 3000);
    }

    public void queryCardStatus() {
        if (!ready) {
            listener.onError("reader is not ready");
            return;
        }
        sendCommand(Protocol.cardStatus(nextSeq()), frame -> {
            if (frame == null) {
                log("card status: no reply");
            }
        });
    }

    private void sendDeviceInfo() {
        sendCommand(Protocol.getDeviceInfo(nextSeq()), frame -> {
            log("device info reply: " + (frame == null ? "(none)" : Protocol.hex(frame)));
            main.post(this::queryCardStatus);
        });
    }

    public void refreshReaderInfo() {
        if (!ready) {
            listener.onError("reader is not ready");
            return;
        }
        sendDeviceInfo();
    }

    private void sendCommand(byte[] frame, ReplyCallback callback) {
        if (pendingCallback != null) {
            listener.onError("a command is still in flight");
            return;
        }
        pendingSeq = frame[3] & 0xFF;
        pendingModule = frame[4] & 0xFF;
        pendingCommand = frame[5] & 0xFF;
        pendingCallback = callback;

        byte[] payload = "air".equals(family) ? frame : Protocol.stuff(frame);
        for (int offset = 0; offset < payload.length; offset += 20) {
            byte[] chunk = Arrays.copyOfRange(payload, offset, Math.min(payload.length, offset + 20));
            enqueueWrite(writeChar.getUuid(), chunk);
        }

        pendingTimeout = () -> finishPending(null);
        main.postDelayed(pendingTimeout, 6000);
    }

    private void finishPending(byte[] frame) {
        if (pendingCallback == null) {
            return;
        }
        ReplyCallback callback = pendingCallback;
        pendingCallback = null;
        if (pendingTimeout != null) {
            main.removeCallbacks(pendingTimeout);
            pendingTimeout = null;
        }
        callback.onReply(frame);
    }

    private void enqueueWrite(UUID characteristic, byte[] value) {
        writeQueue.add(new WriteOp(characteristic, value));
        writeNext();
    }

    @SuppressWarnings("deprecation")
    private void writeNext() {
        if (writing || writeQueue.isEmpty() || gatt == null) {
            return;
        }
        WriteOp op = writeQueue.remove();
        BluetoothGattCharacteristic ch = characteristic(op.characteristic);
        if (ch == null) {
            listener.onError("characteristic disappeared");
            return;
        }
        writing = true;
        boolean started;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            started = gatt.writeCharacteristic(ch, op.value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                    == BluetoothStatusCodes.SUCCESS;
        } else {
            ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            ch.setValue(op.value);
            started = gatt.writeCharacteristic(ch);
        }
        if (!started) {
            writing = false;
            listener.onError("could not queue GATT write");
        }
    }

    private void onData(byte[] value) {
        rx.write(value, 0, value.length);
        if ("air".equals(family)) {
            drainAir();
        } else {
            drainStuffed();
        }
    }

    private void drainAir() {
        while (true) {
            byte[] buffer = rx.toByteArray();
            if (buffer.length < 3) {
                return;
            }
            int length = ((buffer[1] & 0x3F) << 8) | (buffer[2] & 0xFF);
            int total = length + 7;
            if (buffer.length < total) {
                return;
            }
            byte[] frame = Arrays.copyOfRange(buffer, 0, total);
            rx.reset();
            rx.write(buffer, total, buffer.length - total);
            handleFrame(frame);
        }
    }

    private void drainStuffed() {
        byte[] buffer = rx.toByteArray();
        for (int i = 0; i + 1 < buffer.length; i++) {
            if ((buffer[i] & 0xFF) == 0x0E && (buffer[i + 1] & 0xFF) == 0x0E) {
                byte[] stuffed = Arrays.copyOfRange(buffer, 0, i + 2);
                byte[] frame = Protocol.unstuff(stuffed);
                rx.reset();
                rx.write(buffer, i + 2, buffer.length - (i + 2));
                handleFrame(frame);
                drainStuffed();
                return;
            }
        }
    }

    private void handleFrame(byte[] frame) {
        if (frame.length < 8 || (frame[0] & 0xFF) != 0x02) {
            return;
        }
        int length = ((frame[1] & 0x3F) << 8) | (frame[2] & 0xFF);
        if (frame.length != length + 7) {
            return;
        }
        int messageSeq = frame[3] & 0xFF;
        int module = frame[4] & 0xFF;
        int command = frame[5] & 0xFF;
        log(String.format(Locale.ROOT, "rx seq=%d module=0x%02X cmd=0x%02X %s",
                messageSeq, module, command, Protocol.hex(frame)));
        if (module == Protocol.MODULE_READER && command == Protocol.CMD_GET_DEVICE_INFO) {
            ReaderInfo info = ReaderInfo.parse(frame);
            if (info != null && info.hasData()) {
                main.post(() -> listener.onReaderInfo(info));
            }
        } else if (module == Protocol.MODULE_READER && command == Protocol.CMD_CARD_STATUS) {
            CardStatus status = CardStatus.parse(frame);
            if (status != null) {
                main.post(() -> listener.onCardStatus(status));
            }
        }
        if (pendingCallback == null || messageSeq != pendingSeq) {
            return;
        }
        if (module == 0x80) {
            finishPending(frame);
            return;
        }
        if (module == pendingModule && command == pendingCommand) {
            finishPending(frame);
        }
    }

    @SuppressWarnings("MissingPermission")
    public void close() {
        closed = true;
        ready = false;
        if (pendingTimeout != null) {
            main.removeCallbacks(pendingTimeout);
        }
        pendingCallback = null;
        writeQueue.clear();
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
            gatt = null;
        }
    }

    private void log(String line) {
        main.post(() -> listener.onLog(line));
    }
}
