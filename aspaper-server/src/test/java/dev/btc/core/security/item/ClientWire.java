package dev.btc.core.security.item;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.bukkit.support.RegistryHelper;

/**
 * The bytes a creative client writes for one slot, written here as the client does - each component length-prefixed,
 * nothing measured - so a test reads them with the server's codec and nothing on the server side shapes them first.
 */
final class ClientWire {

    private ClientWire() {
    }

    /** Paper's item obfuscation, which every item written to the wire goes through, reads the registries of the server once. */
    private static boolean sanitizerReady;

    /** For a test class without the feature environment (which loads Paper's configuration before the registries are there). */
    static void setUpRegistriesAndItemSanitizer() {
        RegistryHelper.setup(net.minecraft.world.flag.FeatureFlags.REGISTRY.allFlags());
        initializeItemSanitizer();
    }

    private static synchronized void initializeItemSanitizer() {
        if (sanitizerReady) {
            return;
        }
        sanitizerReady = true;
        final net.minecraft.server.MinecraftServer server = org.mockito.Mockito.mock(net.minecraft.server.MinecraftServer.class);
        org.mockito.Mockito.when(server.registryAccess()).thenReturn(RegistryHelper.registryAccess().freeze());
        try (var access = org.mockito.Mockito.mockStatic(net.minecraft.server.MinecraftServer.class)) {
            access.when(net.minecraft.server.MinecraftServer::getServer).thenReturn(server);
            Class.forName("io.papermc.paper.util.sanitizer.ItemComponentSanitizer");
        } catch (final ClassNotFoundException missing) {
            throw new IllegalStateException(missing);
        }
    }

    /** Reads the components {@code sent} sets as the server reads a creative slot packet. */
    static ItemStack receivedInCreative(final ItemStack sent) {
        final List<TypedDataComponent<?>> components = new java.util.ArrayList<>();
        sent.getComponentsPatch().split().added().forEach(components::add);
        return receivedInCreative(sent.getItem(), components);
    }

    /** Reads {@code components} on {@code item} as the server reads a creative slot packet. */
    static ItemStack receivedInCreative(final Item item, final List<TypedDataComponent<?>> components) {
        final RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            buf.writeShort(36);
            buf.writeVarInt(1);
            Item.STREAM_CODEC.encode(buf, item.builtInRegistryHolder());
            buf.writeVarInt(components.size());
            buf.writeVarInt(0);
            for (final TypedDataComponent<?> component : components) {
                writeDelimited(buf, component);
            }
            final ServerboundSetCreativeModeSlotPacket packet = ServerboundSetCreativeModeSlotPacket.STREAM_CODEC.decode(buf);
            if (buf.readableBytes() != 0) {
                throw new AssertionError(buf.readableBytes() + " bytes left unread");
            }
            return packet.itemStack();
        } finally {
            buf.release();
        }
    }

    private static <T> void writeDelimited(final RegistryFriendlyByteBuf output, final TypedDataComponent<T> component) {
        initializeItemSanitizer();
        final DataComponentType<T> type = component.type();
        DataComponentType.STREAM_CODEC.encode(output, type);
        final RegistryFriendlyByteBuf value = new RegistryFriendlyByteBuf(Unpooled.buffer(), output);
        try {
            type.streamCodec().encode(value, component.value());
            output.writeVarInt(value.readableBytes());
            output.writeBytes(value);
        } finally {
            value.release();
        }
    }

    /** The number of bytes {@code stack} takes on the wire as a client writes it. */
    static int wireBytes(final ItemStack stack) {
        final RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            for (final TypedDataComponent<?> component : stack.getComponentsPatch().split().added()) {
                writeDelimited(buf, component);
            }
            return buf.readableBytes();
        } finally {
            buf.release();
        }
    }
}
