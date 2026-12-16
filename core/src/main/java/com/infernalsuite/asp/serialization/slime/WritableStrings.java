package com.infernalsuite.asp.serialization.slime;

import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;

import java.util.function.Consumer;

/**
 * BTC-CORE (7.12): the NBT format writes every string and every key of a compound with {@code DataOutput#writeUTF}, which
 * refuses more than 65 535 bytes of modified UTF-8. One such string, put by a plugin in the data of a chunk, of the world or
 * of a stored block entity, failed the save of the whole world at every autosave. The tag is written with that string cut,
 * at a character boundary, to as much of it as fits.
 */
public final class WritableStrings {

    /** The most bytes of modified UTF-8 {@code writeUTF} writes. */
    public static final int MAX_UTF_BYTES = 0xFFFF;

    /** The longest path the line of the console carries. */
    private static final int MAX_PATH = 128;

    private WritableStrings() {
    }

    /** {@code tag} with every string and key {@code writeUTF} refuses cut; {@code report} gets one line for each. */
    public static CompoundBinaryTag writable(CompoundBinaryTag tag, Consumer<String> report) {
        return (CompoundBinaryTag) writable(tag, "", report);
    }

    private static BinaryTag writable(BinaryTag tag, String path, Consumer<String> report) {
        if (tag instanceof StringBinaryTag string) {
            String value = string.value();
            String cut = cut(value);
            if (cut == value) return tag;
            report.accept(describe(value, cut, "string", path));
            return StringBinaryTag.stringBinaryTag(cut);
        }
        if (tag instanceof CompoundBinaryTag compound) {
            CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
            for (String key : compound.keySet()) {
                String writableKey = cut(key);
                if (writableKey != key) report.accept(describe(key, writableKey, "key", path));
                builder.put(writableKey, writable(compound.get(key), path + "/" + writableKey, report));
            }
            return builder.build();
        }
        if (tag instanceof ListBinaryTag list) {
            ListBinaryTag.Builder<BinaryTag> builder = ListBinaryTag.heterogeneousListBinaryTag(list.size());
            int index = 0;
            for (BinaryTag element : list) {
                builder.add(writable(element, path + "[" + index++ + "]", report));
            }
            return list.isEmpty() ? list : builder.build();
        }
        return tag;
    }

    /** {@code value} itself when {@code writeUTF} writes it, else its longest prefix that it writes, never half a surrogate pair. */
    public static String cut(String value) {
        int length = value.length();
        if (length <= MAX_UTF_BYTES / 3) return value; // at most 3 bytes a character
        int bytes = 0;
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            int size = c >= 1 && c <= 0x7F ? 1 : c <= 0x7FF ? 2 : 3;
            if (bytes + size > MAX_UTF_BYTES) {
                int end = i > 0 && Character.isHighSurrogate(value.charAt(i - 1)) ? i - 1 : i;
                return value.substring(0, end);
            }
            bytes += size;
        }
        return value;
    }

    /** The size {@code writeUTF} gives {@code value}. */
    public static long utfBytes(String value) {
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            bytes += c >= 1 && c <= 0x7F ? 1 : c <= 0x7FF ? 2 : 3;
        }
        return bytes;
    }

    private static String describe(String value, String cut, String what, String path) {
        return "a " + what + " of " + utfBytes(value) + " bytes at " + clean(path.isEmpty() ? "/" : path) + " cut to " + utfBytes(cut) + " bytes";
    }

    /** The path comes from keys anyone may have chosen: no control character or line separator reaches the console, and it is short. */
    static String clean(String text) {
        int length = Math.min(text.length(), MAX_PATH);
        StringBuilder clean = new StringBuilder(length + 3);
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            int type = Character.getType(c);
            clean.append(type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR ? '?' : c);
        }
        if (text.length() > MAX_PATH) clean.append("...");
        return clean.toString();
    }
}
