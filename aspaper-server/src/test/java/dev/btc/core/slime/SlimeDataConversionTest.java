package dev.btc.core.slime;

import static dev.btc.core.slime.SlimeFixtures.chunk;
import static dev.btc.core.slime.SlimeFixtures.keepEverything;
import static dev.btc.core.slime.SlimeFixtures.world;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.data.DFUConverter;
import com.infernalsuite.asp.data.SimpleDataFixerConverter;
import com.infernalsuite.asp.skeleton.SkeletonSlimeWorld;
import com.infernalsuite.asp.util.Util;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.List;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * The data converters of the Slime format (ASP d4d52cf938, David): data newer than the server is left alone, not
 * converted back, and the entities DFU converts are converted as entities, not as chunks.
 */
class SlimeDataConversionTest {

    /** The data version of 1.10.2, whose entity ids are bare names such as "Pig" (namespaced since 1.11). */
    private static final int V1_10_2 = 512;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static SkeletonSlimeWorld newerThanTheServer() {
        SkeletonSlimeWorld base = world(keepEverything(), chunk(0, 0).entities(SlimeFixtures.entity("minecraft:pig", 10.0)).build());
        int newer = SharedConstants.getCurrentVersion().dataVersion().version() + 1000;
        Long2ObjectMap<SlimeChunk> storage = new Long2ObjectOpenHashMap<>();
        for (SlimeChunk stored : base.getChunkStorage()) {
            storage.put(Util.chunkPosition(stored.getX(), stored.getZ()), stored);
        }
        return new SkeletonSlimeWorld(base.getName(), null, false, storage, base.getExtraData(), base.getPropertyMap(), newer);
    }

    @Test
    void the_data_fixer_converter_leaves_data_newer_than_the_server_alone() {
        SlimeWorld newer = newerThanTheServer();

        assertSame(newer, new SimpleDataFixerConverter().readFromData(newer));
    }

    @Test
    void the_dfu_converter_leaves_data_newer_than_the_server_alone() {
        SlimeWorld newer = newerThanTheServer();

        assertSame(newer, new DFUConverter().readFromData(newer));
    }

    @Test
    void the_dfu_converter_converts_an_old_entity_as_an_entity() {
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        MinecraftServer server = mock(MinecraftServer.class);
        when(server.getFixerUpper()).thenReturn(DataFixers.getDataFixer());
        List<CompoundBinaryTag> old = List.of(CompoundBinaryTag.builder().putString("id", "Pig").build());

        List<CompoundBinaryTag> converted;
        try (MockedStatic<MinecraftServer> serverStatic = mockStatic(MinecraftServer.class)) {
            serverStatic.when(MinecraftServer::getServer).thenReturn(server);
            converted = new DFUConverter().convertEntities(old, V1_10_2, current);
        }

        assertEquals("minecraft:pig", converted.get(0).getString("id"), "the entity id is renamed as an entity's is");
    }
}
