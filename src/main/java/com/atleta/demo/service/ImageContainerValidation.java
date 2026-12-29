package com.atleta.demo.service;

import java.util.zip.CRC32;

/**
 * Checks bounded container framing, not pixel decoding or malware detection.
 * Unknown metadata chunks are preserved and supported WebP frames may be animated.
 */
final class ImageContainerValidation {
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private ImageContainerValidation() {}

    static boolean valid(String extension, byte[] bytes) {
        return switch (extension) {
            case "png" -> png(bytes);
            case "jpg" -> jpeg(bytes);
            case "webp" -> webp(bytes);
            default -> false;
        };
    }

    private static boolean png(byte[] bytes) {
        if (!pngHeader(bytes)) return false;
        boolean imageData = false;
        int offset = PNG_MAGIC.length;
        while (offset <= bytes.length - 12) {
            long length = uint32(bytes, offset, false);
            if (length > bytes.length - offset - 12) return false;
            int end = offset + 12 + (int) length;
            if (!pngCrcValid(bytes, offset, end)) return false;
            if (tag(bytes, offset + 4, "IEND")) {
                return pngEndValid(imageData, length, end, bytes.length);
            }
            if (pngImageData(bytes, offset, length)) imageData = true;
            offset = end;
        }
        return false;
    }

    private static boolean pngEndValid(boolean imageData, long length, int end, int total) {
        return imageData && length == 0 && end == total;
    }

    private static boolean pngImageData(byte[] bytes, int offset, long length) {
        return tag(bytes, offset + 4, "IDAT") && length > 0;
    }

    private static boolean pngHeader(byte[] bytes) {
        if (bytes.length < 33) return false;
        for (int i = 0; i < PNG_MAGIC.length; i++) {
            if (bytes[i] != PNG_MAGIC[i]) return false;
        }
        return uint32(bytes, 8, false) == 13 && tag(bytes, 12, "IHDR");
    }

    private static boolean pngCrcValid(byte[] bytes, int offset, int end) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset + 4, end - offset - 8);
        return crc.getValue() == uint32(bytes, end - 4, false);
    }

    private static boolean jpeg(byte[] bytes) {
        if (bytes.length < 4 || unsigned(bytes[0]) != 0xFF || unsigned(bytes[1]) != 0xD8) return false;
        JpegCursor cursor = new JpegCursor();
        while (cursor.offset < bytes.length && !cursor.finished) {
            if (!consumeJpegMarker(bytes, cursor)) return false;
        }
        return cursor.finished && cursor.hasFrame && cursor.hasScan;
    }

    private static final class JpegCursor {
        int offset = 2;
        boolean hasFrame;
        boolean hasScan;
        boolean finished;
    }

    private static boolean consumeJpegMarker(byte[] bytes, JpegCursor cursor) {
        int codeAt = jpegCodePosition(bytes, cursor.offset);
        if (codeAt < 0) return false;
        int marker = unsigned(bytes[codeAt]);
        if (marker == 0xD9) {
            cursor.finished = true;
            return true;
        }
        if (marker == 0x01) {
            cursor.offset = codeAt + 1;
            return true;
        }
        int end = jpegSegmentEnd(bytes, codeAt);
        if (end < 0) return false;
        if (isJpegFrame(marker) && end - codeAt >= 9) cursor.hasFrame = true;
        cursor.offset = end;
        if (marker == 0xDA) return consumeJpegScan(bytes, cursor, codeAt, end);
        return true;
    }

    private static boolean consumeJpegScan(byte[] bytes, JpegCursor cursor, int codeAt, int end) {
        if (end - codeAt < 7) return false;
        int next = nextJpegScanMarker(bytes, end);
        if (next <= end) return false;
        cursor.hasScan = true;
        cursor.offset = next;
        return true;
    }

    private static int jpegCodePosition(byte[] bytes, int offset) {
        if (offset >= bytes.length || unsigned(bytes[offset]) != 0xFF) return -1;
        int position = offset + 1;
        while (position < bytes.length && unsigned(bytes[position]) == 0xFF) position++;
        return position < bytes.length ? position : -1;
    }

    private static int jpegSegmentEnd(byte[] bytes, int codeAt) {
        if (codeAt > bytes.length - 3) return -1;
        int length = (unsigned(bytes[codeAt + 1]) << 8) | unsigned(bytes[codeAt + 2]);
        if (length < 2 || length > bytes.length - codeAt - 1) return -1;
        return codeAt + 1 + length;
    }

    private static boolean isJpegFrame(int marker) {
        return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
    }

    private static int nextJpegScanMarker(byte[] bytes, int offset) {
        for (int position = offset; position < bytes.length; position++) {
            if (unsigned(bytes[position]) != 0xFF) continue;
            int codeAt = jpegCodePosition(bytes, position);
            if (codeAt < 0) return -1;
            int marker = unsigned(bytes[codeAt]);
            if (marker != 0 && !restartMarker(marker)) return position;
            position = codeAt;
        }
        return -1;
    }

    private static boolean restartMarker(int marker) {
        return marker >= 0xD0 && marker <= 0xD7;
    }

    private static boolean webp(byte[] bytes) {
        return bytes.length >= 20 && tag(bytes, 0, "RIFF") && tag(bytes, 8, "WEBP")
                && uint32(bytes, 4, true) == bytes.length - 8L
                && webpChunks(bytes, 12, bytes.length, true);
    }

    private static boolean webpChunks(byte[] bytes, int offset, int end, boolean allowAnimation) {
        boolean imageData = false;
        while (offset <= end - 8) {
            long length = uint32(bytes, offset + 4, true);
            long padded = length + (length & 1);
            if (padded > end - offset - 8) return false;
            if (webpImageChunk(bytes, offset, (int) length, allowAnimation)) imageData = true;
            offset += 8 + (int) padded;
        }
        return imageData && offset == end;
    }

    private static boolean webpImageChunk(byte[] bytes, int offset, int length, boolean allowAnimation) {
        int start = offset + 8;
        if (tag(bytes, offset, "VP8 ")) return validLossyHeader(bytes, start, length);
        if (tag(bytes, offset, "VP8L")) return length > 5 && unsigned(bytes[start]) == 0x2F;
        return allowAnimation && tag(bytes, offset, "ANMF") && length > 16
                && webpChunks(bytes, start + 16, start + length, false);
    }

    private static boolean validLossyHeader(byte[] bytes, int start, int length) {
        return length > 10 && unsigned(bytes[start + 3]) == 0x9D
                && unsigned(bytes[start + 4]) == 0x01 && unsigned(bytes[start + 5]) == 0x2A;
    }

    private static boolean tag(byte[] bytes, int offset, String tag) {
        for (int i = 0; i < tag.length(); i++) {
            if (unsigned(bytes[offset + i]) != tag.charAt(i)) return false;
        }
        return true;
    }

    private static long uint32(byte[] bytes, int offset, boolean littleEndian) {
        long value = 0;
        for (int i = 0; i < 4; i++) {
            int shift = (littleEndian ? i : 3 - i) * 8;
            value |= (long) unsigned(bytes[offset + i]) << shift;
        }
        return value;
    }

    private static int unsigned(byte value) {
        return value & 0xFF;
    }
}
