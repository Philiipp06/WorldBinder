package net.worldbinder.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueOutput;

/**
 * NBT serialization entry points whose registry parameter changed type: {@code HolderLookup.Provider} up to 26.3,
 * {@code HolderGetter.Provider} from 26.4. A direct call compiled against one release fails to link on the other,
 * so these methods are found by name and arity; the block-entity overload taking a {@code ValueOutput} is stable.
 */
public final class NbtCompat {
    private static final MethodHandle CREATE_WITH_CONTEXT = createWithContext();
    private static final MethodHandle UPDATE_TAG = updateTag();

    private NbtCompat() {}

    public static TagValueOutput output(RegistryAccess registries) {
        try {
            return (TagValueOutput) CREATE_WITH_CONTEXT.invoke(ProblemReporter.DISCARDING, registries);
        } catch (RuntimeException | Error error) {
            throw error;
        } catch (Throwable error) {
            throw new IllegalStateException(error);
        }
    }

    /** Same result as {@code BlockEntity.saveWithFullMetadata(registries)} on every supported release. */
    public static CompoundTag saveWithFullMetadata(BlockEntity blockEntity, RegistryAccess registries) {
        TagValueOutput output = output(registries);
        blockEntity.saveWithFullMetadata(output);
        return output.buildResult();
    }

    /** The data the server sends to clients for this block entity: {@code BlockEntity.getUpdateTag(registries)}. */
    public static CompoundTag updateTag(BlockEntity blockEntity, RegistryAccess registries) {
        try {
            return (CompoundTag) UPDATE_TAG.invoke(blockEntity, registries);
        } catch (RuntimeException | Error error) {
            throw error;
        } catch (Throwable error) {
            throw new IllegalStateException(error);
        }
    }

    private static MethodHandle updateTag() {
        for (Method method : BlockEntity.class.getMethods()) {
            if (method.getName().equals("getUpdateTag") && method.getParameterCount() == 1
                    && method.getParameterTypes()[0].isAssignableFrom(RegistryAccess.class)) {
                try {
                    return MethodHandles.publicLookup().unreflect(method);
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException(error);
                }
            }
        }
        throw new IllegalStateException();
    }

    private static MethodHandle createWithContext() {
        for (Method method : TagValueOutput.class.getMethods()) {
            if (method.getName().equals("createWithContext") && Modifier.isStatic(method.getModifiers())
                    && method.getParameterCount() == 2 && method.getParameterTypes()[0] == ProblemReporter.class
                    && method.getParameterTypes()[1].isAssignableFrom(RegistryAccess.class)) {
                try {
                    return MethodHandles.publicLookup().unreflect(method);
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException(error);
                }
            }
        }
        throw new IllegalStateException();
    }
}
