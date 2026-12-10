package net.worldbinder.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Scaled WorldBinder screens translate the hover position that 26.4+ widgets read from the extractor.
 * Keep this a pure accessor: any default method turns it into an interface mixin, which Mixin rejects for a class target.
 */
@Mixin(GuiGraphicsExtractor.class)
public interface GuiGraphicsExtractorAccessor {
    @Mutable @Accessor("mouseX") void worldbinder$setMouseX(int value);
    @Mutable @Accessor("mouseY") void worldbinder$setMouseY(int value);
}
