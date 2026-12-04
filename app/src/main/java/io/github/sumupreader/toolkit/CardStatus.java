package io.github.sumupreader.toolkit;

/** Parsed card_status (0x0104) response. */
final class CardStatus {

    final boolean ok;
    final boolean cardMute;
    final int status;
    final int flags;
    final boolean chipAvailable;
    final boolean chipSource;
    final boolean magstripe;

    private CardStatus(int status, int flags) {
        this.status = status;
        this.ok = status == 0;
        this.cardMute = status == 0xFFD5;
        this.flags = flags;
        this.chipAvailable = (flags & 0x01) != 0;
        this.chipSource = (flags & 0x40) != 0;
        this.magstripe = (flags & 0x80) != 0;
    }

    static CardStatus parse(byte[] frame) {
        if (frame == null || frame.length < 8 || (frame[4] & 0xFF) != 0x01
                || (frame[5] & 0xFF) != 0x04) {
            return null;
        }
        int length = ((frame[1] & 0x3F) << 8) | (frame[2] & 0xFF);
        int end = Math.min(frame.length - 3, length + 4);
        if (end < 8) {
            return null;
        }
        int status = ((frame[6] & 0xFF) << 8) | (frame[7] & 0xFF);
        int flags = end > 8 ? frame[8] & 0xFF : 0;
        return new CardStatus(status, flags);
    }

    boolean cardPresent() {
        return ok && (chipAvailable || chipSource || magstripe);
    }

    String summary() {
        if (cardMute) {
            return "Card detection is muted";
        }
        if (!ok) {
            return String.format("Reader returned status 0x%04X", status);
        }
        if (!(chipAvailable || chipSource || magstripe)) {
            return "No card detected";
        }
        StringBuilder out = new StringBuilder("Card present");
        if (chipSource) {
            out.append(" · chip");
        }
        if (magstripe) {
            out.append(" · magstripe");
        }
        if (chipAvailable && !chipSource) {
            out.append(" · contactless or chip slot");
        }
        return out.toString();
    }

    String detail() {
        return String.format("status 0x%04X · flags 0x%02X", status, flags);
    }
}
