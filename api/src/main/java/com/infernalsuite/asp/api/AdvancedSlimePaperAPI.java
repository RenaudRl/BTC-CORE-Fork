package com.infernalsuite.asp.api;

import com.infernalsuite.asp.api.exceptions.CorruptedWorldException;
import com.infernalsuite.asp.api.exceptions.InvalidWorldException;
import com.infernalsuite.asp.api.exceptions.NewerFormatException;
import com.infernalsuite.asp.api.exceptions.UnknownWorldException;
import com.infernalsuite.asp.api.exceptions.WorldAlreadyExistsException;
import com.infernalsuite.asp.api.exceptions.WorldLoadedException;
import com.infernalsuite.asp.api.exceptions.WorldTooBigException;
import com.infernalsuite.asp.api.loaders.SlimeSerializationAdapter;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.SlimeWorldInstance;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import net.kyori.adventure.util.Services;
import org.bukkit.World;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Main class of the SWM API. From here, you can load
 * worlds and add them to the server's world list.
 * <br>
 * <b>All methods are allowed to be called asynchronously unless specifically stated in the javadoc</b>
 */
public interface AdvancedSlimePaperAPI {

    /**
     * Reads a world using a specified {@link SlimeLoader}.
     * <strong>This world won't be loaded into the server's world list.</strong>
     *
     * <p>BTC-CORE (AD-096): when {@code loader} is a
     * {@link com.infernalsuite.asp.api.loaders.LockableSlimeLoader} and {@code readOnly} is false,
     * this server's lease on the world is taken <em>before</em> the world is read, so the bytes
     * returned are the last ones the previous holder saved. The lease is then renewed while the
     * world is loaded and released once its last save has landed after it is unloaded, or at the
     * end of a stop. A world read but never loaded gives its lease back after one renewal period.
     * A lease lost (another server took the world after it expired) is never taken back: the
     * loaded world's saves are refused for good, its players are moved to the main world and it
     * is unloaded without saving. Blocking I/O: call it off the main thread and off region threads.
     *
     * @param loader      {@link SlimeLoader} used to retrieve the world.
     * @param worldName   Name of the world.
     * @param readOnly    Whether read-only mode is enabled.
     * @param propertyMap A {@link SlimePropertyMap} object containing all the properties of the world.
     * @return A {@link SlimeWorld}, which is the in-memory representation of the world.
     * @throws UnknownWorldException   if the world cannot be found.
     * @throws com.infernalsuite.asp.api.exceptions.WorldLockedException if another server holds
     *                                 the world's lease (a subclass of {@link IOException}).
     * @throws IOException             if the world cannot be obtained from the specified data source.
     * @throws CorruptedWorldException if the world retrieved cannot be parsed into a {@link SlimeWorld} object.
     * @throws NewerFormatException    if the world uses a newer version of the SRF.
     */
    SlimeWorld readWorld(SlimeLoader loader, String worldName, boolean readOnly, SlimePropertyMap propertyMap) throws
            UnknownWorldException, IOException, CorruptedWorldException, NewerFormatException;

    /**
     * Gets a world which has already been loaded by ASWM.
     *
     * @param worldName the name of the world to get
     * @return the loaded world, or {@code null} if no loaded world matches the given name
     */
    SlimeWorldInstance getLoadedWorld(String worldName);

    /**
     * Gets a list of worlds which have been loaded by ASWM.
     * Note: The returned list is immutable, and encompasses a view of the loaded worlds at the time of the method call.
     *
     * @return a list of worlds
     */
    List<SlimeWorldInstance> getLoadedWorlds();

    /**
     * Generates a Minecraft World from a {@link SlimeWorld} and
     * adds it to the server's world list.
     * <br>
     * <b>This method must be called in sync with the Server Thread</b>
     *
     * @param world              {@link SlimeWorldInstance} world to be added to the server's world list
     * @param callWorldLoadEvent Whether to call {@link org.bukkit.event.world.WorldLoadEvent}
     * @throws IllegalArgumentException if the world is already loaded
     * @return Returns a slime world representing a live minecraft world
     */
    SlimeWorldInstance loadWorld(SlimeWorld world, boolean callWorldLoadEvent) throws IllegalArgumentException;

    /**
     * Checks if a {@link SlimeWorld} is loaded on the server.
     *
     * @param world The {@link SlimeWorld} to check.
     * @return {@code true} if the world is loaded, {@code false} otherwise.
     */
    boolean worldLoaded(SlimeWorld world);

    /**
     * Saves a {@link SlimeWorld} into the {@link SlimeLoader} obtained from {@link SlimeWorld#getLoader()}
     * <br>
     * It is suggested to use this instead of {@link World#save()}, as this method will block the current thread until the world is saved
     *
     * <p>BTC-CORE (AD-096): when a world of that name is loaded, it is the live loaded world that is
     * saved, under the lease generation of its own instance — never the object passed in, nor the
     * lease held at the time of the call. On a
     * {@link com.infernalsuite.asp.api.loaders.LockableSlimeLoader}, a world that is <em>not</em>
     * loaded is refused with {@link com.infernalsuite.asp.api.exceptions.WorldLockedException}: such
     * a copy could overwrite a newer version, or bring back a deleted world. Create a new world with
     * {@link #createWorld(SlimeLoader, SlimeWorld)} instead.
     *
     * <p>BTC-CORE ({@code parallel-world-ticking}): call it from the main thread
     * ({@code Bukkit.getGlobalRegionScheduler().execute(plugin, task)}), from the thread of the
     * world itself, or from an async thread. On the thread of <em>another</em> world it throws
     * {@link IllegalStateException} and nothing is saved: the save would be left to the main thread,
     * which waits for the calling tick to end, so this method could neither wait for it nor report
     * its failure. {@link World#save()} asked there is put off to the end of the tick instead, and
     * reports nothing.
     *
     * @param world The {@link SlimeWorld} to save.
     * @throws IOException if the world could not be saved, or the save was refused.
     * @throws IllegalStateException under {@code parallel-world-ticking}, on the thread of another world.
     */
    void saveWorld(SlimeWorld world) throws IOException;

    /**
     * BTC-CORE (AD-096): writes a <em>new</em> world into {@code loader}, and fails if a world of that
     * name already exists there. {@code world} must use {@code loader} as its loader
     * ({@link #createEmptyWorld}, {@link SlimeWorld#clone(String, SlimeLoader)} or
     * {@link #readVanillaWorld} give one), so that it can be loaded with {@link #loadWorld} right after.
     *
     * <p>On a {@link com.infernalsuite.asp.api.loaders.LockableSlimeLoader}, the row is inserted
     * already leased to this server, in one statement: the lease is held and renewed, a
     * {@link #loadWorld} may follow, and it is given back like any lease read but never loaded. On
     * any other loader, it checks that the name is free, then saves. Blocking I/O: call it off the
     * main thread and off region threads.
     *
     * @param loader the source to create the world in
     * @param world  the new world, whose loader is {@code loader}
     * @throws WorldAlreadyExistsException if a world of that name already exists in {@code loader}
     * @throws IllegalArgumentException    if the loader of {@code world} is not {@code loader}
     * @throws IOException                 if the source could not be reached
     */
    void createWorld(SlimeLoader loader, SlimeWorld world) throws WorldAlreadyExistsException, IOException;

    /**
     * BTC-CORE (AD-096): whether {@code worldName} lost its lease (taken by another server, or this
     * server could not renew it for a whole lease) and is being evacuated. It stays {@code true}
     * until the world is unloaded. A world in this state must not receive players: they would be
     * moved out, or kicked, moments later, and nothing they do in it is saved.
     *
     * @param worldName the name of a world
     * @return {@code true} if the world is marked as having lost its lease and is not unloaded yet
     */
    boolean isLeaseLost(String worldName);

    /**
     * Migrates a {@link SlimeWorld} to another datasource.
     *
     * @param worldName     The name of the world to be migrated.
     * @param currentLoader The {@link SlimeLoader} of the data source where the world is currently stored in.
     * @param newLoader     The {@link SlimeLoader} of the data source where the world will be moved to.
     * @throws IOException                 if the world could not be migrated.
     * @throws WorldAlreadyExistsException if a world with the same name already exists inside the new data source.
     * @throws UnknownWorldException       if the world has been removed from the old data source.
     */
    void migrateWorld(String worldName, SlimeLoader currentLoader, SlimeLoader newLoader) throws IOException, WorldAlreadyExistsException, UnknownWorldException;

    /**
     * BTC-CORE (6.11): deletes {@code worldName} from {@code loader}, once every save of that world still being written
     * has landed. Use it instead of {@link SlimeLoader#deleteWorld} whenever the world may have been loaded on this
     * server: the save of a world just unloaded (or an autosave already queued) is written on the save pool after the
     * world has left the server, and a delete made directly through the loader in the meantime is undone when that save
     * lands - the deleted world comes back into its source.
     *
     * <p>The wait is the one {@link #readWorld} makes: at most 60 seconds, after which nothing is deleted, an ERROR is
     * logged and an {@link IOException} is thrown, so that the caller can try again once the save has landed. Saves are
     * tracked by world name, whatever their source.
     *
     * <p>Unload the world first ({@code Bukkit.unloadWorld}): a world still loaded keeps being saved, and its next save
     * writes it back. Nothing here unloads it, or refuses it. On a
     * {@link com.infernalsuite.asp.api.loaders.LockableSlimeLoader} the delete keeps the conditions of that loader (see
     * its documentation). Blocking I/O: call it off the main thread and off region threads.
     *
     * <pre>{@code
     * Bukkit.unloadWorld(worldName, false);
     * // later, on an async thread:
     * AdvancedSlimePaperAPI.instance().deleteWorld(loader, worldName);
     * }</pre>
     *
     * @param loader    the source to delete the world from
     * @param worldName the name of the world
     * @throws UnknownWorldException if {@code loader} has no world of that name (once the saves have landed)
     * @throws IOException           if a save of the world is still being written after the wait (nothing is deleted),
     *                               or the source could not delete it
     */
    void deleteWorld(SlimeLoader loader, String worldName) throws UnknownWorldException, IOException;

    /**
     * Creates an empty world.
     * <br>
     * <b>This method does not load the world, nor save it to a datasource.</b> Use {@link #loadWorld(SlimeWorld, boolean)}, and {@link #saveWorld(SlimeWorld)} for that.
     * <p>BTC-CORE (AD-096): with a {@link com.infernalsuite.asp.api.loaders.LockableSlimeLoader},
     * create the new world with {@link #createWorld(SlimeLoader, SlimeWorld)} <em>before</em>
     * loading it: it is inserted already leased to this server, in one statement, and fails with
     * {@link WorldAlreadyExistsException} if the name exists in the source.
     * {@link #loadWorld} refuses, with {@link IllegalArgumentException}, a world of such a source
     * that this server does not lease (never created this way, nor read with {@link #readWorld}):
     * it could never be saved, every save being refused.
     *
     * @param worldName   Name of the world.
     * @param readOnly    Whether read-only mode is enabled.
     * @param propertyMap A {@link SlimePropertyMap} object containing all the properties of the world.
     * @param loader      The {@link SlimeLoader} used to store the world when it gets loaded, or <code>null</code> if the world is temporary.
     * @return A {@link SlimeWorld}, which is the in-memory representation of the world.
     */
    SlimeWorld createEmptyWorld(String worldName, boolean readOnly, SlimePropertyMap propertyMap, @Nullable SlimeLoader loader);

    /**
     * Reads a vanilla world and converts it to SRF.
     * <br>
     * <b>This method does not load the world, nor save it to a datasource.</b> Use {@link #loadWorld(SlimeWorld, boolean)}, and {@link #saveWorld(SlimeWorld)} for that.
     *
     * @param worldDir  The directory where the world is.
     * @param worldName The name of the world.
     * @param loader    The {@link SlimeLoader} used to store the world when it gets loaded, or <code>null</code> if the world is temporary.
     * @return SlimeWorld to import
     * @throws InvalidWorldException       if the provided directory does not contain a valid world.
     * @throws WorldLoadedException        if the world is loaded on the server.
     * @throws WorldTooBigException        if the world is too big to be imported into the SRF.
     * @throws IOException                 if the world could not be read or stored.
     */
    SlimeWorld readVanillaWorld(File worldDir, String worldName, @Nullable SlimeLoader loader) throws InvalidWorldException, WorldLoadedException, WorldTooBigException, IOException, WorldAlreadyExistsException;

    /**
     * Returns the {@link SlimeSerializationAdapter} used to serialize and deserialize SlimeWorlds.
     * Manual de-/serialization is considered experimental and may change in future versions.
     * <p>
     * <strong>Please use SlimeLoaders where possible</strong>
     *
     * @return A adapter for serializing and deserializing SlimeWorlds
     */
    @ApiStatus.Experimental
    SlimeSerializationAdapter getSerializer();

    /**
     * Gets the instance of the AdvancedSlimePaper API.
     *
     * @return the instance of the AdvancedSlimePaper API
     */
    static AdvancedSlimePaperAPI instance() {
        return Holder.INSTANCE;
    }

    @ApiStatus.Internal
    class Holder {
        private static final AdvancedSlimePaperAPI INSTANCE = Services.service(AdvancedSlimePaperAPI.class).orElseThrow();
    }
}
