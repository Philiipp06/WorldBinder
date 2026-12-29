package net.worldbinder.capture;

import net.minecraft.SharedConstants;
import net.minecraft.client.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.server.Bootstrap;
import net.worldbinder.WorldBinder;
import net.worldbinder.export.common.ExportCompatibility;
import net.worldbinder.platform.*;
import net.worldbinder.profiling.StorageProfiler;
import net.worldbinder.scene.*;
import net.worldbinder.storage.StorageProgress;
import net.worldbinder.validation.ExportValidator;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/**
 * Full-height terrain through the real capture cache, preparation, export and read-back, plus the error of the shown
 * remaining time. Synthetic data and no client; compare runs only on the same machine.
 */
public final class RealisticExportBenchmark {
    private static final int MIN_Y = -64, SURFACE = 70;
    private static final String[] STATES = {
            "minecraft:deepslate[axis=y]", "minecraft:stone", "minecraft:granite", "minecraft:diorite", "minecraft:andesite", "minecraft:tuff",
            "minecraft:gravel", "minecraft:dirt", "minecraft:coal_ore", "minecraft:iron_ore", "minecraft:copper_ore", "minecraft:deepslate_iron_ore",
            "minecraft:deepslate_redstone_ore[lit=false]", "minecraft:oak_log[axis=x]", "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
            "minecraft:water[level=0]", "minecraft:oak_leaves[distance=1,persistent=true,waterlogged=false]", "minecraft:glass"};

    private static volatile long peakHeap;

    public static void main(String[] args) throws Exception {
        Path root = Path.of("realistic-" + System.currentTimeMillis()).toAbsolutePath();
        Files.createDirectories(root);
        Platform.install(new ClientPlatform() {
            public Path gameDirectory(){return root;} public Path configDirectory(){return root.resolve("config");}
            public boolean modLoaded(String id){return false;} public KeyMapping registerKey(KeyMapping key){return key;}
            public void endTick(Consumer<Minecraft> task){} public void hud(BiConsumer<GuiGraphicsExtractor,DeltaTracker> task){}
            public void joined(Runnable task){} public void disconnected(Runnable task){}
        });
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); WorldBinder.init();
        WorldBinder.config().zipWorldExport=false; WorldBinder.config().includeServerResourcePack=false;
        var monitor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"heap monitor");t.setDaemon(true);return t;});
        monitor.scheduleAtFixedRate(()->peakHeap=Math.max(peakHeap,Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory()),0,50,java.util.concurrent.TimeUnit.MILLISECONDS);
        int chunks = args.length == 0 ? 128 : Integer.parseInt(args[0]);
        var result = new LinkedHashMap<String,Object>(); result.put("chunks",chunks);
        var library = new SceneLibrary();
        var scene = new WorldScene(); scene.name="Realistic"; scene.worldIdentity="qa-realistic"; scene.dimension="minecraft:overworld";
        scene.minecraftVersion=scene.targetMinecraftVersion=net.worldbinder.version.TargetMinecraftVersion.CURRENT;
        var store = new CaptureBlockStore(); store.start("realistic");
        long time = System.nanoTime();
        int width = Math.max(1,(int)Math.ceil(Math.sqrt(chunks)));
        for (int n=0;n<chunks;n++) capture(scene,store,n%width,n/width,0);
        store.cache().flushWrites(); time = lap(result,"captureToCache",time);

        // Everything between "Save" and the finished world, in the order the game runs it.
        long total = System.nanoTime();
        WorldScene frozen = freeze(scene,store); time = lap(result,"prepare",total);
        ExportCompatibility.analyze(frozen); time = lap(result,"review",time);
        Path target = root.resolve("world");
        Path saved = save(library,frozen,target,result,"first"); lap(result,"saveToWorldTotal",total);
        result.put("blocks",frozen.blocks.size());
        result.put("archiveBytes",Files.size(saved.resolve("worldbinder/worldbinder_archive.json")));

        time = System.nanoTime();
        library.saveRecoverySnapshot(frozen,RecoveryProjects.folder(net.worldbinder.io.WorldBinderPaths.RECOVERY_ROOT,frozen)); time = lap(result,"recoverySave",time);
        capture(scene,store,0,0,1); store.cache().flushWrites();
        WorldScene updated = freeze(scene,store);
        save(library,updated,target,result,"oneChunkChanged");
        save(library,frozen,root.resolve("again"),result,"repeated");
        WorldBinder.config().zipWorldExport=true; save(library,frozen,root.resolve("zipped"),result,"zipped"); WorldBinder.config().zipWorldExport=false;
        save(library,frozen,root.resolve("last"),result,"last");
        time = System.nanoTime();
        WorldScene reopened = library.read(saved); lap(result,"reopen",time);
        if (reopened.blocks.size()!=frozen.blocks.size() || !ExportValidator.validate(reopened,saved).filesValid) throw new AssertionError("Reopened archive does not match its world");
        time = System.nanoTime();
        var comparison = RevisionComparison.compare(frozen,updated,null); lap(result,"compareRevisions",time);
        if (comparison.unchanged() || comparison.dimensions.getFirst().changedChunks!=1) throw new AssertionError("The comparison must find the one changed chunk");
        time = System.nanoTime();
        library.refresh();net.worldbinder.storage.ProjectRevisions.of(library,frozen.projectId); lap(result,"listRevisions",time);
        result.put("peakHeapMiB",peakHeap>>20);
        store.clear();
        Files.writeString(root.resolve("RESULT.json"),WorldBinder.GSON.toJson(result));
        System.out.println("REALISTIC_BENCHMARK "+new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(result));
    }

    private static WorldScene freeze(WorldScene scene, CaptureBlockStore store) {
        return CaptureSceneSnapshotFactory.copyForStorage(scene,true,store.cache(),Map.of(),store.hotChunks(),Map.of(),key->true);
    }

    private static Path save(SceneLibrary library, WorldScene scene, Path target, Map<String,Object> result, String label) throws Exception {
        var progress = new StorageProgress(Path.of("speeds-"+ProcessHandle.current().pid()+".json").toAbsolutePath()); progress.start(target,scene,false);
        var samples = Collections.synchronizedList(new ArrayList<long[]>());
        var sampler = new Thread(() -> { try { while (true) { samples.add(new long[]{System.nanoTime(),progress.estimatedRemainingMillis()}); Thread.sleep(100); } } catch (InterruptedException done) {} });
        sampler.setDaemon(true); sampler.start();
        long start = System.nanoTime(); Path saved = library.saveWorldFolder(scene,target,progress); long end = System.nanoTime();
        sampler.interrupt(); sampler.join(); progress.finish(saved);
        long total = (end-start)/1_000_000; result.put(label+".save",total); result.put(label+".stages",StorageProfiler.stageTimesSnapshot());
        // Mean error of the displayed remaining time as a share of the total duration; unknown values are counted separately.
        double error = 0; int known = 0, unknown = 0;
        for (long[] sample : List.copyOf(samples)) {
            if (sample[1] < 0) { unknown++; continue; }
            known++; error += Math.abs(sample[1]-(end-sample[0])/1_000_000.0);
        }
        result.put(label+".etaMeanErrorPercent",known==0?null:Math.round(100*error/known/Math.max(1,total)));
        result.put(label+".etaUnknownPercent",Math.round(100.0*unknown/Math.max(1,known+unknown)));
        return saved;
    }

    private static void capture(WorldScene scene, CaptureBlockStore store, int cx, int cz, int seed) {
        long key = ProjectData.chunkKey(cx,cz); var snap = new ChunkSnapshot(cx,cz); var random = new Random(key*31+seed);
        snap.captureMinY=MIN_Y; snap.captureMaxY=319; snap.fullChunkColumns=true; snap.hasBiomeData=true; snap.lightEstimated=false;
        for (int section=MIN_Y>>4;section<=SURFACE>>4;section++) {
            var data=new ChunkSectionData(); data.biomes=new String[64];
            for(int i=0;i<64;i++)data.biomes[i]=i<32?"minecraft:plains":"minecraft:forest";
            data.blockLight=new byte[2048]; data.skyLight=new byte[2048]; if(section>=4)Arrays.fill(data.skyLight,(byte)255); snap.sections.put(section,data);
        }
        for (int y=MIN_Y;y<SURFACE;y++) for (int z=0;z<16;z++) for (int x=0;x<16;x++) {
            int roll=random.nextInt(100); String state=STATES[y<0?(roll<85?0:roll%STATES.length):(roll<70?1:roll%STATES.length)];
            store.stage(key,new BlockRecord(cx*16+x,y,cz*16+z,new String(state),false,null));
        }
        for (int i=0;i<6;i++) store.stage(key,new BlockRecord(cx*16+i,SURFACE,cz*16+3,"minecraft:chest[facing=north,type=single,waterlogged=false]",true,
                "{Items:[],id:\"minecraft:chest\",x:"+(cx*16+i)+",y:"+SURFACE+",z:"+(cz*16+3)+"}"));
        for (int z=0;z<16;z++) for (int x=0;x<16;x++) snap.sample(x,z,SURFACE-1,"minecraft:stone",0xff777777);
        for (int i=0;i<4;i++) {
            var entity=new EntityRecord(); entity.uuid=new UUID(key,i+1).toString(); entity.type="minecraft:cow"; entity.x=cx*16+2+i; entity.y=SURFACE+1; entity.z=cz*16+8;
            entity.fullNbt="{Health:10.0f,Age:0}"; scene.entities.removeIf(e->e.uuid.equals(entity.uuid)); scene.entities.add(entity);
        }
        snap.markDone(); scene.chunkSnapshots.put(cx+","+cz,snap);
        if (!store.commit(key,scene,snap)) throw new AssertionError("commit");
    }

    private static long lap(Map<String,Object> result, String stage, long since) {
        long now = System.nanoTime(); result.put(stage,(now-since)/1_000_000); System.out.println("STAGE "+stage+" "+result.get(stage)+" ms"); return now;
    }
}
