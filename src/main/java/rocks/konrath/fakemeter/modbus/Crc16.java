package rocks.konrath.fakemeter.modbus;

/** Modbus RTU CRC-16 (polynomial 0xA001, init 0xFFFF). */
public final class Crc16 {

    private static final int[] TABLE = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int crc = i;
            for (int j = 0; j < 8; j++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
            }
            TABLE[i] = crc;
        }
    }

    private Crc16() {
    }

    public static int compute(byte[] data, int offset, int length) {
        int crc = 0xFFFF;
        for (int i = offset; i < offset + length; i++) {
            crc = (crc >>> 8) ^ TABLE[(crc ^ data[i]) & 0xFF];
        }
        return crc;
    }

    /** Checks the CRC of a frame of {@code length} bytes (including the 2 CRC bytes, low byte first). */
    public static boolean check(byte[] frame, int offset, int length) {
        if (length < 4) {
            return false;
        }
        int crc = compute(frame, offset, length - 2);
        return (frame[offset + length - 2] & 0xFF) == (crc & 0xFF)
                && (frame[offset + length - 1] & 0xFF) == (crc >>> 8);
    }

    /** Returns a copy of {@code pdu} with the CRC appended. */
    public static byte[] append(byte[] pdu) {
        byte[] out = new byte[pdu.length + 2];
        System.arraycopy(pdu, 0, out, 0, pdu.length);
        int crc = compute(pdu, 0, pdu.length);
        out[pdu.length] = (byte) (crc & 0xFF);
        out[pdu.length + 1] = (byte) (crc >>> 8);
        return out;
    }
}
