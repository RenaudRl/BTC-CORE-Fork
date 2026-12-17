package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftRegistry;
import org.bukkit.support.DummyServerHelper;
import org.bukkit.support.RegistryHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 7.12 Q1C (grand banc 17.4): the server sends a bundle of 256 000 nodes (769 KiB) whole, its bound going out is in nodes; a
 * creative client sends the slot back as it got it, and the bound coming in is in bytes (262 144), so the bundle came back
 * without its content and replaced the server's: 16 papers lost, nothing in quarantine. An item a client sends back without a
 * component it could not send never destroys the item of the server.
 */
class CreativeEchoTest {

    private static final int SLOT_A = 36;
    private static final int SLOT_B = 37;
    private static final int SLOT_C = 38;

    private final ItemComponentLimits before = ItemComponentLimits.current();

    @BeforeAll
    static void registriesAndServer() {
        // Paper's item obfuscation reads the registries once, before the feature environment would load Paper's configuration
        ClientWire.setUpRegistriesAndItemSanitizer();
        Bukkit.setServer(DummyServerHelper.setup());
        CraftRegistry.setMinecraftRegistry(RegistryHelper.registryAccess());
    }

    private final int quarantineMaxMib = dev.btc.core.config.BTCCoreConfig.itemComponentsQuarantineMaxMib;

    @BeforeEach
    void defaults() {
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);
        dev.btc.core.config.BTCCoreConfig.itemComponentsQuarantineMaxMib = 1_000_000; // the directory of the tests grows from run to run
    }

    @AfterEach
    void restore() {
        ItemComponentLimits.configure(this.before);
        dev.btc.core.config.BTCCoreConfig.itemComponentsQuarantineMaxMib = this.quarantineMaxMib;
    }

    /**
     * A stone of the server a client cannot send whole: a custom_data of 4 strings of 30 000 characters (each one under the
     * 65 535 bytes NBT stores), over the bytes of a component.
     */
    static ItemStack heavyStone(final String marker) {
        final ListTag strings = new ListTag();
        for (int i = 0; i < 4; i++) {
            strings.add(StringTag.valueOf(marker + "x".repeat(30_000)));
        }
        final CompoundTag tag = new CompoundTag();
        tag.put("bulk", strings);
        final ItemStack stone = new ItemStack(Items.STONE);
        stone.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stone;
    }

    /** The files of whole items in the quarantine that hold {@code marker}. */
    static int quarantinedWith(final String marker) throws java.io.IOException {
        assertTrue(ItemQuarantine.awaitIdle(10_000L));
        final java.nio.file.Path directory = ItemQuarantine.directory();
        if (!java.nio.file.Files.isDirectory(directory)) {
            return 0;
        }
        int count = 0;
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(directory)) {
            for (final java.nio.file.Path file : files.filter(f -> f.getFileName().toString().contains("-item-minecraft_")).toList()) {
                if (java.nio.file.Files.readString(file).contains(marker)) {
                    count++;
                }
            }
        }
        return count;
    }

    /** A paper whose custom_data is a list of {@code entries} strings of one character: about 3 bytes and 1 node each. */
    static ItemStack paper(final String value, final int entries) {
        final ListTag list = new ListTag();
        for (int i = 0; i < entries; i++) {
            list.add(StringTag.valueOf(value));
        }
        final CompoundTag tag = new CompoundTag();
        tag.put("bulk", list);
        final ItemStack paper = new ItemStack(Items.PAPER);
        paper.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return paper;
    }

    /** The bundle of the bench: 16 papers of 16 000 entries, 256 000 nodes, under the carrier budget of 262 144 nodes. */
    static ItemStack serverBundle(final String value) {
        final List<ItemStackTemplate> papers = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            papers.add(ItemStackTemplate.fromNonEmptyStack(paper(value, 16_000)));
        }
        final ItemStack bundle = new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(papers));
        bundle.set(DataComponents.CUSTOM_NAME, Component.literal("Courrier"));
        return bundle;
    }

    /** The stack a client gets when the server sends {@code stack}: the bound going out is in nodes. */
    static ItemStack sentToClient(final ItemStack stack) {
        final RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
            return ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        } finally {
            buf.release();
        }
    }

    @Test
    void the_bundle_of_the_bench_goes_out_whole_and_does_not_come_back_whole() {
        final ItemStack bundle = serverBundle("x");

        assertTrue(ItemStack.matches(bundle, sentToClient(bundle)), "under the bound going out (nodes): the client gets it whole");
        final int bytes = ClientWire.wireBytes(bundle);
        assertTrue(bytes > ItemComponentLimits.DEFAULTS.untrustedMaxCarrierBytes(), bytes + " bytes: over the bound coming in");
        final ItemStack back = ClientWire.receivedInCreative(bundle);
        assertTrue(back.get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "what the client sends back has lost its content");
        assertTrue(back.wereComponentsSanitizedDuringDecode());
    }

    @Test
    void a_creative_client_sending_the_slot_back_as_it_got_it_does_not_lose_the_bundle() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(SLOT_A, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_A)), "the 16 papers of the server are lost: " + player.in(SLOT_A).get(DataComponents.BUNDLE_CONTENTS));
    }

    @Test
    void a_bundle_moved_by_a_creative_client_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        // the creative cursor is on the client: picking the bundle up empties A, putting it down sends it into B
        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(player.in(SLOT_A).isEmpty());
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "the bundle arrives without its content: " + player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS));
    }

    @Test
    void a_bundle_swapped_by_a_creative_client_with_a_stone_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);
        player.put(SLOT_B, new ItemStack(Items.STONE, 3));

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.sends(SLOT_A, new ItemStack(Items.STONE, 3));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)));
        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(SLOT_A)));
    }

    // ---- M2: the client sends its slots by increasing index, a move down puts the item down before it takes it out --------

    private static final int INVENTORY_SLOT = 9;
    private static final int OFFHAND_SLOT = 45;

    @Test
    void a_bundle_shift_clicked_from_the_hotbar_into_the_inventory_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(INVENTORY_SLOT, ClientWire.receivedInCreative(sentToClient(bundle))); // 9 before 36
        player.sends(SLOT_A, ItemStack.EMPTY);

        assertTrue(player.in(SLOT_A).isEmpty());
        assertTrue(ItemStack.matches(bundle, player.in(INVENTORY_SLOT)), "put down before it was taken out: " + player.in(INVENTORY_SLOT).get(DataComponents.BUNDLE_CONTENTS));
    }

    @Test
    void a_bundle_in_the_off_hand_swapped_with_a_stone_of_the_hotbar_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(OFFHAND_SLOT, bundle);
        player.put(SLOT_A, new ItemStack(Items.STONE, 3));

        player.sends(SLOT_A, ClientWire.receivedInCreative(sentToClient(bundle))); // F: 36 before 45
        player.sends(OFFHAND_SLOT, new ItemStack(Items.STONE, 3));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_A)), "the bundle of the off hand: " + player.in(SLOT_A));
        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(OFFHAND_SLOT)));
    }

    @Test
    void a_bundle_of_the_hotbar_swapped_into_the_off_hand_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);
        player.put(OFFHAND_SLOT, new ItemStack(Items.STONE, 3));

        player.sends(SLOT_A, new ItemStack(Items.STONE, 3)); // F: 36 before 45, the bundle is taken out first
        player.sends(OFFHAND_SLOT, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(ItemStack.matches(bundle, player.in(OFFHAND_SLOT)));
        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(SLOT_A)));
    }

    @Test
    void a_put_down_waits_for_the_take_out_no_longer_than_its_age() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.atTick(10);
        player.sends(INVENTORY_SLOT, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.atTick(10 + CreativeCarry.PENDING_PUT_MAX_AGE_TICKS + 1);
        player.sends(SLOT_A, ItemStack.EMPTY);

        assertTrue(player.in(INVENTORY_SLOT).get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "a take out that is not the same move");
    }

    // ---- bench replay, Q on a slot: the client throws its copy first, then empties the slot ----------------------------------

    @Test
    void a_bundle_thrown_with_q_from_its_slot_is_thrown_whole_and_once() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(-1, ClientWire.receivedInCreative(sentToClient(bundle))); // THROW: the drop of the client's copy, first
        player.sends(SLOT_A, ItemStack.EMPTY); // then the slot, same tick

        assertTrue(player.in(SLOT_A).isEmpty());
        assertEquals(1, player.thrown.size(), "one item on the ground");
        assertTrue(ItemStack.matches(bundle, player.thrown.getFirst().getItem()), "the bundle on the ground lost its 16 papers: " + player.thrown.getFirst().getItem().get(DataComponents.BUNDLE_CONTENTS));
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));
        assertTrue(player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "thrown, it is not given back a second time");
    }

    @Test
    void a_skeleton_thrown_waits_for_the_slot_no_longer_than_its_age() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.atTick(10);
        player.sends(-1, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.atTick(10 + CreativeCarry.PENDING_PUT_MAX_AGE_TICKS + 1);
        player.sends(SLOT_A, ItemStack.EMPTY);

        assertTrue(player.thrown.getFirst().getItem().get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "another move: the bundle waits in the memory");
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "and is given back once");
    }

    // ---- bench replay 2: Q on the heavy bundle, the drop cancelled by a plugin (a confirmation asked first) ---------------

    @Test
    void a_bundle_whose_throw_a_plugin_cancels_stays_in_its_slot_and_is_shown_there() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        player.dropsCancelled(true);

        player.atTick(1447);
        player.sends(-1, ClientWire.receivedInCreative(sentToClient(bundle))); // the drop of the client's copy, cancelled: it goes back to the hand
        player.sends(SLOT_B, ItemStack.EMPTY); // then the slot, emptied by the client

        assertTrue(player.thrown.isEmpty(), "nothing on the ground");
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "the bundle of the server lost its 16 papers: " + player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS));
        assertTrue(player.in(SLOT_A).isEmpty(), "the copy of the client the cancel gave back is not a second bundle: " + player.in(SLOT_A));
        player.endsTick();
        assertTrue(player.sentBackFor(SLOT_B).stream().anyMatch(sent -> ItemStack.matches(bundle, sent)), "the client is shown the bundle in its slot");
        player.closesInventory();
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "and it is still there once the inventory is closed");
    }

    // ---- bench replay 3: the net, an item of the server taken out of a slot is never forgotten ------------------------------

    @Test
    void the_slot_emptied_again_after_a_cancelled_throw_and_the_close_leave_the_bundle_once_in_the_inventory() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        player.dropsCancelled(true);
        final ItemStack shown = bundle.copy();
        shown.remove(DataComponents.BUNDLE_CONTENTS); // the copy the cancel put back in the hand, as the client shows it

        player.atTick(477);
        player.sends(-1, ClientWire.receivedInCreative(sentToClient(bundle))); // the throw, cancelled
        player.sends(SLOT_B, ItemStack.EMPTY); // kept: its throw did not happen
        player.untilTick(480);
        player.sends(SLOT_A, ClientWire.receivedInCreative(shown)); // the echo of slot 36
        player.sends(SLOT_B, ItemStack.EMPTY); // 37 emptied a second time
        player.untilTick(483);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle))); // 37 sent back: given back
        player.untilTick(484);
        player.sends(SLOT_B, ItemStack.EMPTY); // emptied again
        player.closesInventory();

        assertTrue(player.thrown.isEmpty(), "nothing on the ground");
        assertEquals(1, player.count(bundle), "the bundle with its 16 papers, once, in the inventory: " + player.slots);
    }

    @Test
    void a_light_item_taken_up_and_put_down_whole_elsewhere_is_there_once_after_the_close() throws ReflectiveOperationException {
        final ItemStack light = new ItemStack(Items.DIAMOND_SWORD);
        light.set(DataComponents.CUSTOM_NAME, Component.literal("Light"));
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, light);

        player.sends(SLOT_A, ItemStack.EMPTY); // taken up: the client holds it whole
        player.sends(SLOT_C, ClientWire.receivedInCreative(light)); // and puts it down whole
        player.closesInventory();

        assertEquals(1, player.count(light), "a light item is never remembered: " + player.slots);
    }

    @Test
    void a_heavy_item_taken_up_and_put_down_whole_elsewhere_is_there_once_after_the_close() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY); // taken up, remembered
        player.sends(SLOT_C, bundle.copy()); // put down whole: not a vanilla client (over the bytes it may send), simulated
        player.closesInventory();

        assertEquals(1, player.count(bundle), "the memory is let go when the item comes back whole: " + player.slots);
    }

    @Test
    void an_item_let_go_at_the_close_with_the_inventory_full_is_written_to_the_quarantine() throws Exception {
        final String marker = "q" + Long.toString(System.nanoTime(), 36);
        final ItemStack bundle = serverBundle(marker);
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        for (int slot = 9; slot <= 44; slot++) {
            if (slot != SLOT_B) {
                player.put(slot, new ItemStack(Items.STONE));
            }
        }

        player.sends(SLOT_B, ItemStack.EMPTY); // taken up
        player.sends(SLOT_B, ClientWire.receivedInCreative(new ItemStack(Items.DIRT))); // the slot filled with something else: the inventory is full
        player.closesInventory();

        assertEquals(0, player.count(bundle), "no free slot");
        assertTrue(ItemQuarantine.awaitIdle(10_000L));
        final java.nio.file.Path directory = ItemQuarantine.directory();
        String written = null;
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(directory)) {
            for (final java.nio.file.Path file : files.filter(f -> f.getFileName().toString().endsWith("item-minecraft_bundle.snbt")).toList()) {
                final String text = java.nio.file.Files.readString(file);
                if (text.contains(marker)) {
                    written = text;
                }
            }
        }
        assertTrue(written != null, "the bundle is written to " + directory.toAbsolutePath());
        assertEquals(16, written.split("minecraft:paper", -1).length - 1, "with its 16 papers");
    }

    @Test
    void two_hundred_items_let_go_in_a_second_with_the_inventory_full_get_a_bounded_number_of_files_and_none_is_lost() throws Exception {
        final String marker = "r" + Long.toString(System.nanoTime(), 36);
        final ItemStack heavy = heavyStone(marker);
        final CreativeInventory player = new CreativeInventory();
        for (int slot = 9; slot <= 44; slot++) {
            player.put(slot, heavy.copy());
        }

        player.atTick(100);
        for (int i = 0; i < 200; i++) { // each take lets go of the item taken before it, with no free slot
            final int slot = 9 + i % 36;
            player.sends(slot, ItemStack.EMPTY);
            player.sends(slot, ClientWire.receivedInCreative(new ItemStack(Items.DIRT)));
            if (i % 10 == 9) {
                player.endsTick(); // 200 in 20 ticks: one second
            }
        }

        final int written = quarantinedWith(marker);
        assertTrue(written <= dev.btc.core.config.BTCCoreConfig.itemComponentsCreativeQuarantinePerMinute,
            written + " files written in a second for one player");
        for (int slot = 9; slot <= 44; slot++) {
            player.sends(slot, ItemStack.EMPTY); // the slots free up: what waits in memory goes back
        }
        player.endsTick();
        player.closesInventory();
        assertEquals(36, player.count(heavy) + quarantinedWith(marker), "none is lost: " + player.count(heavy) + " in the inventory, " + written + " written");
    }

    @Test
    void an_item_the_quarantine_has_no_room_for_waits_in_memory_and_goes_back_when_a_slot_is_free() throws Exception {
        final String marker = "s" + Long.toString(System.nanoTime(), 36);
        final ItemStack heavy = heavyStone(marker);
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, heavy);
        for (int slot = 9; slot <= 44; slot++) {
            if (slot != SLOT_B) {
                player.put(slot, new ItemStack(Items.STONE));
            }
        }
        dev.btc.core.config.BTCCoreConfig.itemComponentsQuarantineMaxMib = 0;

        player.sends(SLOT_B, ItemStack.EMPTY); // taken up
        player.sends(SLOT_B, ClientWire.receivedInCreative(new ItemStack(Items.DIRT))); // the inventory is full
        player.closesInventory(); // no slot, no room in the quarantine

        assertEquals(0, player.count(heavy));
        assertEquals(0, quarantinedWith(marker), "the directory is full: not written");
        player.sends(SLOT_C, ItemStack.EMPTY); // a slot frees up
        player.endsTick();
        assertEquals(1, player.count(heavy), "it waited in memory and went back");
    }

    @Test
    void an_item_waiting_in_memory_is_not_given_back_in_a_slot_after_a_change_of_mode() throws Exception {
        final String marker = "m" + Long.toString(System.nanoTime(), 36);
        final ItemStack heavy = heavyStone(marker);
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, heavy);
        for (int slot = 9; slot <= 44; slot++) {
            if (slot != SLOT_B) {
                player.put(slot, new ItemStack(Items.STONE));
            }
        }
        dev.btc.core.config.BTCCoreConfig.itemComponentsQuarantineMaxMib = 0;
        player.sends(SLOT_B, ItemStack.EMPTY); // taken up
        player.sends(SLOT_B, ClientWire.receivedInCreative(new ItemStack(Items.DIRT))); // the inventory is full
        player.closesInventory(); // no slot, no room: it waits in memory
        assertEquals(0, player.count(heavy));

        dev.btc.core.config.BTCCoreConfig.itemComponentsQuarantineMaxMib = 1_000_000;
        player.inMode(net.minecraft.world.level.GameType.SURVIVAL); // out of creative (a plugin may swap the inventory)
        player.put(SLOT_C, ItemStack.EMPTY); // a slot frees up in survival
        player.endsTick();

        assertEquals(0, player.count(heavy), "an item of creative is not given back in a slot in survival");
        assertEquals(1, quarantinedWith(marker), "it goes to the quarantine");
    }

    @Test
    void the_heavy_bundle_on_the_cursor_goes_to_the_quarantine_and_not_into_the_inventory_of_survival() throws Exception {
        final String marker = "c" + Long.toString(System.nanoTime(), 36);
        final ItemStack bundle = serverBundle(marker);
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY); // taken up on the cursor: in memory, free slots everywhere
        player.changesMode(net.minecraft.world.level.GameType.SURVIVAL);
        player.endsTick();

        assertEquals(0, player.count(bundle), "an item of creative is not put in the inventory of survival: " + player.slots);
        assertEquals(1, quarantinedWith(marker), "it goes to the quarantine");
        String written = null;
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(ItemQuarantine.directory())) {
            for (final java.nio.file.Path file : files.filter(f -> f.getFileName().toString().endsWith("item-minecraft_bundle.snbt")).toList()) {
                final String text = java.nio.file.Files.readString(file);
                if (text.contains(marker)) {
                    written = text;
                }
            }
        }
        assertTrue(written != null);
        assertEquals(16, written.split("minecraft:paper", -1).length - 1, "with its 16 papers");
    }

    @Test
    void an_item_taken_up_and_not_put_down_is_put_back_in_the_inventory_after_its_age() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);

        player.atTick(100);
        player.sends(SLOT_B, ItemStack.EMPTY); // taken up, and no packet after
        player.untilTick(100 + CreativeCarry.MAX_AGE_TICKS + 2);

        assertEquals(1, player.count(bundle), "put back once: " + player.slots);
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_A)), "in the first free slot");
        assertTrue(player.sentBackFor(SLOT_A).stream().anyMatch(sent -> ItemStack.matches(bundle, sent)), "and shown there");
    }

    @Test
    void a_bundle_whose_throw_the_drop_limiter_holds_back_stays_in_its_slot() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        player.dropsThrottled(true);

        player.sends(-1, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.sends(SLOT_B, ItemStack.EMPTY);

        assertTrue(player.thrown.isEmpty());
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "the bundle stays in its slot");
        assertTrue(player.in(SLOT_A).isEmpty());
    }

    @Test
    void a_cancelled_throw_waits_for_the_slot_no_longer_than_its_age() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        player.dropsCancelled(true);

        player.atTick(10);
        player.sends(-1, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.atTick(10 + CreativeCarry.PENDING_PUT_MAX_AGE_TICKS + 1);
        player.sends(SLOT_B, ItemStack.EMPTY);

        assertTrue(player.in(SLOT_B).isEmpty(), "another move: the slot is emptied");
        player.sends(SLOT_C, ClientWire.receivedInCreative(sentToClient(bundle)));
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_C)), "and the bundle is given back where it is put down");
    }

    // ---- bench replay, a heavy paper put into the bundle by the client: the server keeps its bundle ------------------------

    private static final int PAPER_SLOT = 9;

    /** The bundle of the server with one more heavy paper, as the client builds it when the paper is put in. */
    private static ItemStack withOneMorePaper(final ItemStack bundle, final ItemStack paper) {
        final ItemStack more = bundle.copy();
        final List<ItemStackTemplate> papers = new ArrayList<>(bundle.get(DataComponents.BUNDLE_CONTENTS).items());
        papers.add(ItemStackTemplate.fromNonEmptyStack(paper));
        more.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(papers));
        return more;
    }

    @Test
    void a_paper_the_client_puts_into_a_bundle_the_server_keeps_goes_back_to_its_slot() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final ItemStack paper = paper("x", 16_000);
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        player.put(PAPER_SLOT, paper);

        player.sends(PAPER_SLOT, ItemStack.EMPTY); // the paper taken up
        player.sends(SLOT_B, ClientWire.receivedInCreative(withOneMorePaper(bundle, paper))); // the bundle of 17, over the bytes: kept at 16

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "the server keeps its bundle of 16");
        assertTrue(ItemStack.matches(paper, player.in(PAPER_SLOT)), "the paper is lost: " + player.in(PAPER_SLOT));
        assertEquals(1, player.sentBackFor(PAPER_SLOT).size(), "the client is shown the paper back");
        player.sends(PAPER_SLOT, ItemStack.EMPTY); // the paper taken up again: once more in the memory, nowhere else
        player.sends(SLOT_B, ClientWire.receivedInCreative(withOneMorePaper(bundle, paper)));
        assertTrue(ItemStack.matches(paper, player.in(PAPER_SLOT)), "back once more");
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)));
    }

    @Test
    void a_paper_taken_up_does_not_go_back_to_its_slot_when_something_else_is_there() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final ItemStack paper = paper("x", 16_000);
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, bundle);
        player.put(PAPER_SLOT, paper);

        player.sends(PAPER_SLOT, ItemStack.EMPTY);
        player.sends(PAPER_SLOT, new ItemStack(Items.STONE, 3));
        player.sends(SLOT_B, ClientWire.receivedInCreative(withOneMorePaper(bundle, paper)));

        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(PAPER_SLOT)), "nothing is put over what the slot holds");
    }

    // ---- L3: a packet of a few bytes does not get 769 KiB sent back at will ------------------------------------------------

    /** A stone whose max_stack_size of 500 travels as a VarInt and that the persistent codec (1 to 99) refuses: a few bytes, left out. */
    private static ItemStack tinyStrippedStone() {
        return ClientWire.receivedInCreative(Items.STONE, List.of(new TypedDataComponent<>(DataComponents.MAX_STACK_SIZE, 500)));
    }

    /**
     * What 40 ticks (2 s) of the budget of the slots shown again allow with the default of 1 MiB a second, the bucket full at the
     * start: 1 MiB, then 2 MiB more, and the last bundle of 769 025 bytes that starts while some is left.
     */
    private static final int HEAVY_RESENDS_IN_TWO_SECONDS = (1_048_576 + 2 * 1_048_576) / 769_025 + 1;

    private static int bundlesIn(final List<ItemStack> sent) {
        int bundles = 0;
        for (final ItemStack item : sent) {
            if (item.is(Items.BUNDLE) && !item.get(DataComponents.BUNDLE_CONTENTS).isEmpty()) {
                bundles++;
            }
        }
        return bundles;
    }

    @Test
    void packets_of_a_few_bytes_on_every_slot_get_a_bounded_volume_sent_back() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        for (int slot = 1; slot <= 45; slot++) {
            player.put(slot, bundle);
        }
        final ItemStack tiny = tinyStrippedStone();
        assertTrue(tiny.componentsStrippedDuringDecode().contains(DataComponents.MAX_STACK_SIZE), "left out at the decode");

        player.atTick(100);
        for (int tick = 0; tick < 40; tick++) {
            for (int slot = 1; slot <= 45; slot++) {
                player.sends(slot, tiny);
            }
            player.endsTick();
        }

        final int heavy = bundlesIn(player.sentBackAll());
        assertTrue(heavy <= HEAVY_RESENDS_IN_TWO_SECONDS, heavy + " bundles of 769 KiB sent back in 2 s for packets of a few bytes");
        for (int slot = 1; slot <= 45; slot++) {
            assertTrue(ItemStack.matches(bundle, player.in(slot)), "the server keeps the bundle of slot " + slot);
        }
    }

    @Test
    void a_bundle_moved_down_and_up_for_40_ticks_gets_a_bounded_volume_sent_back_and_is_not_lost() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);
        final ItemStack skeleton = ClientWire.receivedInCreative(sentToClient(bundle));

        player.atTick(100);
        for (int tick = 0; tick < 40; tick++) {
            if (tick % 2 == 0) { // down, 36 to 9: put down before taken out (M2)
                player.sends(INVENTORY_SLOT, skeleton);
                player.sends(SLOT_A, ItemStack.EMPTY);
            } else { // up, 9 to 36: taken out before put down
                player.sends(INVENTORY_SLOT, ItemStack.EMPTY);
                player.sends(SLOT_A, skeleton);
            }
            player.endsTick();
        }

        final int heavy = bundlesIn(player.sentBackAll());
        assertTrue(heavy <= HEAVY_RESENDS_IN_TWO_SECONDS, heavy + " bundles of 769 KiB sent back in 2 s for a bundle moved back and forth");
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_A)), "the bundle ends where it was put: " + player.in(SLOT_A).get(DataComponents.BUNDLE_CONTENTS));
        assertTrue(player.in(INVENTORY_SLOT).isEmpty(), "and only there");
        assertTrue(player.thrown.isEmpty());
    }

    @Test
    void a_bundle_given_back_is_not_sent_again_the_client_holds_it() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)));
        assertEquals(0, player.sentBackFor(SLOT_B).size(), "a skeleton of a few bytes would get the item it claims sent back");
    }

    @Test
    void a_moved_bundle_is_given_back_once_and_not_copied() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.sends(SLOT_C, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)));
        assertTrue(player.in(SLOT_C).get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "a second copy of a carrier over the bound coming in");
    }

    // ---- what a client builds: the bound coming in is not relaxed --------------------------------------------------

    @Test
    void a_new_giant_bundle_does_not_replace_the_item_of_a_slot() throws ReflectiveOperationException {
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_B, new ItemStack(Items.STONE, 3));

        player.sends(SLOT_B, ClientWire.receivedInCreative(serverBundle("y")));

        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(SLOT_B)), "the stone of the server stays: " + player.in(SLOT_B));
    }

    @Test
    void a_new_giant_bundle_in_an_empty_slot_comes_without_its_content() throws ReflectiveOperationException {
        final CreativeInventory player = new CreativeInventory();

        player.sends(SLOT_B, ClientWire.receivedInCreative(serverBundle("y")));

        assertEquals(Items.BUNDLE, player.in(SLOT_B).getItem());
        assertTrue(player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS).isEmpty());
    }

    @Test
    void a_giant_bundle_put_down_after_a_pick_up_is_the_one_of_the_server_and_not_the_one_of_the_client() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativeInventory player = new CreativeInventory();
        player.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(serverBundle("y"))); // same name, other content of its own

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "only the content the server had comes back");
        assertFalse(ItemStack.matches(serverBundle("y"), player.in(SLOT_B)));
    }
}
