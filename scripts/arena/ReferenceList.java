package ca.spottedleaf.moonrise.common.list;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.Arrays;

/** Method donor only. ArenaPatch retains the server class, raw accessors and iterator. */
public final class ReferenceList<E> {
    private Reference2IntOpenHashMap<E> referenceToIndex;
    private E[] references;
    private int count;

    public ReferenceList(E[] empty) {
        references = empty;
        // No early class loading of ServerPlayer during bootstrap.
        if (!empty.getClass().getName().equals("[Lnet.minecraft.server.level.ServerPlayer;")) {
            referenceToIndex = new Reference2IntOpenHashMap<>(2, 0.8f);
            referenceToIndex.defaultReturnValue(Integer.MIN_VALUE);
        }
    }

    // Signature of the original private copy constructor. Do not inject this stub.
    private ReferenceList(E[] array, int size, Reference2IntOpenHashMap<E> index) {
        throw new AssertionError();
    }

    public ReferenceList<E> copy() {
        return new ReferenceList<>(references.clone(), count,
            referenceToIndex == null ? null : referenceToIndex.clone());
    }

    private int arenaIndex(E value) {
        for (int i = 0; i < count; i++) if (references[i] == value) return i;
        return Integer.MIN_VALUE;
    }

    public boolean contains(E value) {
        return referenceToIndex == null ? arenaIndex(value) >= 0 : referenceToIndex.containsKey(value);
    }

    public boolean add(E value) {
        int size = count;
        var index = referenceToIndex;
        if (index == null) {
            if (arenaIndex(value) >= 0) return false;
            if (size == 4) {
                index = new Reference2IntOpenHashMap<>(size + 1, 0.8f);
                index.defaultReturnValue(Integer.MIN_VALUE);
                for (int i = 0; i < size; i++) index.put(references[i], i);
                referenceToIndex = index;
            }
        }
        if (index != null && index.putIfAbsent(value, size) != Integer.MIN_VALUE) return false;
        if (references.length == size) references = Arrays.copyOf(references, (int)Math.max(4L, 2L * size));
        references[size] = value;
        count = size + 1;
        return true;
    }

    public boolean remove(E value) {
        var index = referenceToIndex;
        int at = index == null ? arenaIndex(value) : index.removeInt(value);
        if (at == Integer.MIN_VALUE) return false;
        int last = --count;
        E moved = references[last];
        if (index != null && at != last) index.put(moved, at);
        references[at] = moved;
        references[last] = null;
        return true;
    }

    public void clear() {
        if (referenceToIndex != null) referenceToIndex.clear();
        Arrays.fill(references, 0, count, null);
        count = 0;
    }
}
