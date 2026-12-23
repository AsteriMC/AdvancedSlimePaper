import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import static java.lang.constant.ConstantDescs.*;

/** Offline patch builder for ASP 26.2 b09dd36. Match exact bytecode or stop. */
public class ArenaPatch {
    static final String LEVEL = "com/infernalsuite/asp/level/SlimeInMemoryWorld";
    static final String XRAY = "io/papermc/paper/antixray/ChunkPacketBlockControllerAntiXray";
    static final ClassDesc OWNER = ClassDesc.ofInternalName(XRAY);
    static final ClassDesc ARRAY = CD_boolean.arrayType();
    static final ClassDesc CONFIG = ClassDesc.of("io.papermc.paper.configuration.WorldConfiguration$Anticheat$AntiXray");
    static final String[] CACHE = {"aspDrySolid", "aspLavaSolid"};

    // EmptyLevelChunk, origin and vanilla registry are constant in this constructor.
    // Keep obfuscation, replacement states, permissions and world masks per instance.
    static byte[] optimize(byte[] input) {
        ClassFile cf = ClassFile.of();
        int[] matches = {0};
        ClassTransform fields = ClassTransform.endHandler(out -> {
            for (String name : CACHE) out.withField(name, ARRAY, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC | ClassFile.ACC_VOLATILE);
        });
        var transform = ClassTransform.transformingMethods(m -> m.methodName().equalsString("<init>"),
            MethodTransform.transformingCode((b, e) -> {
                if (e instanceof NewObjectInstruction n && n.className().asInternalName().equals("net/minecraft/world/level/chunk/EmptyLevelChunk")) {
                    matches[0]++;
                    Label miss = b.newLabel();
                    Label done = b.newLabel();
                    // The sole loop exit follows the original back-edge. Capture it below.
                    b.aload(1).instanceOf(ClassDesc.of("com.infernalsuite.asp.level.SlimeLevelInstance")).ifeq(miss);
                    for (int i = 0; i < 2; i++) {
                        Label skip = b.newLabel();
                        b.aload(3).getfield(CONFIG, "lavaObscures", CD_boolean).loadConstant(i).if_icmpne(skip);
                        b.getstatic(OWNER, CACHE[i], ARRAY).astore(20).aload(20).ifnull(miss);
                        b.aload(20).arraylength().aload(0).getfield(OWNER,"solidGlobal",ARRAY).arraylength().if_icmpne(miss);
                        b.aload(20).iconst_0().aload(0).getfield(OWNER,"solidGlobal",ARRAY).iconst_0().aload(20).arraylength();
                        b.invokestatic(ClassDesc.of("java.lang.System"),"arraycopy",
                            MethodTypeDesc.of(CD_void, CD_Object, CD_int, CD_Object, CD_int, CD_int)).goto_(done);
                        b.labelBinding(skip);
                    }
                    b.labelBinding(miss);
                    exit[0] = done;
                }
                if (exit[0] != null && e instanceof BranchInstruction op && op.opcode()==Opcode.IF_ICMPGE) loop[0]=op.target();
                if (e instanceof LabelTarget target && loop[0]!=null && target.label()==loop[0]) {
                    b.with(e);
                    b.aload(1).instanceOf(ClassDesc.of("com.infernalsuite.asp.level.SlimeLevelInstance")).ifeq(exit[0]);
                    for(int i=0;i<2;i++) {
                        Label skip = b.newLabel();
                        b.aload(3).getfield(CONFIG,"lavaObscures",CD_boolean).loadConstant(i).if_icmpne(skip);
                        b.aload(0).getfield(OWNER,"solidGlobal",ARRAY).invokevirtual(ARRAY,"clone",MethodTypeDesc.of(CD_Object))
                            .checkcast(ARRAY).putstatic(OWNER,CACHE[i],ARRAY);
                        b.labelBinding(skip);
                    }
                    b.labelBinding(exit[0]);
                    matches[0]++;
                    exit[0]=loop[0]=null;
                    return;
                }
                b.with(e);
            }));
        var data=cf.transformClass(cf.parse(input),fields.andThen(transform));
        if(matches[0]!=2) throw new IllegalStateException("Unexpected loop shape");
        return data;
    }
    static final Label[] exit = new Label[1], loop = new Label[1];
    static final String SKY = "6e3bbeac8dacff12e4f8017146db2b587b2984bf1c81205b0d460947673c287c";

    // SkyBattle has its own synchronized storage and custom empty section factory.
    // Preserve its factory and serialization logic while snapshotting before iteration.
    static byte[] skyLevel(byte[] original, byte[] donor) {
        var cf = ClassFile.of();
        var source = cf.parse(donor);
        var flag = source.fields().stream()
            .filter(f -> f.fieldName().equalsString("discardingTransientChunks")).findFirst().orElseThrow();
        var reset = source.methods().stream()
            .filter(m -> m.methodName().equalsString("restoreTransientChunks")).findFirst().orElseThrow();
        var unload = source.methods().stream()
            .filter(m -> m.methodName().equalsString("unload")).findFirst().orElseThrow();
        var storage = source.methods().stream()
            .filter(m -> m.methodName().equalsString("getChunkStorage")).findFirst().orElseThrow();
        var snapshot = source.methods().stream()
            .filter(m -> m.methodName().equalsString("chunkSnapshot")).findFirst().orElseThrow();
        int[] replaced = {0,0,0};
        var data = cf.transformClass(cf.parse(original), (out, element) -> {
            if (element instanceof MethodModel m && m.methodName().equalsString("unload")
                    && m.methodTypeSymbol().equals(unload.methodTypeSymbol())) {
                out.with(flag).with(reset).with(unload);
                replaced[0]++;
            } else if (element instanceof MethodModel m && m.methodName().equalsString("getChunkStorage")
                    && m.methodTypeSymbol().equals(storage.methodTypeSymbol())) {
                out.with(storage).with(snapshot);
                replaced[1]++;
            } else if (element instanceof MethodModel m && m.methodName().equalsString("getSerializableCopy")) {
                out.transformMethod(m, MethodTransform.transformingCode((b,e) -> {
                    if (e instanceof FieldInstruction field && field.opcode() == Opcode.GETFIELD
                            && field.owner().asInternalName().equals(LEVEL)
                            && field.name().equalsString("chunkStorage")) {
                        b.invokevirtual(ClassDesc.ofInternalName(LEVEL), "chunkSnapshot", snapshot.methodTypeSymbol());
                        replaced[2]++;
                    } else b.with(e);
                }));
            } else out.with(element);
        });
        if (!Arrays.equals(replaced, new int[]{1,1,1})) throw new IllegalStateException("Unexpected ASP storage layout");
        return data;
    }

    static final String LIST = "ca/spottedleaf/moonrise/common/list/ReferenceList";
    static final String NEAR = "ca/spottedleaf/moonrise/common/misc/NearbyPlayers";
    static final String TRACKED = NEAR + "$TrackedChunk";
    static final ClassDesc KIND = ClassDesc.ofInternalName(NEAR + "$NearbyMapType");
    static final ClassDesc TRACKED_TYPE = ClassDesc.ofInternalName(TRACKED);

    // On this build the first long map is byChunk, the second constructs directByChunk entries.
    // ensureCapacity alone leaves fastutil's automatic shrink floor at the default.
    static byte[] nearby(byte[] bytes) {
        var cf = ClassFile.of();
        var map = ClassDesc.of("it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap");
        int[] calls = {0};
        var data = cf.transformClass(cf.parse(bytes), ClassTransform.transformingMethods(
            m -> m.methodName().equalsString("<init>"), MethodTransform.transformingCode((b,e) -> {
                if (e instanceof InvokeInstruction i && i.owner().asSymbol().equals(map)
                        && i.name().equalsString("<init>") && i.type().equalsString("()V")
                        && ++calls[0] == 1) {
                    b.loadConstant(67 * 67).invokespecial(map, "<init>", MethodTypeDesc.of(CD_void, CD_int));
                } else b.with(e);
            })));
        if (calls[0] != 2) throw new IllegalStateException("Unexpected nearby map constructors");
        // GENERAL spans 67x67 chunks. Its list is already in the primary TrackedChunk.
        // Use the existing getChunk overloads so negative coordinates use the same conversion.
        int[] reads = {0};
        var result = cf.transformClass(cf.parse(data), ClassTransform.transformingMethods(
            m -> m.methodName().stringValue().startsWith("getPlayers"), (out, element) -> {
                if (!(element instanceof CodeModel code)) { out.with(element); return; }
                var method = code.parent().orElseThrow();
                var signature = method.methodTypeSymbol();
                int kind = signature.parameterCount();
                boolean blocks = method.methodName().equalsString("getPlayersByBlock");
                reads[0]++;
                out.transformCode(code, new CodeTransform() {
                    public void accept(CodeBuilder builder, CodeElement e) { builder.with(e); }
                    public void atStart(CodeBuilder b) {
                        var original = b.newLabel();
                        var found = b.newLabel();
                        b.aload(kind).getstatic(KIND, "GENERAL", KIND).if_acmpne(original).aload(0);
                        if (kind == 2) b.aload(1);
                        else {
                            b.iload(1);
                            if (blocks) b.iconst_4().ishr();
                            b.iload(2);
                            if (blocks) b.iconst_4().ishr();
                        }
                        b.invokevirtual(ClassDesc.ofInternalName(NEAR), "getChunk",
                            signature.dropParameterTypes(kind-1,kind).changeReturnType(TRACKED_TYPE))
                         .dup().ifnonnull(found).pop().aconst_null().areturn()
                         .labelBinding(found).aload(kind)
                         .invokevirtual(TRACKED_TYPE, "getPlayers", MethodTypeDesc.of(signature.returnType(), KIND))
                         .areturn().labelBinding(original);
                    }
                });
            }));
        if (reads[0] != 4) throw new IllegalStateException("Unexpected reader count");
        return result;
    }

    static byte[] tracked(byte[] bytes) {
        var cf = ClassFile.of();
        int[] writes = {0};
        var result = cf.transformClass(cf.parse(bytes), ClassTransform.transformingMethods(
            m -> m.methodName().equalsString("addPlayer") || m.methodName().equalsString("removePlayer"),
            MethodTransform.transformingCode((b,e) -> {
                if (e instanceof InvokeInstruction op
                    && op.owner().asInternalName().equals("it/unimi/dsi/fastutil/longs/Long2ReferenceOpenHashMap")
                    && (op.name().equalsString("put") || op.name().equalsString("remove"))) {
                    // The original discards the return value. Preserve its stack shape.
                    var original = b.newLabel();
                    var done = b.newLabel();
                    b.aload(2).getstatic(KIND,"GENERAL",KIND).if_acmpne(original);
                    if (op.name().equalsString("put")) b.pop();
                    b.pop2().pop().aconst_null().goto_(done).labelBinding(original).with(e).labelBinding(done);
                    writes[0]++;
                } else b.with(e);
            })));
        if (writes[0] != 2) throw new IllegalStateException("Unexpected direct index writes");
        return result;
    }

    static byte[] playerLists(byte[] bytes, byte[] donor) {
        var cf = ClassFile.of();
        var methods = cf.parse(donor);
        var original = cf.parse(bytes);
        int[] matches = {0};
        var result = cf.transformClass(original, (out, e) -> {
            if (e instanceof FieldModel field && field.fieldName().equalsString("referenceToIndex")) {
                out.with(methods.fields().stream().filter(f -> f.fieldName().equalsString("referenceToIndex"))
                    .findFirst().orElseThrow());
                out.with(methods.methods().stream().filter(m -> m.methodName().equalsString("arenaIndex"))
                    .findFirst().orElseThrow());
                matches[0]++;
            } else if (e instanceof MethodModel m && m.flags().has(java.lang.reflect.AccessFlag.PUBLIC)) {
                var replacement = methods.methods().stream().filter(x -> x.methodName().equalsString(m.methodName().stringValue())
                    && x.methodTypeSymbol().equals(m.methodTypeSymbol())).findFirst();
                if (replacement.isPresent()) {
                    out.with(replacement.get());
                    matches[0]++;
                } else out.with(e);
            } else out.with(e);
        });
        if (matches[0] != 7) throw new IllegalStateException("Unexpected ReferenceList layout");
        return result;
    }

    static final String CONVERTER = "com/infernalsuite/asp/level/chunk/SlimeChunkConverter";

    // Both pinned methods have the same first two tag conversions. SB has a different tail.
    static byte[] palettes(byte[] original, byte[] helper) {
        var cf = ClassFile.of();
        var source = cf.parse(helper);
        var decode = source.methods().stream().filter(m -> m.methodName().equalsString("decodePalette")).findFirst().orElseThrow();
        int[] count = {0};
        var preset = source.methods().stream().filter(m -> m.methodName().equalsString("presetCodec")).findFirst().orElseThrow();
        int[] codecs = {0};
        boolean[] pending = {false};
        var edit = ClassTransform.transformingMethods(m -> m.methodName().equalsString("deserializeSlimeChunk"),
            MethodTransform.transformingCode((b, e) -> {
                if (e instanceof InvokeInstruction call && count[0] < 2) {
                    if (call.name().equalsString("codecRW")
                            && call.owner().asInternalName().equals("net/minecraft/world/level/chunk/PalettedContainer")
                            && call.typeSymbol().equals(preset.methodTypeSymbol())) {
                        codecs[0]++;
                        b.invokestatic(ClassDesc.ofInternalName(CONVERTER), "presetCodec", preset.methodTypeSymbol());
                        return;
                    }
                    if (pending[0]) {
                        if (!call.name().equalsString("parse")) throw new IllegalStateException("Unexpected palette codec");
                        b.aload(0);
                        if (count[0]++ == 0) b.aload(16);
                        else b.getstatic(CD_Boolean, "TRUE", CD_Boolean);
                        b.iload(11); // sectionId in both SHA-pinned server builds
                        b.invokestatic(ClassDesc.ofInternalName(CONVERTER), "decodePalette", decode.methodTypeSymbol());
                        pending[0] = false;
                        return;
                    }
                    if (call.name().equalsString("convertTag")) {
                        pending[0] = true;
                        return;
                    }
                }
                b.with(e);
            }));
        var result = cf.transformClass(cf.parse(original), edit.andThen(ClassTransform.endHandler(out -> {
            source.fields().forEach(out::with);
            for (var name : java.util.List.of("preparePaletteKeys", "indexPalette", "prepareBlockPalette")) {
                out.with(source.methods().stream().filter(m -> m.methodName().equalsString(name)).findFirst().orElseThrow());
            }
            out.with(preset);
            out.with(decode);
        })));
        if (count[0] != 2 || codecs[0] != 1) throw new IllegalStateException("Missing palette calls");
        return result;
    }

    static final String LEVEL_CHUNK = "net/minecraft/world/level/chunk/LevelChunk";

    // Level constructs its factory from the same registry it stores. Keep the
    // original server factory path for levels with a different registry.
    static byte[] chunkFactory(byte[] original) {
        var cf = ClassFile.of();
        var level = ClassDesc.of("net.minecraft.world.level.Level");
        var registry = ClassDesc.of("net.minecraft.core.RegistryAccess");
        var factory = ClassDesc.of("net.minecraft.world.level.chunk.PalettedContainerFactory");
        int[] sites = {0};
        var result = cf.transformClass(cf.parse(original), ClassTransform.transformingMethods(
            m -> m.methodName().equalsString("<init>") && m.methodTypeSymbol().parameterCount() > 0
                && m.methodTypeSymbol().parameterType(0).equals(level),
            MethodTransform.transformingCode((b,e) -> {
                if (e instanceof InvokeInstruction call && call.opcode() == Opcode.INVOKESTATIC
                        && call.owner().asSymbol().equals(factory) && call.name().equalsString("create")
                        && call.typeSymbol().equals(MethodTypeDesc.of(factory, registry))) {
                    var fallback = b.newLabel();
                    var done = b.newLabel();
                    b.dup().aload(1).invokevirtual(level, "registryAccess", MethodTypeDesc.of(registry))
                        .if_acmpne(fallback).pop().aload(1)
                        .invokevirtual(level, "palettedContainerFactory", MethodTypeDesc.of(factory))
                        .goto_(done).labelBinding(fallback).with(e).labelBinding(done);
                    sites[0]++;
                } else b.with(e);
            })));
        if (sites[0] != 1) throw new IllegalStateException("Unexpected LevelChunk factory sites");
        return result;
    }

    private static final String STORAGE = "net/minecraft/util/SimpleBitStorage";

    static byte[] countSections(byte[] original, byte[] donor) {
        var cf = ClassFile.of();
        var owner = ClassDesc.ofInternalName(STORAGE);
        var method = cf.parse(donor).methods().stream()
            .filter(m -> m.methodName().equalsString("asteri$countSection")).findFirst().orElseThrow();
        int[] matches = {0};
        var result = cf.transformClass(cf.parse(original), (out, e) -> {
            if (e instanceof MethodModel m && m.methodName().equalsString("moonrise$countEntries")) {
                matches[0]++;
                out.with(method);
                out.transformMethod(m, MethodTransform.transformingCode(new CodeTransform() {
                    @Override public void atStart(CodeBuilder b) {
                        var fallback = b.newLabel();
                        var longs = CD_long.arrayType();
                        b.aload(0).getfield(owner, "bits", CD_int).loadConstant(4).if_icmpne(fallback)
                            .aload(0).getfield(owner, "size", CD_int).loadConstant(4096).if_icmpne(fallback)
                            .aload(0).getfield(owner, "data", longs).arraylength().loadConstant(256).if_icmpne(fallback)
                            .aload(0).getfield(owner, "data", longs)
                            .invokestatic(owner, "asteri$countSection", method.methodTypeSymbol()).areturn()
                            .labelBinding(fallback);
                    }
                    @Override public void accept(CodeBuilder b, CodeElement element) { b.with(element); }
                }));
            } else out.with(e);
        });
        if (matches[0] != 1) throw new IllegalStateException("Unexpected counting method");
        return result;
    }

    public static void main(String[] args) throws Exception {
        try(var jar = new ZipFile(args[0])) {
            Path output=Path.of(args[1]);
            for (String name:List.of(LEVEL,XRAY,LIST,NEAR,TRACKED,CONVERTER,LEVEL_CHUNK,STORAGE)) {
                byte[] original=jar.getInputStream(jar.getEntry(name+".class")).readAllBytes();
                String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
                if (name.equals(STORAGE)) {
                    if (!hash.equals("58e76604d9ac1dca069f21f6604ff04cf25830caaea78f1a91bbb2c3cceb7f5a"))
                        throw new IllegalArgumentException(name);
                } else if (name.equals(LEVEL_CHUNK)) {
                    if (!hash.equals("3bbc8b1f0a50118362ab7ef0b5b231b05ae37fc7756fc3bc8531811de297709e"))
                        throw new IllegalArgumentException(name);
                } else if (name.equals(CONVERTER)) {
                    if (!Set.of("8e292122788060219f007f23498eea68b519296771780cb799e45d811478e696",
                            "6ddb625aa2945652cbac18ee199013efbfd0cff8c4a9d15b470091712dcf1bc8").contains(hash))
                        throw new IllegalArgumentException(name);
                } else if (name.equals(TRACKED)) {
                    if (!hash.equals("ad29d732818c8496b3fa9ff29621b86a5bd7b213d1fc2fb3deba9ec26ca7a39c"))
                        throw new IllegalArgumentException(name);
                } else if (name.equals(NEAR)) {
                    if (!hash.equals("431c0bf0e10ec28047242eb646acd7c54bbafb158131bcc97b1861c61a9852f8"))
                        throw new IllegalArgumentException(name);
                } else if (name.equals(LIST)) {
                    if (!hash.equals("34b951fff5b5d6ae1fd3fe38938ac08c02a68c4a462358ea43f1b4fbe4aeccb5"))
                        throw new IllegalArgumentException(name);
                } else if(!(name.equals(LEVEL) && SKY.equals(hash)) && !hash.equals(name.equals(LEVEL)?"fd811100d01b80038a28dbc0e8f8f320c9f4e70d5cd5f87e245b63856fa9209c":"7230d17e99816c51a0a0b702b381a22785f2ea4beb006ed5373cf89f65a8eb34"))
                    throw new IllegalArgumentException(name);
                byte[] data = switch (name) {
                    case LEVEL_CHUNK -> chunkFactory(original);
                    case STORAGE -> countSections(original, Files.readAllBytes(output.resolve(name+".class")));
                    case CONVERTER -> palettes(original, Files.readAllBytes(output.resolve(name+".class")));
                    case TRACKED -> tracked(original);
                    case NEAR -> nearby(original);
                    case LIST -> playerLists(original, Files.readAllBytes(output.resolve(name+".class")));
                    case LEVEL -> Files.readAllBytes(output.resolve(name+".class"));
                    case XRAY -> optimize(original);
                    default -> throw new IllegalArgumentException(name);
                };
                if (SKY.equals(hash)) data = skyLevel(original, data);
                var errors=ClassFile.of().verify(data);
                if(!errors.isEmpty()) throw new IllegalStateException(errors.toString());
                Files.write(output.resolve(hash+".bin"),data);
                System.out.println("verified "+name);
            }
        }
    }
}
