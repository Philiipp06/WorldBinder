package net.worldbinder.test;

import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;

/** What a scenario needs from the loader's test runner. Called from the test thread, never from the game thread. */
interface FeatureDriver {
    void run(Consumer<Minecraft> action);
    void ticks(int count);
    /** Opens a saved world; closing the result returns to the title screen. */
    AutoCloseable open(Path world) throws Exception;

    default void shot(String name) { ticks(4); run(client -> ExpansionUiChecks.shot(client, name)); }

    default void until(String what, int ticks, Predicate<Minecraft> condition) {
        for (int i = 0; i < ticks; i++) {
            boolean[] met = {false};
            run(client -> met[0] = condition.test(client));
            if (met[0]) return;
            ticks(1);
        }
        String[] state = {""};
        run(client -> state[0] = " screen=" + net.worldbinder.compat.ClientCompat.screen(client) + " capture=" + net.worldbinder.client.WorldBinderClient.capture().finishStatusLine());
        throw new AssertionError("Timed out: " + what + state[0]);
    }

    static FeatureDriver of(NativeClientContext context) {
        return new FeatureDriver() {
            @Override public void run(Consumer<Minecraft> action) { context.runOnClient(action); }
            @Override public void ticks(int count) { context.waitTicks(count); }
            @Override public AutoCloseable open(Path world) { return context.openWorld(world); }
        };
    }
}
