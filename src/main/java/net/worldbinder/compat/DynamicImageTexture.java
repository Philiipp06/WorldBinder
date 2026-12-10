package net.worldbinder.compat;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.Supplier;

/**
 * A CPU image shown as a GUI texture and re-uploaded after edits.
 * Minecraft 26.1–26.3 use {@code DynamicTexture}; 26.4 replaced it with GPU texture resources registered
 * through an external texture provider. Both are reached reflectively so one jar supports every version.
 */
public final class DynamicImageTexture implements AutoCloseable {
    private static final Backend BACKEND = Backend.detect();

    private final Identifier id;
    private final NativeImage image;
    private final Object texture;
    private boolean closed;

    private DynamicImageTexture(Identifier id, NativeImage image, Object texture) {
        this.id = id;
        this.image = image;
        this.texture = texture;
    }

    /** Registers {@code image} under {@code id}; the returned texture owns the image from now on. */
    public static DynamicImageTexture register(Identifier id, String label, NativeImage image) {
        TextureManager manager = Minecraft.getInstance().getTextureManager();
        try {
            return new DynamicImageTexture(id, image, BACKEND.register(manager, id, label, image));
        } catch (ReflectiveOperationException error) {
            image.close();
            throw new IllegalStateException("Could not create live map texture " + id, error);
        }
    }

    public Identifier id() { return id; }
    public NativeImage image() { return image; }

    /** Sends the current image pixels to the GPU. */
    public void upload() {
        if (closed) return;
        try {
            BACKEND.upload(texture, image);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not upload live map texture " + id, error);
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        Minecraft.getInstance().getTextureManager().release(id);
        try {
            BACKEND.close(texture, image);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not release live map texture " + id, error);
        }
    }

    private interface Backend {
        Object register(TextureManager manager, Identifier id, String label, NativeImage image) throws ReflectiveOperationException;
        void upload(Object texture, NativeImage image) throws ReflectiveOperationException;
        void close(Object texture, NativeImage image) throws ReflectiveOperationException;

        static Backend detect() {
            try {
                return new Modern();
            } catch (ReflectiveOperationException modernMissing) {
                try {
                    return new Legacy();
                } catch (ReflectiveOperationException legacyMissing) {
                    legacyMissing.addSuppressed(modernMissing);
                    throw new IllegalStateException("No supported dynamic texture API", legacyMissing);
                }
            }
        }
    }

    /** Minecraft 26.1–26.3: {@code DynamicTexture} owns the image and is closed by {@code TextureManager.release}. */
    private static final class Legacy implements Backend {
        private final Constructor<?> create;
        private final Method register;
        private final Method upload;

        Legacy() throws ReflectiveOperationException {
            Class<?> dynamic = Class.forName("net.minecraft.client.renderer.texture.DynamicTexture");
            Class<?> abstractTexture = Class.forName("net.minecraft.client.renderer.texture.AbstractTexture");
            create = dynamic.getConstructor(Supplier.class, NativeImage.class);
            register = TextureManager.class.getMethod("register", Identifier.class, abstractTexture);
            upload = dynamic.getMethod("upload");
        }

        @Override public Object register(TextureManager manager, Identifier id, String label, NativeImage image) throws ReflectiveOperationException {
            Supplier<String> name = () -> label;
            Object texture = create.newInstance(name, image);
            register.invoke(manager, id, texture);
            return texture;
        }

        @Override public void upload(Object texture, NativeImage image) throws ReflectiveOperationException {
            upload.invoke(texture);
        }

        @Override public void close(Object texture, NativeImage image) {
            // TextureManager.release already closed the DynamicTexture and its image.
        }
    }

    /** Minecraft 26.4+: GPU texture resources behind an external provider; WorldBinder keeps and closes the image. */
    private static final class Modern implements Backend {
        private final Method from2dImage;
        private final Constructor<?> provider;
        private final Method registerProvider;
        private final Method device;
        private final Method encoder;
        private final Method gpuTexture;
        private final Method write;
        private final Method closeResources;

        Modern() throws ReflectiveOperationException {
            Class<?> resources = Class.forName("net.minecraft.client.renderer.texture.TextureResources");
            Class<?> external = Class.forName("net.minecraft.client.renderer.texture.ExternalTextureProvider");
            Class<?> textureProvider = Class.forName("net.minecraft.client.renderer.texture.TextureProvider");
            from2dImage = resources.getMethod("from2dImage", Supplier.class, NativeImage.class);
            provider = external.getConstructor(resources);
            registerProvider = TextureManager.class.getMethod("registerProvider", Identifier.class, textureProvider);
            device = Class.forName("com.mojang.blaze3d.systems.RenderSystem").getMethod("getDevice");
            encoder = device.getReturnType().getMethod("createCommandEncoder");
            gpuTexture = resources.getMethod("texture");
            write = NativeImage.class.getMethod("writeToGpuTexture", encoder.getReturnType(), gpuTexture.getReturnType());
            closeResources = resources.getMethod("close");
        }

        @Override public Object register(TextureManager manager, Identifier id, String label, NativeImage image) throws ReflectiveOperationException {
            Supplier<String> name = () -> label;
            Object resources = from2dImage.invoke(null, name, image);
            registerProvider.invoke(manager, id, provider.newInstance(resources));
            return resources;
        }

        @Override public void upload(Object texture, NativeImage image) throws ReflectiveOperationException {
            Object commands = encoder.invoke(device.invoke(null));
            write.invoke(image, commands, gpuTexture.invoke(texture));
        }

        @Override public void close(Object texture, NativeImage image) throws ReflectiveOperationException {
            closeResources.invoke(texture);
            image.close();
        }
    }
}
