package net.worldbinder.export;

import net.minecraft.nbt.*;
import net.worldbinder.export.common.*;
import net.worldbinder.scene.*;
import net.worldbinder.selection.*;
import net.worldbinder.util.Lang;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Sponge Schematic v3: gzip NBT, root Schematic, X/Z/Y varints and relative block/entity positions. */
public final class SpongeSchematicExporter {
    public static final int MAX_BLOCKS=16_777_216;
    private SpongeSchematicExporter(){}
    public record Result(Path file,long blocks,int blockEntities,int entities,List<String> warnings){}
    public static Result write(WorldScene original,CaptureBounds bounds,Path target)throws IOException{
        var content=SchematicContent.collect(original,bounds,target,65535);var scene=content.scene;int version=content.dataVersion;
        int[] grid=new int[content.states.length];Map<String,Integer> palette=new LinkedHashMap<>();palette.put("minecraft:air",0);
        for(int i=0;i<grid.length;i++)if(content.states[i]!=null)grid[i]=palette.computeIfAbsent(content.states[i],k->palette.size());
        ListTag blockEntities=new ListTag(),entities=new ListTag();List<String> warnings=new ArrayList<>();
        for(var blockEntity:content.blockEntities.values()){var entry=new CompoundTag();entry.putString("Id",blockEntity.id());entry.putIntArray("Pos",new int[]{blockEntity.x(),blockEntity.y(),blockEntity.z()});entry.put("Data",blockEntity.data().copy());blockEntities.add(entry);}
        for(var entity:content.entities){var data=entity.copy();var entry=new CompoundTag();entry.putString("Id",data.getString("id").orElseThrow());data.remove("id");entry.put("Pos",data.get("Pos"));data.remove("Pos");entry.put("Data",data);entities.add(entry);}
        CompoundTag schematic=new CompoundTag();schematic.putInt("Version",3);schematic.putInt("DataVersion",version);
        schematic.putShort("Width",(short)bounds.width());schematic.putShort("Height",(short)bounds.height());schematic.putShort("Length",(short)bounds.length());schematic.putIntArray("Offset",new int[]{0,0,0});
        CompoundTag metadata=new CompoundTag();metadata.putString("Name",scene.name);metadata.putString("Author","WorldBinder");metadata.putLong("Date",System.currentTimeMillis());metadata.putString("WorldBinderProjectId",original.projectId);metadata.putIntArray("WorldBinderSourceMin",new int[]{bounds.minX(),bounds.minY(),bounds.minZ()});schematic.put("Metadata",metadata);
        CompoundTag blocks=new CompoundTag(),states=new CompoundTag();palette.forEach(states::putInt);blocks.put("Palette",states);blocks.putByteArray("Data",varints(grid));blocks.put("BlockEntities",blockEntities);schematic.put("Blocks",blocks);schematic.put("Entities",entities);
        // Biomes are optional. Emit them only when every source sample was actually received.
        int[] biomes=new int[grid.length];Map<String,Integer> biomePalette=new LinkedHashMap<>();boolean complete=true;
        outer:for(int y=0;y<bounds.height();y++)for(int z=0;z<bounds.length();z++)for(int x=0;x<bounds.width();x++){
            int ax=bounds.minX()+x,ay=bounds.minY()+y,az=bounds.minZ()+z;var chunk=scene.chunkSnapshots.get((ax>>4)+","+(az>>4));var section=chunk==null?null:chunk.sections.get(ay>>4);
            if(section==null||!section.hasBiomes()){complete=false;break outer;}
            String biome=ExportCompatibility.biome(section.biomeAt(ax&15,ay&15,az&15),version);
            biomes[content.index(x,y,z)]=biomePalette.computeIfAbsent(biome,k->biomePalette.size());
        }
        if(complete){var data=new CompoundTag();var statesTag=new CompoundTag();biomePalette.forEach(statesTag::putInt);data.put("Palette",statesTag);data.putByteArray("Data",varints(biomes));schematic.put("Biomes",data);}else warnings.add(Lang.string("worldbinder.schematic.biomes_missing"));
        warnings.add(Lang.string("worldbinder.schematic.extra_data"));warnings.addAll(content.warnings);
        metadata.putLong("WorldBinderUnknownContainers",content.unknownContainers);
        var root=new CompoundTag();root.put("Schematic",schematic);
        String report=Lang.string("worldbinder.schematic.report",bounds.width(),bounds.height(),bounds.length(),blockEntities.size(),entities.size())+"\n\n"+String.join("\n",warnings)+"\n"+ExportLegalNotice.text();
        SchematicContent.writeAtomically(root,target,report);
        return new Result(target,bounds.volume(),blockEntities.size(),entities.size(),warnings);
    }
    private static byte[] varints(int[] values){var output=new ByteArrayOutputStream(values.length);for(int value:values){do{int bits=value&127;value>>>=7;output.write(bits|(value==0?0:128));}while(value!=0);}return output.toByteArray();}
}
