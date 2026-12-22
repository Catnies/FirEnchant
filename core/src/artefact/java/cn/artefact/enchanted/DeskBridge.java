package cn.artefact.enchanted;

import java.lang.reflect.Method;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/** Keep CraftEngine entirely optional. Bind only the server's actual event class. */
final class DeskBridge implements Listener {
    static final String ID="furniture_selection:witch_desk";
    private final Method hand, player, furniture, id, valid, location;
    private final Plugin ce;
    private final Class<? extends Event> type;

    DeskBridge(Plugin ce,ClassLoader loader) throws ReflectiveOperationException {
        this.ce=ce;
        type=Class.forName("net.momirealms.craftengine.bukkit.api.event.FurnitureInteractEvent",false,loader)
                .asSubclass(Event.class);
        type.asSubclass(Cancellable.class);
        player=type.getMethod("player");
        hand=type.getMethod("hand");
        furniture=type.getMethod("furniture");
        Class<?> f=furniture.getReturnType();
        id=f.getMethod("id");
        valid=f.getMethod("isValid");
        location=f.getMethod("location");
    }
    static void bind(ArtefactEnchanted plugin,Stations stations) {
        var pm=plugin.getServer().getPluginManager();
        var ce=pm.getPlugin("CraftEngine");
        if (ce==null) return;
        try {
            var bridge=new DeskBridge(ce,ce.getClass().getClassLoader());
            pm.registerEvent(bridge.type,bridge,EventPriority.HIGHEST,(listener,event)-> {
                if (bridge.type.isInstance(event) && plugin.managed()) {
                    try { bridge.interact(stations,event); }
                    catch (ReflectiveOperationException e) { throw new org.bukkit.event.EventException(e); }
                }
            },plugin,true);
            stations.deskStatus="已监听 "+ID+"，需实际家具";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            plugin.getLogger().log(java.util.logging.Level.WARNING,"CE 家具接口不可用，保留测试命令",e);
        }
    }
    private void interact(Stations stations,Event event) throws ReflectiveOperationException {
        var p=(Player)player.invoke(event);
        Object desk=furniture.invoke(event);
        if (p.isSneaking() || !ID.equals(id.invoke(desk).toString()) ||
                !"MAIN_HAND".equals(((Enum<?>)hand.invoke(event)).name())) return;
        ((Cancellable)event).setCancelled(true);
        Location pos=((Location)location.invoke(desk)).clone();
        stations.request(p,new Stations.Site("witch_desk",pos,()-> {
            try {
                return ce.isEnabled() && (boolean)valid.invoke(desk) && ID.equals(id.invoke(desk).toString())
                        && pos.equals(location.invoke(desk));
            } catch (ReflectiveOperationException e) { return false; }
        }));
    }
}
