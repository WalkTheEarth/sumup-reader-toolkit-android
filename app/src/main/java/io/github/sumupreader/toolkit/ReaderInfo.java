package io.github.sumupreader.toolkit;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Parsed get_device_info (0x0101) response. */
final class ReaderInfo {

    final Map<Integer, byte[]> values = new HashMap<>();

    String firmware = "—";
    String bluetooth = "—";
    String baseFirmware = "—";
    String serial = "—";
    String partNumber = "—";
    String displayVersion = "—";
    int battery = -1;
    int transactionState = -1;
    int maxPayload = -1;
    int linkState = -1;
    int autoOff = -1;

    private ReaderInfo() {
    }

    static ReaderInfo parse(byte[] frame) {
        if (frame == null || frame.length < 8 || (frame[0] & 0xFF) != 0x02
                || (frame[4] & 0xFF) != 0x01 || (frame[5] & 0xFF) != 0x01) {
            return null;
        }
        int length = ((frame[1] & 0x3F) << 8) | (frame[2] & 0xFF);
        int end = Math.min(frame.length - 3, length + 4);
        if (end < 8) {
            return null;
        }
        ReaderInfo info = new ReaderInfo();
        int pos = 8; // after status(2) and STX/length/seq/module/cmd/status
        while (pos + 2 <= end) {
            int tag = frame[pos++] & 0xFF;
            if (tag == 0xDF) {
                break;
            }
            int first = frame[pos++] & 0xFF;
            int len = first;
            if ((first & 0x80) != 0) {
                int count = first & 0x7F;
                if (count == 0 || pos + count > end) {
                    break;
                }
                len = 0;
                for (int i = 0; i < count; i++) {
                    len = (len << 8) | (frame[pos++] & 0xFF);
                }
            }
            if (len < 0 || pos + len > end) {
                break;
            }
            byte[] value = Arrays.copyOfRange(frame, pos, pos + len);
            pos += len;
            info.values.put(tag, value);
            switch (tag) {
                case 0xC1:
                    info.firmware = version(value);
                    break;
                case 0xC6:
                    info.partNumber = printable(value);
                    break;
                case 0xC7:
                    info.serial = serial(value);
                    break;
                case 0xC8:
                    info.displayVersion = printable(value);
                    break;
                case 0xC9:
                    info.transactionState = value.length > 0 ? value[0] & 0xFF : -1;
                    break;
                case 0xCA:
                    info.maxPayload = value.length >= 2
                            ? ((value[0] & 0xFF) << 8) | (value[1] & 0xFF)
                            : value.length == 1 ? value[0] & 0xFF : -1;
                    break;
                case 0xCB:
                    info.linkState = value.length > 0 ? value[0] & 0xFF : -1;
                    break;
                case 0xCC:
                    info.battery = value.length > 0 ? value[0] & 0xFF : -1;
                    break;
                case 0xCD:
                    info.autoOff = value.length > 0 ? value[0] & 0xFF : -1;
                    break;
                case 0xCE:
                    info.baseFirmware = version(value);
                    break;
                case 0xD0:
                    info.bluetooth = version(value);
                    break;
                default:
                    break;
            }
        }
        return info;
    }

    boolean hasData() {
        return !values.isEmpty();
    }

    String batteryText() {
        if (battery < 0 || battery == 0xFF) {
            return "—";
        }
        return battery + "%";
    }

    private static String version(byte[] value) {
        int start = 0;
        while (start < value.length && value[start] == 0) {
            start++;
        }
        if (start == value.length) {
            return "0";
        }
        StringBuilder out = new StringBuilder();
        for (int i = start; i < value.length; i++) {
            if (out.length() > 0) {
                out.append('.');
            }
            out.append(value[i] & 0xFF);
        }
        return out.toString();
    }

    private static String serial(byte[] value) {
        if (value.length == 5) {
            long raw = 0;
            for (byte b : value) {
                raw = (raw << 8) | (b & 0xFF);
            }
            return String.format(Locale.ROOT, "%012d", raw >> 2);
        }
        return Protocol.hex(value);
    }

    private static String printable(byte[] value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value) {
            int c = b & 0xFF;
            if (c >= 0x20 && c < 0x7F) {
                out.append((char) c);
            }
        }
        String text = out.toString().trim();
        while (text.startsWith(":")) {
            text = text.substring(1);
        }
        if (text.endsWith("\"")) {
            text = text.substring(0, text.length() - 1);
        }
        return text.isEmpty() ? "—" : text;
    }
}
