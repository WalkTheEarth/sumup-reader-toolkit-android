package io.github.sumupreader.toolkit;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Wire format for SumUp readers, derived from static analysis of the SumUp
 * Business app 2.195.0.  Plaintext display commands only.
 */
final class Protocol {

    static final int STX = 0x02;
    static final int ETX = 0x03;

    static final int MODULE_READER = 0x01;
    static final int CMD_GET_DEVICE_INFO = 0x01;
    static final int CMD_CARD_STATUS = 0x04;
    static final int CMD_RESULT_DISPLAY = 0x0A;
    static final int CMD_DISPLAY_TEXT = 0x0B;
    static final int CMD_SHOW_TEXT_SCREEN = 0x17;
    static final int CMD_LAUNCH_TRANSACTION = 0x1F;
    static final int MODULE_PROTECTED = 0x02;
    static final int CMD_LEAVE_PROTECTED_SESSION = 0x02;
    static final int MODULE_TERMINATE = 0x90;
    static final int CMD_TERMINATE_TRANSACTION = 0x01;

    static final byte[] DEVICE_INFO_TAGS = hex(
            "C1C2C3C4C5C6C7C8C9CACBCCCDCECFD0DF1FDF20");

    private Protocol() {
    }

    static int crc16(byte[] data, int offset, int length) {
        int crc = 0;
        for (int i = offset; i < offset + length; i++) {
            crc ^= (data[i] & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 0x8000) != 0
                        ? ((crc << 1) ^ 0x1021) & 0xFFFF
                        : (crc << 1) & 0xFFFF;
            }
        }
        return crc;
    }

    static byte[] frame(int module, int command, byte[] data, int seq) {
        int length = 2 + data.length;
        if (length > 0x3FFF) {
            throw new IllegalArgumentException("payload too large");
        }
        byte[] body = new byte[3 + length];
        body[0] = (byte) ((length >> 8) & 0x3F);
        body[1] = (byte) length;
        body[2] = (byte) seq;
        body[3] = (byte) module;
        body[4] = (byte) command;
        System.arraycopy(data, 0, body, 5, data.length);
        int crc = crc16(body, 0, body.length);

        byte[] out = new byte[body.length + 4];
        out[0] = (byte) STX;
        System.arraycopy(body, 0, out, 1, body.length);
        out[out.length - 3] = (byte) (crc >> 8);
        out[out.length - 2] = (byte) crc;
        out[out.length - 1] = (byte) ETX;
        return out;
    }

    static byte[] berLength(int value) {
        if (value < 0x80) {
            return new byte[]{(byte) value};
        }
        int bytes = (32 - Integer.numberOfLeadingZeros(value) + 7) / 8;
        byte[] out = new byte[bytes + 1];
        out[0] = (byte) (0x80 | bytes);
        for (int i = 0; i < bytes; i++) {
            out[bytes - i] = (byte) (value >> (8 * i));
        }
        return out;
    }

    static byte[] tlv(int tag, byte[] value) {
        byte[] length = berLength(value.length);
        byte[] out = new byte[1 + length.length + value.length];
        out[0] = (byte) tag;
        System.arraycopy(length, 0, out, 1, length.length);
        System.arraycopy(value, 0, out, 1 + length.length, value.length);
        return out;
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    /**
     * Air-family display_text (0x010B).  Layout verified against a public
     * capture ("Please remove card", CRC 0x3C62):
     * 00 00 00 01 00 &lt;len+1&gt; &lt;text&gt; 00 FF 08
     */
    static byte[] displayText(String text, int seq) {
        return displayText(text, 8, seq);
    }

    /**
     * Air-family display_text (0x010B).  Layout verified against a public
     * capture ("Please remove card", CRC 0x3C62):
     * 00 00 00 01 00 &lt;len+1&gt; &lt;text&gt; 00 FF &lt;timeout&gt;.
     * The official app uses timeout 00 for its persistent "SumUp PIN+" screen.
     */
    static byte[] displayText(String text, int timeoutSeconds, int seq) {
        byte[] raw = text.getBytes(StandardCharsets.UTF_8);
        if (raw.length + 1 > 0xFF) {
            throw new IllegalArgumentException("text too long");
        }
        int timeout = Math.max(0, Math.min(255, timeoutSeconds));
        byte[] data = concat(
                new byte[]{0x00, 0x00, 0x00, 0x01, 0x00, (byte) (raw.length + 1)},
                raw,
                new byte[]{0x00, (byte) 0xFF, (byte) timeout});
        return frame(MODULE_READER, CMD_DISPLAY_TEXT, data, seq);
    }

    /** Read-only card presence query (0x0104). */
    static byte[] cardStatus(int seq) {
        return frame(MODULE_READER, CMD_CARD_STATUS, new byte[0], seq);
    }

    static byte[] showText(List<String> lines, String totalLabel, boolean centered, int seq) {        int maxRows = totalLabel.isEmpty() ? 6 : 5;
        ByteArrayOutputStream blocks = new ByteArrayOutputStream();
        for (int i = 0; i < Math.min(lines.size(), maxRows); i++) {
            byte[] children = concat(
                    tlv(0xC0, lines.get(i).getBytes(StandardCharsets.UTF_8)),
                    tlv(0xC5, new byte[]{(byte) (centered ? 0x00 : 0x01)}),
                    tlv(0xC7, new byte[]{0x01}),
                    tlv(0xC6, new byte[]{(byte) (i * 48)}));
            byte[] block = tlv(0xE1, children);
            blocks.write(block, 0, block.length);
        }
        if (!totalLabel.isEmpty()) {
            byte[] children = concat(
                    tlv(0xC0, totalLabel.getBytes(StandardCharsets.UTF_8)),
                    tlv(0xC5, new byte[]{0x01}),
                    tlv(0xC7, new byte[]{0x01}),
                    tlv(0xC6, new byte[]{(byte) 240}));
            byte[] block = tlv(0xE1, children);
            blocks.write(block, 0, block.length);
        }
        byte[] body = concat(
                tlv(0xC0, new byte[]{0x00}),
                tlv(0xC1, new byte[]{0x00}),
                tlv(0xE0, blocks.toByteArray()));
        byte[] data = concat(
                new byte[]{(byte) (body.length >> 8), (byte) body.length},
                body);
        return frame(MODULE_READER, CMD_SHOW_TEXT_SCREEN, data, seq);
    }

    static byte[] showResult(boolean approved, int timeoutSeconds, int seq) {
        byte[] data = new byte[]{(byte) (approved ? 0xC3 : 0xC7), 0x00,
                (byte) timeoutSeconds};
        return frame(MODULE_READER, CMD_RESULT_DISPLAY, data, seq);
    }

    static byte[] getDeviceInfo(int seq) {
        return frame(MODULE_READER, CMD_GET_DEVICE_INFO, DEVICE_INFO_TAGS, seq);
    }

    static byte[] leaveProtectedSession(int seq) {
        return frame(MODULE_PROTECTED, CMD_LEAVE_PROTECTED_SESSION, new byte[0], seq);
    }

    static byte[] terminateTransaction(int seq) {
        return frame(MODULE_TERMINATE, CMD_TERMINATE_TRANSACTION, new byte[0], seq);
    }

    /** Apply the 0x0E escape codec used by the Pin+ (GMX) BLE profile. */
    static byte[] stuff(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte value : data) {
            int b = value & 0xFF;
            if (b == 0x00) {
                out.write(0x0C);
            } else if (b == 0x08 || b == 0x0A || b == 0x0C || b == 0x0D || b == 0x0E) {
                out.write(0x0E);
                out.write(b | 0xF0);
            } else {
                out.write(b);
            }
        }
        out.write(0x0E);
        out.write(0x0E);
        return out.toByteArray();
    }

    static byte[] unstuff(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean escaped = false;
        for (byte value : data) {
            int b = value & 0xFF;
            if (escaped) {
                if (b != 0x0E) {
                    out.write(b & 0x0F);
                }
                escaped = false;
            } else if (b == 0x0C) {
                out.write(0);
            } else if (b == 0x0E) {
                escaped = true;
            } else {
                out.write(b);
            }
        }
        return out.toByteArray();
    }

    static byte[] hex(String text) {
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static String hex(byte[] data) {
        StringBuilder out = new StringBuilder(data.length * 3);
        for (byte value : data) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(String.format("%02X", value & 0xFF));
        }
        return out.toString();
    }
}
