package cn.artefact.enchanted;

import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Synchronous veto before rolling or charging. Never exposes a mutable item or the roll. */
public final class StationCheckEvent extends PlayerEvent implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID operation;
    private final String station;
    private final String book;
    private boolean cancelled;
    StationCheckEvent(Player player, UUID operation, String station, String book) {
        super(player);
        this.operation=operation; this.station=station; this.book=book;
    }
    public UUID operation() { return operation; }
    public String station() { return station; }
    public String book() { return book; }
    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean value) { cancelled=value; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
