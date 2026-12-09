package rocks.konrath.fakemeter.modbus;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Crc16Test {

    @Test
    void knownVector() {
        // classic example: read 10 holding registers from slave 1 at address 0
        byte[] frame = HexFormat.of().parseHex("01030000000AC5CD");
        assertTrue(Crc16.check(frame, 0, frame.length));
        assertArrayEquals(frame, Crc16.append(HexFormat.of().parseHex("01030000000A")));
    }

    @Test
    void detectsCorruption() {
        byte[] frame = HexFormat.of().parseHex("01030000000AC5CE");
        assertFalse(Crc16.check(frame, 0, frame.length));
    }
}
