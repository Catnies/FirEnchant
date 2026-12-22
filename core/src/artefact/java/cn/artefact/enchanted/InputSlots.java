package cn.artefact.enchanted;

import cn.artefact.enchanted.BookCodec.Type;
import cn.artefact.enchanted.MagicBook.Result;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Only these physical cells ever hold player items. UI rendering cannot write them. */
final class InputSlots {
    static final int OFFSET=36;
    static final List<Integer> DESK=List.of(19,21,23), TABLE=List.of(13);
    static List<Integer> cells(boolean table) { return table?TABLE:DESK; }

    // A null type denotes validated equipment. Null action is the inscription or draw page.
    static boolean accepts(boolean table,Result action,int slot,Type type) {
        if (table) return slot==13 && (type==Type.BLANK || type==Type.REVERSE || type==Type.REBIRTH);
        if (!DESK.contains(slot)) return false;
        if (action==Result.MERGE) return type==Type.WRITTEN;
        if (slot==19) return type==null && action!=Result.REDUCE;
        if (slot==21) return type==Type.WRITTEN && (action==null || action==Result.REDUCE);
        if (action==null) return type==Type.RUNE;
        return switch(action) {
            case REDUCE -> type==Type.DUST;
            case UPGRADE -> type==Type.UPGRADE;
            case EXPAND -> type==Type.EXPAND;
            default -> false;
        };
    }
    static boolean active(Result action,int slot) {
        if (accepts(false,action,slot,null)) return true;
        for (Type t:Type.values()) if (accepts(false,action,slot,t)) return true;
        return false;
    }
    static boolean empty(ItemStack item) { return item==null || item.isEmpty(); }
    static Type identify(ItemStack item) {
        if (BookCodec.marked(item.getPersistentDataContainer())) return BookCodec.read(item).type();
        Gear.read(item);
        return null;
    }
    static boolean fits(StationMenu m,int slot,ItemStack item) {
        return cells(m.site.table()).contains(slot) && (empty(item) ||
                accepts(m.site.table(),m.workshop.action,slot,identify(item)));
    }
    static int mergeQuantity(int selected,int count) {
        return Math.min(Math.max(0,3-selected),count);
    }
    static int transfer(int source,int current,int capacity) {
        return Math.max(0,Math.min(source,capacity-current));
    }
    static void quickInsert(StationMenu m,Player player,int from) {
        var inv=player.getInventory();
        if (from<0 || from>=36) return;
        var item=inv.getItem(from);
        if (empty(item)) return;
        Type type=identify(item);
        for (int cell:cells(m.site.table())) {
            if (!accepts(m.site.table(),m.workshop.action,cell,type)) continue;
            var existing=m.input(cell);
            if (!empty(existing) && !item.isSimilar(existing)) continue;
            int n=empty(existing)?0:existing.getAmount();
            int move=transfer(item.getAmount(),n,item.getMaxStackSize());
            if (move==0) continue;
            var put=item.asQuantity(n+move);
            var left=move==item.getAmount()?null:item.asQuantity(item.getAmount()-move);
            inv.setItem(from,left);
            m.setInput(cell,put);
            return;
        }
        throw new IllegalArgumentException(ConfigSet.text("wrong-item"));
    }
    static void returnCell(StationMenu m,Player p,int cell,boolean forced) {
        var item=m.input(cell);
        if (empty(item)) return;
        var detached=item.clone();
        m.setInput(cell,null);
        var remainder=p.getInventory().addItem(detached);
        for (var left:remainder.values()) {
            if (!forced) { m.setInput(cell,left); return; }
            p.getWorld().dropItem(p.getLocation(),left,drop->drop.setOwner(p.getUniqueId()));
            p.sendMessage(net.kyori.adventure.text.Component.text("背包已满，工位物品已退到脚下"));
        }
    }
    static void release(StationMenu m,Player p) {
        for (int cell:cells(m.site.table())) returnCell(m,p,cell,true);
    }
    static void switchPage(StationMenu m,Player p,Result next) {
        if (m.workshop.action==next) return;
        for (int cell:DESK) {
            var item=m.input(cell);
            if (!empty(item) && !accepts(false,next,cell,identify(item))) {
                returnCell(m,p,cell,false);
                if (!empty(m.input(cell))) throw new IllegalArgumentException("请先取回不适用的材料，背包已满");
            }
        }
        m.workshop.switchTo(m,next);
    }
    private InputSlots() {}
}
