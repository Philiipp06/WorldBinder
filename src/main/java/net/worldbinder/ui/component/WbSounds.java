package net.worldbinder.ui.component;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.worldbinder.WorldBinder;
import net.worldbinder.config.WorldBinderConfig;

/** Central, configurable interface sounds. Every WorldBinder menu and HUD feedback routes through here. */
public final class WbSounds {
    private static long lastTickMillis;
    private static long lastHoverMillis;

    private WbSounds() {
    }

    private static final Map<String, SoundEvent> SOUNDS = new ConcurrentHashMap<>();

    /**
     * Looks sounds up by identifier. The {@code SoundEvents} fields changed type between releases
     * ({@code Holder.Reference} in 26.3, {@code Holder} in 26.4); a field reference compiled against one fails on the other.
     */
    private static SoundEvent sound(String path) {
        return SOUNDS.computeIfAbsent(path, key -> BuiltInRegistries.SOUND_EVENT.getValue(Identifier.withDefaultNamespace(key)));
    }

    public static void click() {
        play(sound("ui.button.click"), 1.0F, 0.32F);
    }

    public static void click(SoundManager manager) {
        play(manager, sound("ui.button.click"), 1.0F, 0.32F);
    }

    public static void toggle(boolean enabled) {
        play(sound("ui.button.click"), enabled ? 1.28F : 0.82F, 0.30F);
    }

    public static void tab() {
        play(sound("block.note_block.hat"), 1.65F, 0.22F);
    }

    public static void dropdown(boolean open) {
        play(sound("block.note_block.hat"), open ? 1.9F : 1.35F, 0.20F);
    }

    public static void sliderTick() {
        long now = System.currentTimeMillis();
        if (now - lastTickMillis < 45L) {
            return;
        }
        lastTickMillis = now;
        play(sound("block.note_block.hat"), 2.0F, 0.10F);
    }

    public static void hover() {
        if (!WorldBinder.config().uiHoverSounds) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastHoverMillis < 60L) {
            return;
        }
        lastHoverMillis = now;
        play(sound("block.note_block.hat"), 2.0F, 0.05F);
    }

    public static void open() {
        play(sound("block.amethyst_block.chime"), 1.55F, 0.28F);
    }

    public static void success() {
        play(sound("block.note_block.pling"), 1.62F, 0.30F);
    }

    public static void info() {
        play(sound("block.note_block.chime"), 1.4F, 0.22F);
    }

    public static void warning() {
        play(sound("block.note_block.bit"), 0.95F, 0.24F);
    }

    public static void error() {
        play(sound("block.note_block.bass"), 0.72F, 0.38F);
    }

    public static void movementToggle(boolean enabled) {
        play(sound("block.note_block.pling"), enabled ? 1.78F : 0.94F, 0.26F);
    }

    public static void mapPing() {
        play(sound("block.note_block.xylophone"), 1.7F, 0.18F);
    }

    public static void play(Holder<SoundEvent> sound, float pitch, float volume) {
        play(sound.value(), pitch, volume);
    }

    public static void play(SoundEvent sound, float pitch, float volume) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            return;
        }
        play(client.getSoundManager(), sound, pitch, volume);
    }

    private static void play(SoundManager manager, SoundEvent sound, float pitch, float volume) {
        WorldBinderConfig config = WorldBinder.config();
        if (manager == null || sound == null || !config.uiSounds) {
            return;
        }
        float master = Math.max(0, Math.min(200, config.uiSoundVolumePercent)) / 100.0F;
        if (master <= 0.0F) {
            return;
        }
        // Same as vanilla forUI; that helper changed its parameter types in 26.4.
        manager.play(new SimpleSoundInstance(sound.location(), net.minecraft.sounds.SoundSource.UI, Math.min(1.0F, volume * master), pitch,
                net.minecraft.client.resources.sounds.SoundInstance.createUnseededRandom(), false, 0,
                net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE, 0.0D, 0.0D, 0.0D, true));
    }
}
