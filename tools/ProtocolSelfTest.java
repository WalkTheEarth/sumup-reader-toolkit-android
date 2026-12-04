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
        System.out.println("protocol self-test OK");
    }
}
