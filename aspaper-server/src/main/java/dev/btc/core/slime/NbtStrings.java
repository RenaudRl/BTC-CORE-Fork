package dev.btc.core.slime;

import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;

/**
 * Strings of an NBT tree that the binary NBT format cannot write (6.8): every string and every compound key is written
 * with {@code DataOutput#writeUTF}, which refuses more than 65 535 bytes of modified UTF-8.
 */
public final class NbtStrings {

    /** The most bytes of modified UTF-8 a string may take to be written. */
    public static final int MAX_UTF_BYTES = 0xFFFF;

    private NbtStrings() {
    }

    /**
     * The first string or key of {@code tag} that cannot be written, described by its path and size; {@code null} when
     * every one can.
     */
    public static String firstUnwritable(BinaryTag tag) {
        return find(tag, "");
    }

    private static String find(BinaryTag tag, String path) {
        if (tag instanceof StringBinaryTag string) {
            int bytes = utfBytes(string.value());
            return bytes > MAX_UTF_BYTES ? "string of " + bytes + " bytes at " + (path.isEmpty() ? "/" : path) : null;
        }
        if (tag instanceof CompoundBinaryTag compound) {
            for (String key : compound.keySet()) {
                int bytes = utfBytes(key);
                if (bytes > MAX_UTF_BYTES) return "key of " + bytes + " bytes at " + (path.isEmpty() ? "/" : path);
                String found = find(compound.get(key), path + "/" + key);
                if (found != null) return found;
            }
            return null;
        }
        if (tag instanceof ListBinaryTag list) {
            int index = 0;
            for (BinaryTag element : list) {
                String found = find(element, path + "[" + index++ + "]");
                if (found != null) return found;
            }
        }
        return null;
    }

    /** The size {@code DataOutput#writeUTF} gives {@code value}: 1 byte for 1..127, 2 for 0 and 128..2047, 3 above. */
    private static int utfBytes(String value) {
        if (value.length() * 3L <= MAX_UTF_BYTES) return 0; // cannot be too long: the exact size is not needed
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            bytes += c >= 1 && c <= 0x7F ? 1 : c <= 0x7FF ? 2 : 3;
        }
        return (int) Math.min(bytes, Integer.MAX_VALUE);
    }
}
