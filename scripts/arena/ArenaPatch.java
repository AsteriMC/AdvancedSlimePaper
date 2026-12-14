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
    // Its unload method matches the pinned upstream version. Keep every other method.
    static byte[] skyLevel(byte[] original, byte[] donor) {
        var cf = ClassFile.of();
        var source = cf.parse(donor);
        var flag = source.fields().stream()
            .filter(f -> f.fieldName().equalsString("discardingTransientChunks")).findFirst().orElseThrow();
        var reset = source.methods().stream()
            .filter(m -> m.methodName().equalsString("restoreTransientChunks")).findFirst().orElseThrow();
        var unload = source.methods().stream()
            .filter(m -> m.methodName().equalsString("unload")).findFirst().orElseThrow();
        int[] replaced = {0};
        var data = cf.transformClass(cf.parse(original), (out, element) -> {
            if (element instanceof MethodModel m && m.methodName().equalsString("unload")
                    && m.methodTypeSymbol().equals(unload.methodTypeSymbol())) {
                out.with(flag).with(reset).with(unload);
                replaced[0]++;
            } else out.with(element);
        });
        if (replaced[0] != 1) throw new IllegalStateException("Unexpected ASP unload descriptor");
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

    public static void main(String[] args) throws Exception {
        try(var jar = new ZipFile(args[0])) {
            Path output=Path.of(args[1]);
            for (String name:List.of(LEVEL,XRAY,LIST,NEAR,TRACKED)) {
                byte[] original=jar.getInputStream(jar.getEntry(name+".class")).readAllBytes();
                String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
                if (name.equals(TRACKED)) {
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
                byte[] data=name.equals(TRACKED)?tracked(original):name.equals(NEAR)?nearby(original):name.equals(LIST)?playerLists(original,Files.readAllBytes(output.resolve(name+".class"))):name.equals(LEVEL)?Files.readAllBytes(output.resolve(name+".class")):optimize(original);
                if (SKY.equals(hash)) data = skyLevel(original, data);
                var errors=ClassFile.of().verify(data);
                if(!errors.isEmpty()) throw new IllegalStateException(errors.toString());
                Files.write(output.resolve(hash+".bin"),data);
                System.out.println("verified "+name);
            }
        }
    }
}
