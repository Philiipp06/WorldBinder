package net.worldbinder.export.common;

import net.worldbinder.scene.*;
import net.worldbinder.version.TargetMinecraftVersion;
import java.util.*;

/** Changed states may change emission, opacity or occlusion shapes. Relight their entire chunk and neighbours. */
public final class ExportLightPolicy {
    private ExportLightPolicy() {}
    public static Set<Long> invalidatedChunks(WorldScene scene) {
        Set<Long> result = new HashSet<>();
        if(scene.exportRelightChunks!=null)for(long key:scene.exportRelightChunks){
            int x=(int)key,z=(int)(key>>32);for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)result.add(ProjectData.chunkKey(x+dx,z+dz));
        }
        for(var snapshot:scene.chunkSnapshots.values())if(snapshot.relightRequired){
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)result.add(ProjectData.chunkKey(snapshot.chunkX+dx,snapshot.chunkZ+dz));
        }
        Map<String, String> mapped = new HashMap<>();
        int version = TargetMinecraftVersion.resolve(scene.targetMinecraftVersion).effectiveDataVersion();
        for (var segment : BlockList.segments(scene.blocks)) {
            boolean height = version < 2860 && (scene.originY + segment.minY() < 0 || scene.originY + segment.maxY() > 255), any = height;
            boolean[] changed = new boolean[segment.paletteSize()];
            for (int i = 0; i < changed.length; i++) {
                String state = segment.paletteState(i);
                any |= changed[i] = !Objects.equals(state, mapped.computeIfAbsent(state, raw -> ExportCompatibility.state(scene, raw, version)));
            }
            if (!any) continue;
            long previous = 0; boolean first = true;
            for (int i = 0; i < segment.size(); i++) {
                int y = scene.originY + segment.y(i);
                if (!changed[segment.stateIndex(i)] && !(height && (y < 0 || y > 255))) continue;
                int x = (scene.originX + segment.x(i)) >> 4, z = (scene.originZ + segment.z(i)) >> 4;
                long key = ProjectData.chunkKey(x, z);
                if (!first && key == previous) continue;
                first = false; previous = key;
                // Light can cross a chunk boundary (including diagonals). Do not create uncaptured neighbour chunks.
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) result.add(ProjectData.chunkKey(x + dx, z + dz));
            }
        }
        return result;
    }
}
