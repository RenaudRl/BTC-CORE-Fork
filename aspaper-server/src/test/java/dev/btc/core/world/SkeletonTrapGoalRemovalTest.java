package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.entity.animal.equine.SkeletonTrapGoal;
import org.junit.jupiter.api.Test;

/**
 * The trap goal of a skeleton horse runs inside the loop of the goal selector over its goals, and used to
 * remove itself from the very set being walked: the open-addressing set of the selector moves its entries when
 * one is removed, and the loop then meets a null or skips goals (the skeleton horse trap NPE of Leaf 0278).
 * The goal now stays registered and turns itself off.
 */
class SkeletonTrapGoalRemovalTest {

    private static final int HORSES = 300;
    private static final int OTHER_GOALS = 24;

    @org.junit.jupiter.api.BeforeAll
    static void bootstrapRegistries() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void ending_the_trap_inside_the_goal_loop_leaves_the_set_being_walked_alone() throws Exception {
        int damaged = 0;
        for (int h = 0; h < HORSES; h++) {
            SkeletonHorse horse = horse();
            GoalSelector selector = selector(horse);
            for (int g = 0; g < OTHER_GOALS; g++) {
                selector.addGoal(g % 7, new Goal() {
                    @Override
                    public boolean canUse() {
                        return false;
                    }
                });
            }
            horse.setTrap(true);
            int before = selector.getAvailableGoals().size();

            int walked = 0;
            boolean brokeLoop = false;
            try {
                // what GoalSelector#tickRunningGoals does: walk the set while the running goal ends the trap
                for (WrappedGoal goal : selector.getAvailableGoals()) {
                    walked++;
                    if (goal == null) {
                        brokeLoop = true;
                        break;
                    }
                    if (goal.getGoal() instanceof SkeletonTrapGoal) {
                        horse.setTrap(false);
                    }
                }
            } catch (RuntimeException e) {
                brokeLoop = true;
            }
            if (brokeLoop || walked != before || selector.getAvailableGoals().size() != before) damaged++;
        }

        assertEquals(0, damaged, "horses whose goal loop was broken by the end of the trap");
    }

    @Test
    void turning_the_trap_off_and_on_again_registers_the_goal_once() throws Exception {
        SkeletonHorse horse = horse();

        horse.setTrap(true);
        horse.setTrap(false);
        horse.setTrap(true);

        long trapGoals = selector(horse).getAvailableGoals().stream().filter(g -> g.getGoal() instanceof SkeletonTrapGoal).count();
        assertEquals(1, trapGoals);
        assertTrue(horse.isTrap());
    }

    // --- plumbing -------------------------------------------------------------------------------------

    /** A horse whose constructor did not run (it needs a whole level): only the fields of the trap exist. */
    private static SkeletonHorse horse() throws ReflectiveOperationException {
        SkeletonHorse horse = mock(SkeletonHorse.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        set(Mob.class, "goalSelector", horse, new GoalSelector());
        set(SkeletonHorse.class, "skeletonTrapGoal", horse, new SkeletonTrapGoal(horse));
        return horse;
    }

    private static GoalSelector selector(SkeletonHorse horse) throws ReflectiveOperationException {
        java.lang.reflect.Field field = Mob.class.getDeclaredField("goalSelector");
        field.setAccessible(true);
        return (GoalSelector) field.get(horse);
    }

    private static void set(Class<?> owner, String name, Object target, Object value) throws ReflectiveOperationException {
        java.lang.reflect.Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
