package rocks.konrath.fakemeter.modbus;

import java.util.Arrays;

/**
 * Splits a raw RS485 byte stream into Modbus RTU request frames.
 *
 * <p>USB-RS485 adapters make the classic 3.5-character silence detection unreliable, so frames
 * are delimited by their length (derived from the function code) and validated by CRC. Responses
 * of other slaves on the same bus are recognised and skipped. On garbage the parser re-synchronises
 * byte by byte; the caller additionally clears the buffer after a period of silence.
 */
public final class RtuFrameParser {

    private byte[] buf = new byte[512];
    private int len;

    public void append(byte[] data, int count) {
        if (len + count > buf.length) {
            if (len + count > 4096) {
                // something is badly wrong, start over
                len = 0;
            } else {
                buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + count));
            }
        }
        System.arraycopy(data, 0, buf, len, count);
        len += count;
    }

    public int buffered() {
        return len;
    }

    public void clear() {
        len = 0;
    }

    /**
     * Returns the next complete, CRC-valid request frame (including address and CRC), or
     * {@code null} if more data is needed.
     */
    public byte[] nextRequest() {
        while (len >= 4) {
            int fc = buf[1] & 0xFF;
            int reqLen = requestLength(fc);
            int respLen = responseLength(fc);
            boolean needMore = false;

            if (reqLen > 0) {
                if (len >= reqLen) {
                    if (Crc16.check(buf, 0, reqLen)) {
                        return take(reqLen);
                    }
                } else {
                    needMore = true;
                }
            } else if (reqLen == 0) {
                needMore = true;
            }

            if (respLen > 0) {
                if (len >= respLen) {
                    if (Crc16.check(buf, 0, respLen)) {
                        drop(respLen); // response of some other slave (or our own echo)
                        continue;
                    }
                } else {
                    needMore = true;
                }
            } else if (respLen == 0) {
                needMore = true;
            }

            if (needMore) {
                return null;
            }
            drop(1); // no valid interpretation: resync
        }
        return null;
    }

    /** @return frame length, 0 if more bytes are needed to tell, -1 if not a known request */
    private int requestLength(int fc) {
        return switch (fc) {
            case 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x08 -> 8;
            case 0x0F, 0x10 -> len >= 7 ? 9 + (buf[6] & 0xFF) : 0;
            case 0x11 -> 4;
            case 0x2B -> 7;
            default -> -1;
        };
    }

    private int responseLength(int fc) {
        if ((fc & 0x80) != 0) {
            return 5;
        }
        return switch (fc) {
            case 0x01, 0x02, 0x03, 0x04 -> len >= 3 ? 5 + (buf[2] & 0xFF) : 0;
            case 0x05, 0x06, 0x0F, 0x10 -> 8;
            default -> -1;
        };
    }

    private byte[] take(int n) {
        byte[] frame = Arrays.copyOf(buf, n);
        drop(n);
        return frame;
    }

    private void drop(int n) {
        System.arraycopy(buf, n, buf, 0, len - n);
        len -= n;
    }
}
