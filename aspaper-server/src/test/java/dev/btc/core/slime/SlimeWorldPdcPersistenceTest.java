package dev.btc.core.slime;

import static dev.btc.core.slime.SlimeFixtures.keepEverything;
import static dev.btc.core.slime.SlimeFixtures.saveAndRead;
import static dev.btc.core.slime.SlimeFixtures.world;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infernalsuite.asp.Converter;
import com.infernalsuite.asp.SlimeNMSBridgeImpl;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.SlimeWorldInstance;
import com.infernalsuite.asp.level.SlimeBootstrap;
import com.infernalsuite.asp.level.SlimeInMemoryWorld;
import com.infernalsuite.asp.level.SlimeLevelInstance;
import io.papermc.paper.world.saveddata.PaperLevelOverrides;
import io.papermc.paper.world.saveddata.PaperWorldPDC;
import java.lang.reflect.Field;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataContainer;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A key written through {@link SlimeWorldInstance#getPersistentDataContainer()} survives save and reload (ASP #177,
 * Szybks/AdvancedSlimePaper-Fixes 56093e05): the container is the one of the Bukkit world, serialized as "BukkitValues".
 * The reload step reads that tag the way {@code SlimeLevelInstance} does at load; a live level is out of reach of a unit test.
 */
class SlimeWorldPdcPersistenceTest {

    private static final NamespacedKey KEY = new NamespacedKey("btc", "island");

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** A level that holds what a SlimeInMemoryWorld reads from it when saving: its name and the PDC of the Bukkit world. */
    private static SlimeLevelInstance level(CraftPersistentDataContainer worldPdc) throws ReflectiveOperationException {
        SlimeLevelInstance level = mock(SlimeLevelInstance.class);
        PaperLevelOverrides data = mock(PaperLevelOverrides.class);
        when(data.getLevelName()).thenReturn("island");
        when(level.getMinecraftWorld()).thenReturn(level);
        setField(ServerLevel.class, level, "serverLevelData", data);
        setField(ServerLevel.class, level, "persistentDataContainer", worldPdc);
        return level;
    }

    @Test
    void a_key_written_through_the_slime_world_instance_survives_save_and_reload() throws Exception {
        CraftPersistentDataContainer worldPdc = new CraftPersistentDataContainer(SlimeNMSBridgeImpl.PERSISTENT_DATA_TYPE_REGISTRY);
        SlimeWorldInstance instance = new SlimeInMemoryWorld(new SlimeBootstrap(world(keepEverything())), level(worldPdc));

        instance.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, "0001");

        SlimeWorld saved = saveAndRead(((SlimeInMemoryWorld) instance).getSerializableCopy());
        assertTrue(saved.getExtraData().containsKey("BukkitValues"), "the world file carries the BukkitValues tag");
        PersistentDataContainer reloaded = PaperWorldPDC.CODEC
            .parse(NbtOps.INSTANCE, Converter.convertTag(saved.getExtraData().get("BukkitValues")))
            .getOrThrow()
            .persistentData();
        assertEquals("0001", reloaded.get(KEY, PersistentDataType.STRING), "the key is read back after the reload");
    }
}
