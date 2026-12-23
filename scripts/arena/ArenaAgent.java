import java.lang.instrument.*;
import java.security.*;
import java.util.HexFormat;

/** Serve only offline-verified replacement classes for the exact server build. */
public final class ArenaAgent implements ClassFileTransformer {
    private static final String INDEX = "ca/spottedleaf/moonrise/common/misc/NearbyPlayers";
    private static final String CHUNK = INDEX + "$TrackedChunk";
    // If the outer class was unsupported or the nested class loaded first, retain both writes.
    private volatile ClassLoader readerLoader;
    private final boolean storageOnly;
    private ArenaAgent(boolean storageOnly) { this.storageOnly = storageOnly; }
    public static void premain(String args, Instrumentation instrumentation) {
        instrumentation.addTransformer(new ArenaAgent("storage".equals(args)));
    }
    @Override public byte[] transform(ClassLoader loader, String name, Class<?> type,
                                     ProtectionDomain domain, byte[] bytes) {
        if (storageOnly && !"com/infernalsuite/asp/level/SlimeInMemoryWorld".equals(name)) return null;
        if (!"ca/spottedleaf/moonrise/common/list/ReferenceList".equals(name)
            && !"net/minecraft/util/SimpleBitStorage".equals(name)
            && !INDEX.equals(name) && !CHUNK.equals(name)
            && !"net/minecraft/world/level/chunk/LevelChunk".equals(name)
            && !"com/infernalsuite/asp/level/chunk/SlimeChunkConverter".equals(name)
            && !"com/infernalsuite/asp/level/SlimeInMemoryWorld".equals(name)
            && !"io/papermc/paper/antixray/ChunkPacketBlockControllerAntiXray".equals(name)) return null;
        if (CHUNK.equals(name) && (loader == null || readerLoader != loader)) return null;
        try {
            var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            try (var in = ArenaAgent.class.getResourceAsStream("/" + hash + ".bin")) {
                if (in == null) {
                    System.err.println("[Arena] Unsupported " + name + " " + hash);
                    return null;
                }
                byte[] patched = in.readAllBytes();
                System.out.println("[Arena] Applied " + name + " " + hash);
                if (INDEX.equals(name)) readerLoader = loader;
                return patched;
            }
        } catch (Exception e) {
            System.err.println("[Arena] Original class retained " + e);
            return null;
        }
    }
}
