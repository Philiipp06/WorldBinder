package net.worldbinder.scene;

/** Trades of one villager or wandering trader, exactly as the server sent them when the trade menu was opened. */
public final class TradeRecord {
    public String type;
    /** {@code {Recipes:[…]}} in the running game's format, without the personal discount of the recording player. */
    public String offers;
    public int level;
    public int xp;
    public long observedAt;
}
