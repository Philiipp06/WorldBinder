package net.worldbinder.export.common;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.MobCategory;
import net.worldbinder.scene.*;
import java.util.*;

/** Filters only an export view. The complete source and its received auxiliary data stay in the archive. */
public final class ExportFiltering {
    public record Counts(long blocks,long blockEntities,long entities) {}
    private ExportFiltering(){}
    public static boolean excluded(EntityRecord entity,ExportFilterSettings settings){
        return excludedType(entity.type,settings);
    }
    public static boolean excludedType(String type,ExportFilterSettings settings){
        if(settings.entityIds.contains(type))return true;
        if(settings.droppedItems&&type.equals("minecraft:item"))return true;
        if(settings.experienceOrbs&&type.equals("minecraft:experience_orb"))return true;
        if(settings.armorStands&&type.equals("minecraft:armor_stand"))return true;
        var id=Identifier.tryParse(type);
        return settings.hostileMobs&&id!=null&&BuiltInRegistries.ENTITY_TYPE.containsKey(id)&&BuiltInRegistries.ENTITY_TYPE.getValue(id).getCategory()==MobCategory.MONSTER;
    }
    private static boolean[] excluded(BlockList.Segment segment,ExportFilterSettings settings){
        boolean[] result=new boolean[segment.paletteSize()];for(int i=0;i<result.length;i++)result[i]=settings.blockIds.contains(ExportCompatibility.id(segment.paletteState(i)));return result;
    }
    public static Counts count(WorldScene scene,ExportFilterSettings settings){
        long blocks=0,blockEntities=0,entities=0;
        for(var dimension:ProjectDimensions.all(scene)){
            if(!settings.blockIds.isEmpty())for(var segment:BlockList.segments(dimension.blocks)){
                boolean[] excluded=excluded(segment,settings);int[] counts=segment.stateCounts();
                for(int i=0;i<counts.length;i++)if(excluded[i])blocks+=counts[i];
                for(int i=segment.nextBlockEntity(0);i>=0;i=segment.nextBlockEntity(i+1))if(excluded[segment.stateIndex(i)])blockEntities++;
            }
            for(var entity:dimension.entities)if(excluded(entity,settings))entities++;
        }
        return new Counts(blocks,blockEntities,entities);
    }
    public static WorldScene apply(WorldScene source){
        if(source.filtersApplied)return source;
        var copy=ProjectData.metadataCopy(source);copy.filtersApplied=true;
        copy.filterCounts=count(source,source.exportSettings.filters);
        copy.dimensions.clear();
        for(var entry:source.dimensions.entrySet()){
            var dimension=ProjectDimensions.dimensionOnly(entry.getValue());
            dimension.exportSettings=source.exportSettings;dimension.targetMinecraftVersion=source.targetMinecraftVersion;
            copy.dimensions.put(entry.getKey(),apply(dimension));
        }
        copy.chunkSnapshots=new LinkedHashMap<>(source.chunkSnapshots);copy.pendingChunks=new LinkedHashMap<>(source.pendingChunks);
        if(source.exportRelightChunks!=null)copy.exportRelightChunks.addAll(source.exportRelightChunks);
        var settings=copy.exportSettings.filters;
        if(settings.blockIds.isEmpty())copy.blocks=source.blocks;
        else{
            var kept=new BlockList();
            for(var segment:BlockList.segments(source.blocks)){
                boolean[] excluded=excluded(segment,settings);boolean any=false;for(boolean value:excluded)any|=value;
                if(!any){kept.addSegment(segment);continue;}
                for(int i=0;i<segment.size();i++){
                    if(!excluded[segment.stateIndex(i)]){kept.copy(segment,i);continue;}
                    int x=source.originX+segment.x(i),y=source.originY+segment.y(i),z=source.originZ+segment.z(i);
                    copy.exportRelightChunks.add(ProjectData.chunkKey(x>>4,z>>4));copy.containers.remove(ContainerRecord.blockKey(x,y,z));
                }
            }
            copy.blocks=kept;
        }
        for(var entity:source.entities){if(excluded(entity,settings)){copy.containers.remove(ContainerRecord.entityKey(entity.uuid));copy.trades.remove(entity.uuid);}else copy.entities.add(entity);}
        Set<Long> terrain=terrainKeys(copy);int version=net.worldbinder.version.TargetMinecraftVersion.resolve(copy.targetMinecraftVersion).effectiveDataVersion();
        long orphaned=copy.entities.stream().filter(e->!terrain.contains(entityChunk(copy,e))).count();
        if(orphaned>0){
            copy.exportNotices.add(net.worldbinder.validation.Finding.of(version<2724?"worldbinder.export.orphan_legacy":"worldbinder.export.orphan_terrain",orphaned));
            if(version<2724)copy.entities.removeIf(e->{if(terrain.contains(entityChunk(copy,e)))return false;copy.containers.remove(ContainerRecord.entityKey(e.uuid));copy.trades.remove(e.uuid);return true;});
        }
        return copy;
    }
    public static Set<Long> terrainKeys(WorldScene scene){
        Set<Long> keys=new HashSet<>(BlockList.of(scene.blocks).chunkKeys(scene.originX,scene.originZ));
        for(var snapshot:scene.chunkSnapshots.values())if(snapshot.isDone()||snapshot.verifiedEmpty)keys.add(ProjectData.chunkKey(snapshot.chunkX,snapshot.chunkZ));return keys;
    }
    public static long entityChunk(WorldScene scene,EntityRecord e){return ProjectData.chunkKey((scene.originX+(int)Math.floor(e.x))>>4,(scene.originZ+(int)Math.floor(e.z))>>4);}
    public static Set<String> parseIds(WorldScene scene,String text,boolean blocks){
        Set<String> result=new LinkedHashSet<>();
        for(String entry:text.split("[,\\s]+")){
            if(entry.isBlank())continue;var id=Identifier.tryParse(entry);
            boolean known=id!=null&&(blocks?BuiltInRegistries.BLOCK.containsKey(id):BuiltInRegistries.ENTITY_TYPE.containsKey(id));
            if(!known)known=blocks?ProjectDimensions.all(scene).stream().flatMap(s->BlockList.of(s.blocks).stateCounts().keySet().stream()).anyMatch(b->ExportCompatibility.id(b).equals(entry)):ProjectDimensions.all(scene).stream().flatMap(s->s.entities.stream()).anyMatch(e->e.type.equals(entry));
            if(!known||id==null)throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.filters.invalid",entry));
            result.add(id.toString());
        }
        return result;
    }
}
