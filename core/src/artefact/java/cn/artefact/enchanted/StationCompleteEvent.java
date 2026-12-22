package cn.artefact.enchanted;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class StationCompleteEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID player, operation;
    private final String result;
    StationCompleteEvent(TradeStore.Intent intent) {
        player=intent.player(); operation=intent.id(); result=intent.result().name();
    }
    public UUID player() { return player; }
    public UUID operation() { return operation; }
    public String result() { return result; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
