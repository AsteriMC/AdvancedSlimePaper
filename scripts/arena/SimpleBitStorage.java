package net.minecraft.util;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;

/** Offline donor only. Preserve the server's own code for other storage sizes. */
final class SimpleBitStorage {
    private static Int2ObjectOpenHashMap<ShortArrayList> asteri$countSection(long[] words) {
        int[] sizes = new int[16];
        for (long word : words) {
            int first = (int)word & 15;
            if (word == first * 0x1111111111111111L) {
                sizes[first] += 16;
            } else {
                for (int i = 0; i < 16; i++, word >>>= 4) sizes[(int)word & 15]++;
            }
        }
        var result = new Int2ObjectOpenHashMap<ShortArrayList>(16);
        short[][] slots = new short[16][];
        int[] cursor = new int[16];
        int pos = 0;
        for (long word : words) {
            for (int i = 0; i < 16; i++, word >>>= 4) {
                int id = (int)word & 15;
                short[] values = slots[id];
                if (values == null) {
                    values = slots[id] = new short[sizes[id]];
                    result.put(id, ShortArrayList.wrap(values));
                }
                values[cursor[id]++] = (short)pos++;
            }
        }
        return result;
    }
}
