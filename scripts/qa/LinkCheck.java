import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipFile;

/**
 * Checks that a packaged WorldBinder jar links against another Minecraft release.
 *
 * <p>The JVM resolves fields and methods by exact descriptor. When Mojang changes a field or parameter type
 * (for example {@code Holder.Reference} to {@code Holder}), a jar compiled against the newer release fails with
 * {@code NoSuchFieldError}/{@code NoSuchMethodError} on the older one, but only once that code path runs.
 * This tool reads every Minecraft, Blaze3D and NeoForge member reference from the jar's constant pools and
 * resolves it in the target jars, including superclasses and interfaces. Deliberate version branches that use
 * reflection are not visible here and are not reported.
 *
 * <p>Usage (Java 25): {@code java scripts/qa/LinkCheck.java <mod.jar> <minecraft.jar> [library.jar ...]}.
 * Exit code 0 means every reference resolves; 1 lists the unresolved ones.
 */
public final class LinkCheck {
    private static final Map<String, byte[]> TARGET = new HashMap<>();
    private static final Map<String, ClassModel> PARSED = new HashMap<>();

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: java LinkCheck.java <mod.jar> <minecraft.jar> [library.jar ...]");
            System.exit(2);
        }
        for (int i = 1; i < args.length; i++) load(Path.of(args[i]), TARGET);
        Map<String, byte[]> own = new HashMap<>();
        load(Path.of(args[0]), own);
        Set<String> unresolved = new TreeSet<>();
        for (var entry : own.entrySet()) {
            ClassModel model = ClassFile.of().parse(entry.getValue());
            for (PoolEntry pool : model.constantPool()) {
                if (pool instanceof MemberRefEntry ref) {
                    String owner = ref.owner().asInternalName();
                    if (!checked(owner)) continue;
                    String name = ref.name().stringValue(), descriptor = ref.type().stringValue();
                    boolean field = ref instanceof FieldRefEntry;
                    if (!TARGET.containsKey(owner)) unresolved.add(entry.getKey() + " -> missing class " + owner);
                    else if (!resolve(owner, name, descriptor, field, new HashSet<>()))
                        unresolved.add(entry.getKey() + " -> " + owner + (field ? "." : "#") + name + " " + descriptor);
                } else if (pool instanceof ClassEntry type) {
                    String name = type.asInternalName();
                    if (checked(name) && !TARGET.containsKey(name)) unresolved.add(entry.getKey() + " -> missing class " + name);
                }
            }
        }
        unresolved.forEach(System.out::println);
        System.out.println("LINKCHECK unresolved=" + unresolved.size());
        System.exit(unresolved.isEmpty() ? 0 : 1);
    }

    private static boolean checked(String owner) {
        return owner.startsWith("net/minecraft/") || owner.startsWith("com/mojang/blaze3d/") || owner.startsWith("net/neoforged/");
    }

    private static boolean resolve(String owner, String name, String descriptor, boolean field, Set<String> seen) {
        if (!seen.add(owner)) return false;
        byte[] bytes = TARGET.get(owner);
        if (bytes == null) return resolveLibrary(owner, name, field);
        ClassModel model = PARSED.computeIfAbsent(owner, key -> ClassFile.of().parse(bytes));
        if (field) {
            for (FieldModel candidate : model.fields())
                if (candidate.fieldName().equalsString(name) && candidate.fieldType().equalsString(descriptor)) return true;
        } else {
            for (MethodModel candidate : model.methods())
                if (candidate.methodName().equalsString(name) && candidate.methodType().equalsString(descriptor)) return true;
        }
        if (model.superclass().isPresent() && resolve(model.superclass().get().asInternalName(), name, descriptor, field, seen)) return true;
        for (ClassEntry parent : model.interfaces()) if (resolve(parent.asInternalName(), name, descriptor, field, seen)) return true;
        return false;
    }

    /** JDK supertypes are checked by name; other libraries (DFU, fastutil, ...) are outside this check. */
    private static boolean resolveLibrary(String owner, String name, boolean field) {
        if (!owner.startsWith("java/")) return true;
        try {
            Class<?> type = Class.forName(owner.replace('/', '.'), false, ClassLoader.getPlatformClassLoader());
            if (field) { for (var candidate : type.getFields()) if (candidate.getName().equals(name)) return true; }
            else for (var candidate : type.getMethods()) if (candidate.getName().equals(name)) return true;
            return false;
        } catch (ClassNotFoundException error) {
            return false;
        }
    }

    private static void load(Path jar, Map<String, byte[]> into) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (var entry : Collections.list(zip.entries())) {
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) continue;
                try (var input = zip.getInputStream(entry)) {
                    into.putIfAbsent(name.substring(0, name.length() - 6), input.readAllBytes());
                }
            }
        }
    }
}
