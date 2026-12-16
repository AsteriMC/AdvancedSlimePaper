package com.infernalsuite.asp.level.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.level.poi.PoiChunk;
import ca.spottedleaf.moonrise.patches.starlight.light.SWMRNibbleArray;
import ca.spottedleaf.moonrise.patches.starlight.light.StarLightEngine;
import com.infernalsuite.asp.Converter;
import com.infernalsuite.asp.api.utils.NibbleArray;
import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeChunkSection;
import com.infernalsuite.asp.level.SlimeLevelInstance;
import com.infernalsuite.asp.skeleton.SlimeChunkSectionSkeleton;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.foliageplacers.PineFoliagePlacer;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.SavedTick;

import java.util.*;

public class SlimeChunkConverter {

    private static final Codec<List<SavedTick<Block>>> BLOCK_TICKS_CODEC = SavedTick.codec(BuiltInRegistries.BLOCK.byNameCodec()).listOf();
    private static final Codec<List<SavedTick<Fluid>>> FLUID_TICKS_CODEC = SavedTick.codec(BuiltInRegistries.FLUID.byNameCodec()).listOf();

    private static final CompoundBinaryTag EMPTY_BLOCK_STATE_PALETTE;
    private static final CompoundBinaryTag EMPTY_BIOME_PALETTE;

    // Optimized empty section serialization
    static {
        PalettedContainerFactory factory = PalettedContainerFactory.create(net.minecraft.server.MinecraftServer.getServer().registryAccess());
        {
            PalettedContainer<BlockState> empty = new PalettedContainer<>(Blocks.AIR.defaultBlockState(),factory.blockStatesStrategy(), null);
            Tag tag = factory.blockStatesContainerCodec().encodeStart(NbtOps.INSTANCE, empty).getOrThrow();

            EMPTY_BLOCK_STATE_PALETTE = Converter.convertTag(tag);
        }
        {
            Registry<Biome> biomes = net.minecraft.server.MinecraftServer.getServer().registryAccess().lookupOrThrow(Registries.BIOME);
            PalettedContainer<Holder<Biome>> empty = new PalettedContainer<>(biomes.get(Biomes.PLAINS).orElseThrow(), factory.biomeStrategy(), null);
            Tag tag = factory.biomeContainerRWCodec().encodeStart(NbtOps.INSTANCE, empty).getOrThrow();

            EMPTY_BIOME_PALETTE = Converter.convertTag(tag);
        }
    }

    // Each world keeps its biome holders. Block states use the server-wide ID map
    // only when the factory actually references it. Never expose a mutable prototype.
    private static Map<Object, Map<List<?>, PalettedContainer<?>>> paletteCaches;

    // Worker-only structural lookup. The server thread only probes the identity index.
    // Neither table retains worlds. Eviction falls back to the original immutable tag key.
    private static Map<CompoundBinaryTag, Object> structuralKeys;
    private static volatile it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap<CompoundBinaryTag, Object> tagKeys;

    private static volatile boolean reportedPreparation;

    public static void preparePaletteKeys(com.infernalsuite.asp.api.world.SlimeWorld template) {
        if (!template.isReadOnly() || template instanceof com.infernalsuite.asp.api.world.SlimeWorldInstance) return;
        if (tagKeys == null) {
            synchronized (SlimeChunkConverter.class) {
                if (tagKeys == null) {
                    structuralKeys = new LinkedHashMap<>(8192, 0.75f, true);
                    tagKeys = new it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap<>(16385);
                }
            }
        }
        int prepared = 0;
        // Carrot requests a 13x13 FULL square around the arena origin.
        // Limit speculative work to that square and its two nearest dependency rings.
        // Far terrain and non-central spawns still use the exact tag fallback.
        for (SlimeChunk chunk : template.getChunkStorage()) {
            if (chunk.getX() < -8 || chunk.getX() > 8 || chunk.getZ() < -8 || chunk.getZ() > 8) continue;
            SlimeChunkSection[] sections = chunk.getSections();
            for (int y = 0; y < sections.length; y++) {
                SlimeChunkSection section = sections[y];
                if (section == null) continue;
                var blocks = section.getBlockStatesTag();
                Object token = indexPalette(blocks);
                if (token != null && prepareBlockPalette(blocks, token, y)) prepared++;
                indexPalette(section.getBiomeTag());
            }
        }
        if (prepared > 0 && !reportedPreparation) {
            synchronized (SlimeChunkConverter.class) {
                if (!reportedPreparation) {
                    reportedPreparation = true;
                    System.getLogger("ASP").log(System.Logger.Level.INFO,
                            "Prepared block palettes before mount: " + prepared);
                }
            }
        }
    }

    private static Object indexPalette(CompoundBinaryTag tag) {
        if (tag == null) return null;
        Object token;
        synchronized (tagKeys) {
            token = tagKeys.getAndMoveToLast(tag);
            if (token != null) return token;
        }
        synchronized (structuralKeys) {
            token = structuralKeys.get(tag);
            if (token == null) {
                token = new Object();
                structuralKeys.put(tag, token);
                if (structuralKeys.size() > 8192) structuralKeys.remove(structuralKeys.keySet().iterator().next());
            }
        }
        synchronized (tagKeys) {
            tagKeys.putAndMoveToLast(tag, token);
            if (tagKeys.size() > 16384) tagKeys.removeFirst();
        }
        return token;
    }

    // Learn the global block codec used at each height. Y is only a prediction:
    // the actual decoder always looks up the full preset + immutable tag key.
    // Weak codec references prevent a custom factory from pinning a level.
    private static volatile java.util.concurrent.atomic.AtomicReferenceArray<List<?>> blockDecoders;

    @SuppressWarnings("unchecked")
    private static boolean prepareBlockPalette(CompoundBinaryTag tag, Object token, int y) {
        var decoders = blockDecoders;
        if (decoders == null || y < 0 || y >= decoders.length()) return false;
        var entry = decoders.get(y);
        if (entry == null) return false;
        var codec = (Codec<PalettedContainer<?>>) ((java.lang.ref.WeakReference<?>) entry.get(1)).get();
        if (codec == null) return false;
        var cache = (Map<List<?>, PalettedContainer<?>>) entry.get(2);
        List<?> key = List.of(entry.get(0), token);
        synchronized (cache) {
            if (cache.get(key) != null) return false;
        }
        // No World, light engine, biome registry or live container on the worker.
        // Leave partial/error reporting to the ordinary load path.
        var parsed = codec.parse(NbtOps.INSTANCE, Converter.convertTag(tag)).result();
        if (parsed.isEmpty()) return false;
        var prototype = parsed.get().copy();
        synchronized (cache) {
            if (cache.putIfAbsent(key, prototype) != null) return false;
            if (cache.size() > 4096) cache.remove(cache.keySet().iterator().next());
        }
        return true;
    }

    // This codec is built before the palette lookup. Keep just one immutable snapshot
    // of its inputs so a section cache hit doesn't rebuild DataFixerUpper codecs.
    private static volatile List<?> lastPresetCodec;

    @SuppressWarnings("unchecked")
    private static <T> Codec<PalettedContainer<T>> presetCodec(Codec<T> element,
            net.minecraft.world.level.chunk.Strategy<T> strategy, T fallback, T[] presets) {
        List<?> entry = lastPresetCodec;
        if (entry != null && entry.get(0) == element && entry.get(1) == strategy
                && entry.get(2) == fallback && Arrays.equals((Object[]) entry.get(3), presets)) {
            return (Codec<PalettedContainer<T>>) entry.get(4);
        }
        T[] snapshot = presets.clone();
        var result = PalettedContainer.codecRW(element, strategy, fallback, snapshot);
        lastPresetCodec = List.of(element, strategy, fallback, snapshot, result);
        return result;
    }

    @SuppressWarnings("unchecked")
    private static <T> DataResult<PalettedContainer<T>> decodePalette(
            Codec<PalettedContainer<T>> codec, NbtOps ops, CompoundBinaryTag tag,
            SlimeLevelInstance world, Object kind, int sectionId) {
        boolean shared = kind != Boolean.TRUE
                && world.palettedContainerFactory().blockStatesStrategy().globalMap() == Block.BLOCK_STATE_REGISTRY;
        Object scope = shared ? Block.BLOCK_STATE_REGISTRY : world;
        Map<List<?>, PalettedContainer<?>> cache;
        synchronized (SlimeChunkConverter.class) {
            if (paletteCaches == null) paletteCaches = new WeakHashMap<>();
            cache = paletteCaches.get(scope);
            if (cache == null) {
                cache = new LinkedHashMap<>(128, 0.75f, true);
                paletteCaches.put(scope, cache);
            }
        }
        // Adventure tags are immutable. Separate biome, plain block and preset block palettes.
        // Controllers may allocate distinct arrays with the same ordered preset.
        Object preset = kind instanceof Object[] states ? Arrays.asList(states.clone()) : kind;
        if (shared && sectionId >= 0 && sectionId < 64) {
            var decoders = blockDecoders;
            if (decoders == null) {
                synchronized (SlimeChunkConverter.class) {
                    if (blockDecoders == null) blockDecoders = new java.util.concurrent.atomic.AtomicReferenceArray<>(64);
                    decoders = blockDecoders;
                }
            }
            var previous = decoders.get(sectionId);
            Object mode = preset == null ? Boolean.FALSE : preset;
            if (previous == null || previous.get(2) != cache || !mode.equals(previous.get(0))
                    || ((java.lang.ref.WeakReference<?>) previous.get(1)).get() != codec) {
                decoders.set(sectionId, List.of(mode, new java.lang.ref.WeakReference<>(codec), cache));
            }
        }
        Object identity = null;
        var index = tagKeys;
        if (index != null) {
            synchronized (index) { identity = index.get(tag); }
        }
        List<?> key = List.of(preset == null ? Boolean.FALSE : preset, identity == null ? tag : identity);
        synchronized (cache) {
            PalettedContainer<T> prototype = (PalettedContainer<T>) cache.get(key);
            if (prototype != null) return DataResult.success(prototype.copy());
        }
        DataResult<PalettedContainer<T>> decoded = codec.parse(ops, Converter.convertTag(tag));
        if (decoded.result().isPresent()) {
            PalettedContainer<T> prototype = decoded.result().get().copy();
            synchronized (cache) {
                cache.put(key, prototype);
                if (cache.size() > (shared ? 4096 : 256)) cache.remove(cache.keySet().iterator().next());
            }
        }
        return decoded;
    }

    public static SlimeChunkLevel deserializeSlimeChunk(SlimeLevelInstance instance, SlimeChunk chunk) {
        int x = chunk.getX();
        int z = chunk.getZ();

        ChunkPos pos = new ChunkPos(x, z);

        // Chunk sections
        LevelChunkSection[] sections = new LevelChunkSection[instance.getSectionsCount()];

        SWMRNibbleArray[] blockNibbles = StarLightEngine.getFilledEmptyLight(instance);
        SWMRNibbleArray[] skyNibbles = StarLightEngine.getFilledEmptyLight(instance);
        instance.getServer().scheduleOnMain(() -> {
            //TODO: Figure out if this is important. Seems empty in paper
            instance.getLightEngine().retainData(pos, true);
        });

        Registry<Biome> biomeRegistry = instance.registryAccess().lookupOrThrow(Registries.BIOME);

        Codec<PalettedContainer<Holder<Biome>>> codec = instance.palettedContainerFactory().biomeContainerRWCodec();

        SlimeChunkSection[] slimeSections = chunk.getSections();
        for (int sectionId = 0; sectionId < slimeSections.length; sectionId++) {
            SlimeChunkSection slimeSection = slimeSections[sectionId];

            if (slimeSection != null) {
                NibbleArray blockLight = slimeSection.getBlockLight();
                if (blockLight != null) {
                    blockNibbles[sectionId] = new SWMRNibbleArray(blockLight.getBacking());
                }

                NibbleArray skyLight = slimeSection.getSkyLight();
                if (skyLight != null) {
                    skyNibbles[sectionId] = new SWMRNibbleArray(skyLight.getBacking());
                }

                PalettedContainer<BlockState> blockPalette;
                if (slimeSection.getBlockStatesTag() != null) {

                    //If Paper AntiXray is not ready during upgrading, comment these three lines and uncomment the one below.
                    final BlockState[] presetBlockStates = instance.chunkPacketBlockController.getPresetBlockStates(instance, pos, sectionId); // Paper - Anti-Xray - Add preset block states
                    final Codec<PalettedContainer<BlockState>> antiXrayBlockStateCodec = presetBlockStates == null ?  instance.palettedContainerFactory().blockStatesContainerCodec()
                            : presetCodec(BlockState.CODEC, instance.palettedContainerFactory().blockStatesStrategy(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), presetBlockStates); // Paper - Anti-Xray
                    //For upgrading purposes only
                    //final Codec<PalettedContainer<BlockState>> antiXrayBlockStateCodec = instance.palettedContainerFactory().blockStatesContainerCodec();

                    DataResult<PalettedContainer<BlockState>> dataresult = decodePalette(antiXrayBlockStateCodec, NbtOps.INSTANCE, slimeSection.getBlockStatesTag(), instance, presetBlockStates, sectionId).promotePartial((s) -> {
                        System.out.println("Recoverable error when parsing section " + x + "," + z + ": " + s); // todo proper logging
                    });
                    blockPalette = dataresult.getOrThrow(); // todo proper logging
                } else {
                    blockPalette = instance.palettedContainerFactory().createForBlockStates(instance, pos, instance.getSectionYFromSectionIndex(sectionId));
                }

                PalettedContainer<Holder<Biome>> biomePalette;

                if (slimeSection.getBiomeTag() != null) {
                    DataResult<PalettedContainer<Holder<Biome>>> dataresult = decodePalette(codec, NbtOps.INSTANCE, slimeSection.getBiomeTag(), instance, Boolean.TRUE, sectionId).promotePartial((s) -> {
                        System.out.println("Recoverable error when parsing section " + x + "," + z + ": " + s); // todo proper logging
                    });
                    biomePalette = dataresult.getOrThrow(); // todo proper logging
                } else {
                    biomePalette = instance.palettedContainerFactory().createForBiomes();
                }

                if (sectionId < sections.length) {
                    LevelChunkSection section = new LevelChunkSection(blockPalette, biomePalette);
                    sections[sectionId] = section;
                }
            }
        }

        LevelChunkTicks<Block> blockLevelChunkTicks;
        if(chunk.getBlockTicks() != null) {
            ListTag tag = (ListTag) Converter.convertTag(chunk.getBlockTicks());
            List<SavedTick<Block>> blockList = SavedTick.filterTickListForChunk(BLOCK_TICKS_CODEC.parse(NbtOps.INSTANCE, tag).resultOrPartial().orElse(List.of()), pos);

            blockLevelChunkTicks = new LevelChunkTicks<>(blockList);
        } else {
            blockLevelChunkTicks = new LevelChunkTicks<>();
        }

        LevelChunkTicks<Fluid> fluidLevelChunkTicks;
        if(chunk.getFluidTicks() != null) {
            ListTag tag = (ListTag) Converter.convertTag(chunk.getFluidTicks());
            List<SavedTick<Fluid>> fluidList = SavedTick.filterTickListForChunk(FLUID_TICKS_CODEC.parse(NbtOps.INSTANCE, tag).resultOrPartial().orElse(List.of()), pos);

            fluidLevelChunkTicks = new LevelChunkTicks<>(fluidList);
        } else {
            fluidLevelChunkTicks = new LevelChunkTicks<>();
        }


        UpgradeData upgradeData;
        if (chunk.getUpgradeData() != null) {
            upgradeData = new UpgradeData((net.minecraft.nbt.CompoundTag) Converter.convertTag(chunk.getUpgradeData()), instance);
        } else {
            upgradeData = UpgradeData.EMPTY;
        }

        List<CompoundTag> tileEntities = new ObjectArrayList<>(chunk.getTileEntities().size());
        for (CompoundBinaryTag tileEntity : chunk.getTileEntities()) {
            tileEntities.add((CompoundTag) Converter.convertTag(tileEntity));
        }

        LevelChunk.PostLoadProcessor processor = SerializableChunkData.postLoadChunk(
                instance,
                new ArrayList<>(), //Entities are loaded by moonrise
                tileEntities
        );

        SlimeChunkLevel nmsChunk = new SlimeChunkLevel(instance, chunk, pos, upgradeData, blockLevelChunkTicks,
                fluidLevelChunkTicks, 0L, sections, processor, null);

        // Height Maps
        EnumSet<Heightmap.Types> heightMapTypes = nmsChunk.getPersistedStatus().heightmapsAfter();
        CompoundBinaryTag heightMaps = chunk.getHeightMaps();
        EnumSet<Heightmap.Types> unsetHeightMaps = EnumSet.noneOf(Heightmap.Types.class);

        // Light
        nmsChunk.starlight$setBlockNibbles(blockNibbles);
        nmsChunk.starlight$setSkyNibbles(skyNibbles);

        for (Heightmap.Types type : heightMapTypes) {
            String name = type.getSerializedName();

            long[] heightMap = heightMaps.getLongArray(name);
            if (heightMap.length > 0) {
                nmsChunk.setHeightmap(type, heightMap);
            } else {
                unsetHeightMaps.add(type);
            }
        }

        // Don't try to populate heightmaps if there are none.
        // Does a crazy amount of block lookups
        if (!unsetHeightMaps.isEmpty()) {
            Heightmap.primeHeightmaps(nmsChunk, unsetHeightMaps);
        }

        // Attempt to read PDC from the extra tag
        if (chunk.getExtraData().containsKey("ChunkBukkitValues")) {
            nmsChunk.persistentDataContainer.putAll((CompoundTag) Converter.convertTag(chunk.getExtraData().get("ChunkBukkitValues")));
        }

        return nmsChunk;
    }

    public static SlimeChunkSection convertChunkSection(Codec<PalettedContainerRO<Holder<Biome>>> biomeCodec, Codec<PalettedContainer<BlockState>> blockCodec, LevelChunkSection section, NibbleArray blockLightArray, NibbleArray skyLightArray) {
        // Block Data
        CompoundBinaryTag blockStateTag;
        if (section.hasOnlyAir()) {
            blockStateTag = EMPTY_BLOCK_STATE_PALETTE;
        } else {
            Tag data = blockCodec.encodeStart(NbtOps.INSTANCE, section.getStates()).getOrThrow(); // todo error handling
            blockStateTag = Converter.convertTag(data);
        }


        CompoundBinaryTag biomeTag;
        PalettedContainer<Holder<Biome>> biomes = (PalettedContainer<Holder<Biome>>) section.getBiomes();
        if (biomes.data.palette().getSize() == 1 && biomes.data.palette().maybeHas((h) -> h.is(Biomes.PLAINS))) {
            biomeTag = EMPTY_BIOME_PALETTE;
        } else {
            Tag biomeData = biomeCodec.encodeStart(NbtOps.INSTANCE, section.getBiomes()).getOrThrow(); // todo error handling
            biomeTag = Converter.convertTag(biomeData);
        }

        return new SlimeChunkSectionSkeleton(blockStateTag, biomeTag, blockLightArray, skyLightArray);
    }

    public static ListBinaryTag convertSavedFluidTicks(List<SavedTick<Fluid>> ticks) {
        Tag tag = FLUID_TICKS_CODEC.encodeStart(NbtOps.INSTANCE, ticks).getOrThrow();
        return Converter.convertTag(tag);
    }

    public static ListBinaryTag convertSavedBlockTicks(List<SavedTick<Block>> ticks) {
        Tag tag = BLOCK_TICKS_CODEC.encodeStart(NbtOps.INSTANCE, ticks).getOrThrow();
        return Converter.convertTag(tag);
    }

    public static CompoundTag createPoiChunk(SlimeChunk chunk) {
        return createPoiChunkFromSlimeSections(chunk.getPoiChunkSections(),  SharedConstants.getCurrentVersion().dataVersion().version());
    }

    public static CompoundTag createPoiChunkFromSlimeSections(CompoundBinaryTag slimePoiSections, int dataVersion) {
        CompoundTag tag = new CompoundTag();
        tag.put("Sections", Converter.convertTag(slimePoiSections));
        tag.putInt("DataVersion", dataVersion);
        return tag;
    }

    public static CompoundBinaryTag toSlimeSections(PoiChunk poiChunk) {
        CompoundTag save = poiChunk.save();
        return getSlimeSectionsFromPoiCompound(save);
    }

    public static CompoundBinaryTag getSlimeSectionsFromPoiCompound(CompoundTag save) {
        if(save == null) return null;

        CompoundTag sections = save.getCompoundOrEmpty("Sections");
        return Converter.convertTag(sections);
    }
}
