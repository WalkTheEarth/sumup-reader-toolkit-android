package io.github.sumupreader.toolkit;

/** Dependency-free protocol self-check: javac + java, no Android needed. */
public final class ProtocolSelfTest {

    public static void main(String[] args) {
        byte[] frame = Protocol.displayText("Please remove card", 0x06);
        String actual = Protocol.hex(frame).replace(" ", "");
        String expected =
                "02001D06010B000000010013" +
                "506C656173652072656D6F76652063617264" +
                "00FF08" +
                "3C62" +
                "03";
        if (!actual.equalsIgnoreCase(expected)) {
            throw new AssertionError("display_text capture mismatch: " + actual);
        }
        int crc = Protocol.crc16("123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0, 9);
        if (crc != 0x31C3) {
            throw new AssertionError("CRC check value mismatch: " + Integer.toHexString(crc));
        }
        if (Protocol.crc16(frame, 1, frame.length - 4) != 0x3C62) {
            throw new AssertionError("frame CRC mismatch");
        }

        byte[] keep = Protocol.displayText("HELLO", 0, 3);
        if ((keep[keep.length - 4] & 0xFF) != 0) {
            throw new AssertionError("persistent display timeout is not zero");
        }

        byte[] cardFrame = Protocol.frame(1, 4, new byte[]{0x00, 0x00, 0x01}, 9);
        CardStatus card = CardStatus.parse(cardFrame);
        if (card == null || !card.ok || !card.chipAvailable || !card.cardPresent()) {
            throw new AssertionError("card_status parse failed");
        }

        byte[] muteFrame = Protocol.frame(1, 4, new byte[]{(byte) 0xFF, (byte) 0xD5}, 9);
        CardStatus mute = CardStatus.parse(muteFrame);
        if (mute == null || !mute.cardMute) {
            throw new AssertionError("card mute parse failed");
        }

        byte[] infoData = Protocol.concat(
                new byte[]{0x00, 0x00},
                Protocol.tlv(0xC1, new byte[]{0x00, 0x07, 0x1E}),
                Protocol.tlv(0xC7, new byte[]{0x00, 0x00, 0x00, 0x12, 0x34}),
                Protocol.tlv(0xC6, new byte[]{'4', '0', '3', '0'}),
                Protocol.tlv(0xCC, new byte[]{85}),
                Protocol.tlv(0xD0, new byte[]{1, 2, 3}));
        ReaderInfo info = ReaderInfo.parse(Protocol.frame(1, 1, infoData, 4));
        if (info == null || !"7.30".equals(info.firmware)
                || !"000000001165".equals(info.serial)
                || !"4030".equals(info.partNumber)
                || info.battery != 85
                || !"1.2.3".equals(info.bluetooth)) {
            throw new AssertionError("device info parse failed");
        }

        System.out.println("protocol self-test OK");
    }
}
