import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
 * resolves it in the target jars, including superclasses and interfaces. It also looks up the methods and fields
 * that mixins name in their annotations, because a missing target only fails when the game starts. Deliberate version branches that use
 * reflection are not visible here and are not reported.
 *
 * <p>Usage (Java 25): {@code java scripts/qa/LinkCheck.java <mod.jar> <minecraft.jar> [library.jar ...]}.
 * For NeoForge, pass the patched Minecraft jar and the NeoForge universal, bus and loader jars.
 * Exit code 0 means every reference resolves; 1 lists the unresolved ones.
 */
public final class LinkCheck {
    private static final Map<String, byte[]> TARGET = new HashMap<>();
    private static final Map<String, ClassModel> PARSED = new HashMap<>();
    private static int mixinTargets;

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
            mixinTargets(entry.getKey(), model, unresolved);
        }
        System.out.println("LINKCHECK mixin targets=" + mixinTargets);
        unresolved.forEach(System.out::println);
        System.out.println("LINKCHECK unresolved=" + unresolved.size());
        System.exit(unresolved.isEmpty() ? 0 : 1);
    }

    /** Injection points marked {@code require = 0} may be absent and are skipped, like mixins into other mods. */
    private static void mixinTargets(String mixin, ClassModel model, Set<String> unresolved) {
        List<String> targets = new ArrayList<>();
        for (Annotation annotation : annotations(model))
            if (type(annotation).endsWith("/Mixin;")) for (AnnotationElement element : annotation.elements())
                for (String target : strings(element.value()))
                    targets.add(target.startsWith("L") && target.endsWith(";") ? target.substring(1, target.length() - 1) : target.replace('.', '/'));
        targets.removeIf(target -> !checked(target));
        for (String target : targets) {
            if (!TARGET.containsKey(target)) {
                unresolved.add(mixin + " -> missing mixin target " + target);
                continue;
            }
            for (MethodModel method : model.methods()) for (Annotation annotation : annotations(method)) {
                String kind = type(annotation);
                if (!kind.startsWith("Lorg/spongepowered/") && !kind.startsWith("Lcom/llamalad7/")) continue;
                if (kind.endsWith("/Shadow;") && !resolve(target, method.methodName().stringValue(), method.methodType().stringValue(), false, new HashSet<>()))
                    unresolved.add(mixin + " -> shadow " + target + "#" + method.methodName().stringValue());
                if (kind.endsWith("/Shadow;")) mixinTargets++;
                if (optional(annotation)) continue;
                for (AnnotationElement element : annotation.elements()) {
                    if (element.name().equalsString("method")) for (String name : strings(element.value())) {
                        mixinTargets++;
                        int descriptor = name.indexOf('(');
                        String plain = descriptor < 0 ? name : name.substring(0, descriptor);
                        boolean found = ClassFile.of().parse(TARGET.get(target)).methods().stream().anyMatch(candidate ->
                                candidate.methodName().equalsString(plain) && (descriptor < 0 || candidate.methodType().equalsString(name.substring(descriptor))));
                        if (!found) unresolved.add(mixin + " -> injection into " + target + "#" + name);
                    }
                    if (element.name().equalsString("at")) points(element.value(), mixin, unresolved);
                }
            }
            for (FieldModel shadow : model.fields()) for (Annotation annotation : annotations(shadow)) if (type(annotation).endsWith("/Shadow;")) {
                mixinTargets++;
                if (!resolve(target, shadow.fieldName().stringValue(), shadow.fieldType().stringValue(), true, new HashSet<>()))
                    unresolved.add(mixin + " -> shadow " + target + "." + shadow.fieldName().stringValue());
            }
        }
    }

    /** {@code @At(target = "Lowner;name(descriptor)")} or {@code "Lowner;name:descriptor"}. */
    private static void points(AnnotationValue value, String mixin, Set<String> unresolved) {
        if (value instanceof AnnotationValue.OfArray array) array.values().forEach(part -> points(part, mixin, unresolved));
        if (!(value instanceof AnnotationValue.OfAnnotation point)) return;
        for (AnnotationElement element : point.annotation().elements()) if (element.name().equalsString("target")) for (String target : strings(element.value())) {
            int owner = target.indexOf(';'), method = target.indexOf('('), field = target.indexOf(':');
            if (!target.startsWith("L") || owner < 0 || method < 0 && field < 0) continue;
            String type = target.substring(1, owner);
            if (!checked(type)) continue;
            mixinTargets++;
            int end = method >= 0 ? method : field;
            if (!resolve(type, target.substring(owner + 1, end), target.substring(method >= 0 ? method : field + 1), method < 0, new HashSet<>()))
                unresolved.add(mixin + " -> injection point " + target);
        }
    }

    private static boolean optional(Annotation annotation) {
        for (AnnotationElement element : annotation.elements())
            if (element.name().equalsString("require") && element.value() instanceof AnnotationValue.OfInt count && count.intValue() == 0) return true;
        return false;
    }

    private static List<Annotation> annotations(AttributedElement element) {
        List<Annotation> all = new ArrayList<>();
        element.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(found -> all.addAll(found.annotations()));
        element.findAttribute(Attributes.runtimeInvisibleAnnotations()).ifPresent(found -> all.addAll(found.annotations()));
        return all;
    }

    private static String type(Annotation annotation) {
        return annotation.className().stringValue();
    }

    /** Strings and class descriptors of an annotation value, also inside arrays. */
    private static List<String> strings(AnnotationValue value) {
        List<String> all = new ArrayList<>();
        switch (value) {
            case AnnotationValue.OfArray array -> array.values().forEach(part -> all.addAll(strings(part)));
            case AnnotationValue.OfString text -> all.add(text.stringValue());
            case AnnotationValue.OfClass type -> all.add(type.className().stringValue());
            default -> {}
        }
        return all;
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
        // A missing Minecraft or NeoForge supertype means a jar was left out; guessing would hide real failures.
        if (checked(owner)) return false;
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
