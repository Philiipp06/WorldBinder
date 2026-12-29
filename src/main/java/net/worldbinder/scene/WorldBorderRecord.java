package net.worldbinder.scene;

/** World border of one dimension. Times are game ticks, as in Minecraft 26.x. */
public final class WorldBorderRecord {
    public double centerX;
    public double centerZ;
    public double size = 59999968.0D;
    /** Size the border is moving to; equal to {@link #size} for a resting border. */
    public double lerpTarget = 59999968.0D;
    public long lerpTime;
    public double safeZone = 5.0D;
    public double damagePerBlock = 0.2D;
    public int warningBlocks = 5;
    public int warningTime = 300;

    public boolean valid() {
        return Double.isFinite(centerX) && Double.isFinite(centerZ) && Double.isFinite(size) && size >= 1 && Double.isFinite(lerpTarget)
                && lerpTarget >= 1 && lerpTime >= 0 && Double.isFinite(safeZone) && Double.isFinite(damagePerBlock);
    }
}
