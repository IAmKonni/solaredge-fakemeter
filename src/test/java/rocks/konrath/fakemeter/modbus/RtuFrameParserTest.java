package rocks.konrath.fakemeter.modbus;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RtuFrameParserTest {

    private static byte[] req(int unit, int fc, int start, int count) {
        return Crc16.append(new byte[]{(byte) unit, (byte) fc, (byte) (start >> 8), (byte) start,
                (byte) (count >> 8), (byte) count});
    }

    private static void feed(RtuFrameParser p, byte[]... parts) {
        for (byte[] b : parts) {
            p.append(b, b.length);
        }
    }

    @Test
    void parsesSingleRequestDeliveredInChunks() {
        byte[] r = req(2, 3, 1000, 34);
        RtuFrameParser p = new RtuFrameParser();
        p.append(r, 3);
        assertNull(p.nextRequest());
        byte[] rest = new byte[r.length - 3];
        System.arraycopy(r, 3, rest, 0, rest.length);
        feed(p, rest);
        assertArrayEquals(r, p.nextRequest());
        assertEquals(0, p.buffered());
    }

    @Test
    void skipsResponsesOfOtherSlavesAndGarbage() {
        byte[] otherResponse = Crc16.append(new byte[]{1, 3, 4, 0x11, 0x22, 0x33, 0x44});
        byte[] ours = req(2, 4, 1100, 82);
        RtuFrameParser p = new RtuFrameParser();
        feed(p, new byte[]{(byte) 0xFF, 0x00}, otherResponse, ours);
        assertArrayEquals(ours, p.nextRequest());
        assertNull(p.nextRequest());
    }

    @Test
    void parsesWriteMultiple() {
        byte[] w = Crc16.append(HexFormat.of().parseHex("02100662000204000A0014"));
        RtuFrameParser p = new RtuFrameParser();
        feed(p, w);
        assertArrayEquals(w, p.nextRequest());
    }

    @Test
    void parsesBackToBackRequests() {
        byte[] a = req(1, 3, 40000, 2);
        byte[] b = req(2, 3, 1000, 34);
        RtuFrameParser p = new RtuFrameParser();
        feed(p, a, b);
        assertArrayEquals(a, p.nextRequest());
        assertArrayEquals(b, p.nextRequest());
    }
}
