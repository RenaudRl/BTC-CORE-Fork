package dev.btc.core.security.item;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import io.papermc.paper.configuration.GlobalConfiguration;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Prediction;
import net.minecraft.util.TickThrottler;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.inventory.CraftInventoryView;
import org.bukkit.event.Event;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.plugin.PluginManager;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * 7.12 Q1C: a creative player whose slots hold what the real handler of the creative slot packet puts in them, with the world,
 * the game mode and the tick of its connection, the items it drops and the slots the server sends back to it.
 */
final class CreativeInventory {

    final Map<Integer, ItemStack> slots = new HashMap<>();
    final List<ItemStack> dropped = new ArrayList<>();
    /** The item entities the drops made, whose item the server may still change. */
    final List<ItemEntity> thrown = new ArrayList<>();
    private final Map<Integer, Slot> slotMocks = new HashMap<>();
    private final ServerGamePacketListenerImpl listener;
    private final ServerGamePacketListenerImpl sentBack = mock(ServerGamePacketListenerImpl.class);
    private final ServerPlayer player = mock(ServerPlayer.class);
    private final PluginManager plugins = mock(PluginManager.class);
    private final MinecraftServer server = mock(MinecraftServer.class);
    private boolean denyNext;

    CreativeInventory() throws ReflectiveOperationException {
        this.listener = mock(ServerGamePacketListenerImpl.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        final PacketProcessor processor = mock(PacketProcessor.class);
        final InventoryMenu menu = mock(InventoryMenu.class);
        final CraftServer craftServer = mock(CraftServer.class);

        when(processor.isSameThread()).thenReturn(true);
        when(this.server.packetProcessor()).thenReturn(processor);
        this.inWorld(this.newLevel());
        this.inMode(GameType.CREATIVE);
        when(this.player.hasInfiniteMaterials()).thenReturn(true);
        when(this.player.registryAccess()).thenReturn(org.bukkit.support.RegistryHelper.registryAccess());
        doAnswer(call -> {
            if (this.dropsCancelled) {
                this.cancelledDrop(call.getArgument(0));
                return null;
            }
            this.dropped.add(call.getArgument(0));
            final ItemEntity entity = mock(ItemEntity.class);
            final java.util.concurrent.atomic.AtomicReference<ItemStack> held = new java.util.concurrent.atomic.AtomicReference<>(call.getArgument(0));
            when(entity.getItem()).thenAnswer(get -> held.get());
            doAnswer(set -> {
                held.set(set.getArgument(0));
                return null;
            }).when(entity).setItem(any(ItemStack.class));
            this.thrown.add(entity);
            return entity;
        }).when(this.player).drop(any(ItemStack.class), anyBoolean(), any(Prediction.class));
        when(menu.getSlot(anyInt())).thenAnswer(call -> this.slot(call.getArgument(0)));
        when(menu.getBukkitView()).thenReturn(mock(CraftInventoryView.class));
        when(craftServer.getPluginManager()).thenReturn(this.plugins);
        doAnswer(call -> {
            if (this.denyNext && call.getArgument(0) instanceof InventoryCreativeEvent event) {
                this.denyNext = false;
                event.setResult(Event.Result.DENY);
            }
            return null;
        }).when(this.plugins).callEvent(any());
        set(Player.class, this.player, "inventoryMenu", menu);
        set(ServerPlayer.class, this.player, "connection", this.sentBack);
        this.listener.player = this.player;
        set(findDeclaring(this.listener.getClass(), "cserver"), this.listener, "cserver", craftServer);
        set(ServerGamePacketListenerImpl.class, this.listener, "dropSpamThrottler", new TickThrottler(20, 1480));
    }

    /** A world of the same server. */
    ServerLevel newLevel() {
        final ServerLevel level = mock(ServerLevel.class);
        when(level.getServer()).thenReturn(this.server);
        when(level.enabledFeatures()).thenReturn(FeatureFlags.REGISTRY.allFlags());
        return level;
    }

    void inWorld(final ServerLevel level) {
        when(this.player.level()).thenReturn(level);
    }

    void inMode(final GameType mode) {
        when(this.player.gameMode()).thenReturn(mode);
    }

    /** What ServerPlayer#setGameMode does for the memory: let go before the event, then the new mode. */
    void changesMode(final GameType mode) {
        this.listener.forgetCreativeCarry(CreativeCarry.Release.MODE_CHANGED);
        this.inMode(mode);
    }

    /** The tick count of the connection. */
    void atTick(final int tick) throws ReflectiveOperationException {
        this.tick = tick;
        set(ServerGamePacketListenerImpl.class, this.listener, "tickCount", tick);
    }

    private int tick;

    /** The end of a tick of the connection: the slots the server shows again when it may (none to call before the budget). */
    void endsTick() throws ReflectiveOperationException {
        try {
            ServerGamePacketListenerImpl.class.getMethod("flushCreativeResends").invoke(this.listener);
        } catch (final NoSuchMethodException before) {
            // the handler before the budget of the slots shown again
        }
        this.atTick(this.tick + 1);
    }

    /** Ends the ticks of the connection until {@code tick}. */
    void untilTick(final int tick) throws ReflectiveOperationException {
        while (this.tick < tick) {
            this.endsTick();
        }
    }

    /** How many slots hold {@code item} (same item, same components, same count). */
    int count(final ItemStack item) {
        int count = 0;
        for (final ItemStack held : this.slots.values()) {
            if (ItemStack.matches(item, held)) {
                count++;
            }
        }
        return count;
    }

    /** Every slot packet the server sent back. */
    List<ItemStack> sentBackAll() {
        final List<ItemStack> items = new ArrayList<>();
        for (int slot = 0; slot <= 45; slot++) {
            items.addAll(this.sentBackFor(slot));
        }
        return items;
    }

    /** The next creative event is refused by a plugin. */
    void denyNextEvent() {
        this.denyNext = true;
    }

    /** Drops are refused by the spam limiter from now on. */
    void dropsThrottled(final boolean throttled) throws ReflectiveOperationException {
        final TickThrottler throttler = new TickThrottler(20, throttled ? 1 : 1480);
        if (throttled) {
            throttler.increment(); // over its threshold (a threshold of 0 means no limit)
        }
        set(ServerGamePacketListenerImpl.class, this.listener, "dropSpamThrottler", throttler);
    }

    private boolean dropsCancelled;

    /**
     * A plugin cancels the {@code PlayerDropItemEvent} of the drops from now on (a confirmation asked first). What
     * {@code LivingEntity#drop} does then: the item goes back to the main hand (hotbar 0, menu slot 36) when it is empty, else
     * to the first empty slot of the inventory ({@code addItem}: hotbar, then main inventory), and no entity is made.
     */
    void dropsCancelled(final boolean cancelled) {
        this.dropsCancelled = cancelled;
    }

    private void cancelledDrop(final ItemStack item) {
        final ItemStack back = item.copy(); // CraftItemStack.asNMSCopy of the item of the entity
        if (this.in(36).isEmpty()) {
            this.slots.put(36, back);
            return;
        }
        for (int index = 37; index <= 44; index++) {
            if (this.in(index).isEmpty()) {
                this.slots.put(index, back);
                return;
            }
        }
        for (int index = 9; index <= 35; index++) {
            if (this.in(index).isEmpty()) {
                this.slots.put(index, back);
                return;
            }
        }
    }

    private Slot slot(final int index) {
        return this.slotMocks.computeIfAbsent(index, i -> {
            final Slot slot = mock(Slot.class);
            when(slot.getItem()).thenAnswer(call -> this.in(i));
            doAnswer(call -> this.slots.put(i, call.getArgument(0))).when(slot).setByPlayer(any(ItemStack.class));
            return slot;
        });
    }

    ItemStack in(final int index) {
        return this.slots.getOrDefault(index, ItemStack.EMPTY);
    }

    void put(final int index, final ItemStack stack) {
        this.slots.put(index, stack);
    }

    /** The client sends {@code stack} for slot {@code index} (negative: dropped out of the inventory). */
    void sends(final int index, final ItemStack stack) {
        try (MockedStatic<GlobalConfiguration> configuration = mockStatic(GlobalConfiguration.class)) {
            final GlobalConfiguration paper = new GlobalConfiguration();
            paper.unsupportedSettings = paper.new UnsupportedSettings();
            configuration.when(GlobalConfiguration::get).thenReturn(paper);
            this.listener.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket((short) index, stack));
        }
    }

    /** The client asks to respawn after a death; what the player list does then is not under test. */
    void respawns() {
        when(this.player.getHealth()).thenReturn(0.0F);
        try {
            this.listener.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        } catch (final RuntimeException afterTheRespawnStarted) {
            // the player list of a mocked server
        }
    }

    /** The client closes its inventory (container 0); what the close event does then is not under test. */
    void closesInventory() {
        try {
            this.listener.handleContainerClose(new ServerboundContainerClosePacket(0));
        } catch (final RuntimeException afterTheCloseStarted) {
            // the close event of a mocked player
        }
    }

    /** The slot packets the server sent back for slot {@code index}. */
    List<ItemStack> sentBackFor(final int index) {
        final ArgumentCaptor<Packet<?>> packets = ArgumentCaptor.forClass(Packet.class);
        try {
            verify(this.sentBack, atLeast(0)).send(packets.capture());
        } catch (final AssertionError none) {
            return List.of();
        }
        final List<ItemStack> items = new ArrayList<>();
        for (final Packet<?> packet : packets.getAllValues()) {
            if (packet instanceof ClientboundContainerSetSlotPacket slotPacket && slotPacket.getSlot() == index) {
                items.add(slotPacket.getItem());
            }
        }
        return items;
    }

    private static Class<?> findDeclaring(final Class<?> type, final String field) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                c.getDeclaredField(field);
                return c;
            } catch (final NoSuchFieldException next) {
                // look up
            }
        }
        throw new IllegalStateException(field);
    }

    private static void set(final Class<?> declaring, final Object target, final String name, final Object value) throws ReflectiveOperationException {
        final Field field = declaring.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
