package dev.btc.core.parallel;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;

/**
 * A {@link RandomSource} that every thread uses without meeting another: each thread draws from its own
 * source. {@code RandomSource.create()} is a {@code LegacyRandomSource}, which throws when two threads
 * advance it at once, so a static one shared by worlds ticking in parallel (the book of an enchanting
 * table, the item factory of the Bukkit API) breaks the tick of whichever world loses the race.
 *
 * <p>Idea of Luminol's {@code ThreadLocalRandomSource} (Correct thread unsafe random sources, GPL-3.0),
 * which wraps a Folia class; rewritten here on the vanilla thread-local source.
 * {@link #setSeed} only reseeds the calling thread's source.
 */
public final class ThreadLocalRandomSource implements RandomSource {

    public static final ThreadLocalRandomSource INSTANCE = new ThreadLocalRandomSource();

    private static final ThreadLocal<RandomSource> LOCAL = ThreadLocal.withInitial(RandomSource::createThreadLocalInstance);

    private ThreadLocalRandomSource() {
    }

    @Override
    public RandomSource fork() {
        return LOCAL.get().fork();
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return LOCAL.get().forkPositional();
    }

    @Override
    public void setSeed(long seed) {
        LOCAL.get().setSeed(seed);
    }

    @Override
    public int nextInt() {
        return LOCAL.get().nextInt();
    }

    @Override
    public int nextInt(int bound) {
        return LOCAL.get().nextInt(bound);
    }

    @Override
    public long nextLong() {
        return LOCAL.get().nextLong();
    }

    @Override
    public boolean nextBoolean() {
        return LOCAL.get().nextBoolean();
    }

    @Override
    public float nextFloat() {
        return LOCAL.get().nextFloat();
    }

    @Override
    public double nextDouble() {
        return LOCAL.get().nextDouble();
    }

    @Override
    public double nextGaussian() {
        return LOCAL.get().nextGaussian();
    }
}
