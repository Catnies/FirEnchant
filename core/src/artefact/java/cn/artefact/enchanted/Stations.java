package cn.artefact.enchanted;

import cn.artefact.enchanted.InventoryPlan.Source;
import cn.artefact.enchanted.TradeStore.Phase;
import cn.artefact.enchanted.MagicBook.Result;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

final class Stations implements Listener {
    record Site(String name, Location anchor, BooleanSupplier available) {
        boolean table() { return "enchanting_table".equals(name); }
        boolean valid(Player p) {
            return p!=null && p.isOnline() && !p.isDead() && p.getGameMode()!=GameMode.SPECTATOR
                    && p.getWorld()==anchor.getWorld() && anchor.isChunkLoaded()
                    && anchor.distanceSquared(p.getLocation())<=36 && available.getAsBoolean();
        }
        int shelves() {
            var center=anchor.getBlock();
            int count=0;
            for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) {
                if (Math.max(Math.abs(x),Math.abs(z))!=2) continue;
                for (int y=0;y<=1;y++) {
                    if (Tag.ENCHANTMENT_POWER_PROVIDER.isTagged(center.getRelative(x,y,z).getType())
                            && Tag.ENCHANTMENT_POWER_TRANSMITTER.isTagged(center.getRelative(x/2,y,z/2).getType())) count++;
                }
            }
            return Math.min(15,count);
        }
    }
    private final ArtefactEnchanted plugin;
    private final TradeStore store;
    private final Map<UUID,StationMenu> sessions=new HashMap<>();
    private final Map<UUID,Site> queued=new HashMap<>();
    private final Set<UUID> busy=new HashSet<>();
    String deskStatus="CE 家具未接入";
    Stations(ArtefactEnchanted plugin,TradeStore store) {
        this.plugin=plugin;
        this.store=store;
        Bukkit.getScheduler().runTaskTimer(plugin,()->{
            for (var menu:List.copyOf(sessions.values())) if (!current(menu)) close(menu);
        },10,10);
    }
    boolean busy(UUID id) { return busy.contains(id); }
    boolean settling() { return !busy.isEmpty(); }
    private void say(UUID id,String message) {
        var p=Bukkit.getPlayer(id);
        if (p!=null) p.sendMessage(Component.text(ConfigSet.text("prefix")+message));
    }
    private boolean allowed(Player p) {
        return plugin.usable() && (p.hasPermission("artefactenchanted.station.use") || p.hasPermission(TestCommand.PERMISSION));
    }
    private boolean current(StationMenu menu) {
        Player p=Bukkit.getPlayer(menu.owner);
        return sessions.get(menu.owner)==menu && menu.site.valid(p) && allowed(p)
                && (!"test_desk".equals(menu.site.name) || p.hasPermission(TestCommand.PERMISSION))
                && p.getOpenInventory().getTopInventory().getHolder()==menu;
    }
    void clear() {
        queued.clear();
        for (var menu:List.copyOf(sessions.values())) close(menu);
    }
    private void close(StationMenu menu) {
        if (sessions.get(menu.owner)!=menu) return;
        Player p=Bukkit.getPlayer(menu.owner);
        if (p!=null && p.getOpenInventory().getTopInventory().getHolder()==menu) p.closeInventory();
        if (p!=null && sessions.remove(menu.owner,menu)) InputSlots.release(menu,p);
    }
    private void leave(Player p) {
        queued.remove(p.getUniqueId());
        var menu=sessions.get(p.getUniqueId());
        if (menu!=null) close(menu);
    }
    void testDesk(Player p) { request(p,new Site("test_desk",p.getLocation(),()->true)); }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void onUse(PlayerInteractEvent e) {
        if (!plugin.managed() || e.getAction()!=Action.RIGHT_CLICK_BLOCK || e.getClickedBlock()==null
                || e.getClickedBlock().getType()!=Material.ENCHANTING_TABLE) return;
        boolean denied=e.useInteractedBlock()==Event.Result.DENY;
        e.setCancelled(true);
        if (denied || e.getHand()!=EquipmentSlot.HAND) return;
        var block=e.getClickedBlock();
        request(e.getPlayer(),new Site("enchanting_table",block.getLocation().add(0.5,0.5,0.5),
                ()->block.getType()==Material.ENCHANTING_TABLE));
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void vanilla(InventoryOpenEvent e) {
        if (plugin.managed() && e.getInventory().getType()==InventoryType.ENCHANTING) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void broken(BlockBreakEvent e) {
        if (e.getBlock().getType()!=Material.ENCHANTING_TABLE) return;
        queued.values().removeIf(s->s.table() && s.anchor.getBlock().equals(e.getBlock()));
        for (var m:List.copyOf(sessions.values())) if (m.site.table() && m.site.anchor.getBlock().equals(e.getBlock())) close(m);
    }
    void request(Player p,Site site) {
        UUID id=p.getUniqueId();
        if (!allowed(p)) { say(id,ConfigSet.text("not-ready")); return; }
        if (busy(id) || sessions.containsKey(id) || queued.putIfAbsent(id,site)!=null) return;
        later(()->{
            if (!queued.remove(id,site)) return;
            Player viewer=Bukkit.getPlayer(id);
            if (!site.valid(viewer) || !allowed(viewer) || busy(id) || !viewer.getItemOnCursor().isEmpty()) return;
            if (viewer.getOpenInventory().getType()!=InventoryType.CRAFTING &&
                    viewer.getOpenInventory().getType()!=InventoryType.CREATIVE) return;
            var menu=new StationMenu(id,site,plugin.rules());
            sessions.put(id,menu);
            if (viewer.openInventory(menu.top)==null || !current(menu)) { close(menu); return; }
        });
    }
    private void later(Runnable task) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin,task);
    }
    @EventHandler public void quit(PlayerQuitEvent e) { leave(e.getPlayer()); }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void death(PlayerDeathEvent e) {
        var player=e.getEntity();
        var m=sessions.get(player.getUniqueId());
        if (m!=null && !e.getKeepInventory()) {
            for (int cell:InputSlots.cells(m.site.table())) {
                var item=m.input(cell);
                if (!InputSlots.empty(item)) {
                    e.getDrops().add(item.clone());
                    m.setInput(cell,null);
                }
            }
        }
        leave(player);
    }
    @EventHandler public void world(PlayerChangedWorldEvent e) { leave(e.getPlayer()); }
    @EventHandler public void closed(InventoryCloseEvent e) {
        if (e.getInventory().getHolder(false) instanceof StationMenu m && e.getPlayer() instanceof Player p
                && p.getUniqueId().equals(m.owner) && sessions.remove(m.owner,m))
            InputSlots.release(m,p);
    }

    // Bukkit completes ordinary cursor transfers after the event. Invalidate the quote immediately.
    private void changed(StationMenu m) {
        m.quote=null;
        if (m.dirty) return;
        m.dirty=true;
        later(()->{
            m.dirty=false;
            if (!current(m)) return;
            try {
                if (!m.site.table()) { m.workshop.sync(m); m.render(); return; }
                var src=m.sourceAt(13);
                if (src==null) { m.workshop.switchTo(m,null); m.render(); }
                else load(m,src);
            } catch (RuntimeException ex) { report(m.owner,null,ex); close(m); }
        });
    }
    private boolean editable(StationMenu m,org.bukkit.entity.HumanEntity p) {
        return m.owner.equals(p.getUniqueId()) && !m.locked && !m.loading && !busy(m.owner) && current(m);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void drag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof StationMenu m)) return;
        if (!editable(m,e.getWhoClicked())) { e.setCancelled(true); return; }
        boolean touches=false;
        try {
            for (int raw:e.getRawSlots()) if (raw<54) {
                int slot=m.layout.logical(raw);
                var next=e.getNewItems().get(raw);
                if (InputSlots.empty(next) || !InputSlots.fits(m,slot,next)) { e.setCancelled(true); return; }
                touches=true;
            }
            if (touches) changed(m);
        } catch (RuntimeException ex) { e.setCancelled(true); report(m.owner,null,ex); }
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drop(PlayerDropItemEvent e) {
        if (sessions.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void swap(PlayerSwapHandItemsEvent e) {
        if (sessions.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    static boolean ordinary(InventoryAction action) {
        return switch(action) {
            case PICKUP_ALL,PICKUP_HALF,PICKUP_ONE,PICKUP_SOME,PLACE_ALL,PLACE_ONE,PLACE_SOME,
                    SWAP_WITH_CURSOR,NOTHING -> true;
            default -> false;
        };
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void clicked(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof StationMenu m)) return;
        if (!(e.getWhoClicked() instanceof Player p) || !editable(m,p)) { e.setCancelled(true); return; }
        boolean upper=e.getRawSlot()>=0 && e.getRawSlot()<54;
        boolean lower=e.getRawSlot()>=54 && e.getClickedInventory()!=null && e.getSlot()>=0 && e.getSlot()<36;
        int slot=upper?m.layout.logical(e.getRawSlot()):-1;
        boolean input=upper && InputSlots.cells(m.site.table()).contains(slot);
        try {
            if (e.getClick()==ClickType.SHIFT_LEFT || e.getClick()==ClickType.SHIFT_RIGHT) {
                e.setCancelled(true);
                if (!InputSlots.empty(e.getCursor())) return;
                if (input) InputSlots.returnCell(m,p,slot,false);
                else if (lower) InputSlots.quickInsert(m,p,e.getSlot());
                else return;
                changed(m);
                return;
            }
            if ((e.getClick()==ClickType.LEFT || e.getClick()==ClickType.RIGHT) && ordinary(e.getAction())) {
                if (lower) return;
                if (input) {
                    if (!InputSlots.fits(m,slot,e.getCursor())) throw new IllegalArgumentException(ConfigSet.text("wrong-item"));
                    changed(m);
                    return;
                }
            }
            e.setCancelled(true);
            if (!upper || e.getClick()!=ClickType.LEFT || !InputSlots.empty(e.getCursor()) || m.dirty || slot<0) return;
            if (slot==49) { m.locked=true; later(()->close(m)); return; }
            if (slot==40 && m.quote!=null) {
                m.locked=true;
                busy.add(m.owner);
                later(()->confirm(m));
            } else if (!m.site.table() && slot>=1 && slot<=6) {
                changed(m);
                InputSlots.switchPage(m,p,WorkshopMenu.ACTIONS[slot-1]);
            } else if (m.workshop.action==Result.REBIRTH && slot>=19 && slot<=25 && slot%2==1)
                loadRound(m,MagicBook.Category.values()[(slot-19)/2]);
            else if (m.workshop.action!=Result.REVERSE) m.selectTop(slot);
        } catch (RuntimeException ex) { e.setCancelled(true); report(m.owner,null,ex); }
    }

    private void load(StationMenu m,Source src) {
        var item=BookCodec.read(src.stack());
        switch (item.type()) {
            case BLANK -> {
                m.workshop.switchTo(m,null); m.book=src; loadRound(m,item.category());
            }
            case REBIRTH -> {
                m.workshop.switchTo(m,Result.REBIRTH); m.book=src; m.render();
            }
            case REVERSE -> {
                m.workshop.switchTo(m,Result.REVERSE); m.book=src; m.loading=true; m.render();
                store.last(m.owner).whenComplete((last,error)->later(()->{
                    if (!current(m)) return;
                    m.loading=false;
                    if (error!=null) { report(m.owner,null,error); close(m); return; }
                    try { ConfigSet.gear().checkBook(last.book()); }
                    catch (IllegalArgumentException e) { say(m.owner,e.getMessage()); close(m); return; }
                    m.workshop.last=last; m.render();
                }));
            }
            default -> throw new IllegalArgumentException(ConfigSet.text("table-input"));
        }
    }
    private void loadRound(StationMenu m, MagicBook.Category category) {
        m.loading=true;
        m.choice=-1; m.round=null; m.render();
        store.load(m.owner,category,plugin.books()).whenComplete((round,error)->later(()->{
            if (!current(m)) return;
            m.loading=false;
            if (error!=null) { report(m.owner,null,error); close(m); return; }
            if (round.refreshed()) say(m.owner,ConfigSet.text("refreshed"));
            m.round=round;
            m.render();
        }));
    }

    private void confirm(StationMenu m) {
        try {
            if (!current(m)) throw new IllegalArgumentException("工位已关闭");
            Player p=Bukkit.getPlayer(m.owner);
            Result action=m.workshop.action;
            var preview=action!=null?InventoryPlan.prepareWorkshop(p,m,false):m.site.table()
                    ?InventoryPlan.draw(p,m,m.book,m.round.offers().get(m.choice),m.site.shelves())
                    :InventoryPlan.inscribe(p,m,m.gear,m.book,m.rune);
            Money wallet=preview.money>0?Money.active():null;
            if (preview.money>0) {
                if (wallet==null) throw new IllegalArgumentException("XConomy 服务不可用，祛魔暂停");
                wallet.check(p,preview.money);
            }
            String detail=preview.book==null?action.name():preview.book.encode();
            if (!new StationCheckEvent(p,m.quote,m.site.name,detail).callEvent() || !current(m))
                throw new IllegalArgumentException("操作已取消");
            preview.check(p);
            var plan=action==Result.UPGRADE || action==Result.EXTRACT ? InventoryPlan.prepareWorkshop(p,m,true):preview;
            int roll=m.site.table() || action!=null ? -1 : ThreadLocalRandom.current().nextInt(10000);
            Result outcome=action!=null?action:m.site.table()?Result.DRAW:plan.book.resolve(roll,plan.protection);
            var op=new TradeStore.Intent(m.quote,m.owner,plan.book,m.round,m.choice,outcome,roll,plan.summary(outcome),
                    action==Result.REVERSE?m.workshop.last.operation():null,plan.money);
            m.render();
            store.reserve(op).whenComplete((ignored,error)->later(()->{
                if (error!=null) {
                    busy.remove(m.owner); close(m); report(m.owner,op.id(),error);
                } else if (op.amount()>0) charge(m,op,plan,wallet);
                else deliver(m,op,plan);
            }));
        } catch (RuntimeException e) {
            busy.remove(m.owner);
            report(m.owner,m.quote,e);
            if (current(m)) { m.locked=false; m.render(); }
        }
    }

    private void halt(StationMenu m,TradeStore.Intent op,Throwable error) {
        busy.remove(m.owner);
        close(m);
        uncertain(op,error);
    }

    // Each external call has a committed intent. Never retry unknown withdrawals or refunds.
    private void stage(StationMenu m,TradeStore.Intent op,Phase before,Phase after,Runnable next) {
        store.phase(op,before,after).whenComplete((ignored,error)->later(()->{
            if (error!=null) { halt(m,op,error); return; }
            try { next.run(); }
            catch (RuntimeException e) { halt(m,op,e); }
        }));
    }
    private void charge(StationMenu m,TradeStore.Intent op,InventoryPlan plan,Money wallet) {
        var p=Bukkit.getPlayer(m.owner);
        try {
            if (!current(m)) throw new IllegalArgumentException("工位关闭，未扣费");
            plan.check(p);
            wallet.check(p,op.amount());
            if (!current(m)) throw new IllegalArgumentException("工位已失效");
        } catch (RuntimeException ex) {
            report(m.owner,op.id(),ex);
            stage(m,op,Phase.INTENT,Phase.DECLINED,()->finish(m,op,false));
            return;
        }
        var decision=wallet.send(p,op.amount(),false);
        switch (decision) {
            case REJECTED -> {
                say(m.owner,ConfigSet.text("payment-refused"));
                stage(m,op,Phase.INTENT,Phase.DECLINED,()->finish(m,op,false));
            }
            case UNKNOWN -> stage(m,op,Phase.INTENT,Phase.UNKNOWN,()->halt(m,op,new IllegalStateException("扣款结果不明")));
            case SUCCESS -> stage(m,op,Phase.INTENT,Phase.PAID,()->{
                boolean writing=false;
                try {
                    if (!current(m)) throw new IllegalArgumentException("交付前工位关闭");
                    plan.check(p);
                    writing=true;
                    plan.apply(p,op.result());
                } catch (RuntimeException ex) {
                    if (writing && !plan.restoreExtraction(p)) { halt(m,op,ex); return; }
                    report(m.owner,op.id(),ex);
                    refund(m,op,wallet);
                    return;
                }
                finish(m,op,true);
            });
        }
    }
    private void refund(StationMenu m,TradeStore.Intent op,Money wallet) {
        stage(m,op,Phase.PAID,Phase.REFUNDING,()->{
            var response=wallet.send(Bukkit.getOfflinePlayer(m.owner),op.amount(),true);
            var status=switch(response) {
                case SUCCESS -> Phase.REFUNDED;
                case REJECTED -> Phase.REFUND_FAILED;
                case UNKNOWN -> Phase.UNKNOWN;
            };
            stage(m,op,Phase.REFUNDING,status,()->{
                if (status==Phase.REFUNDED) {
                    say(m.owner,"已原额退还 "+op.amount()+" · 操作号 "+op.id());
                    finish(m,op,false);
                } else halt(m,op,new IllegalStateException("退款未确认 "+status));
            });
        });
    }

    private void deliver(StationMenu m,TradeStore.Intent op,InventoryPlan plan) {
        Player p=Bukkit.getPlayer(m.owner);
        boolean applied=false;
        try {
            if (current(m)) {
                if (op.result()==Result.DRAW) m.round.offers().get(m.choice).price().check(p.getLevel(),m.site.shelves());
                plan.check(p);
                applied=true;
                plan.apply(p,op.result());
            }
        } catch (RuntimeException ex) {
            if (applied) {
                busy.remove(m.owner);
                close(m);
                uncertain(op,ex);
                return;
            }
            report(m.owner,op.id(),ex);
        }
        finish(m,op,applied);
    }
    private void finish(StationMenu m,TradeStore.Intent op,boolean delivered) {
        store.finish(op,delivered,plugin.books()).whenComplete((ignored,error)->later(()->{
            busy.remove(m.owner);
            if (error!=null) { close(m); uncertain(op,error); return; }
            if (delivered && current(m)) {
                m.workshop.switchTo(m,m.site.table()?null:m.workshop.action);
                m.locked=false;
                m.render();
            } else close(m);
            if (delivered) {
                say(m.owner,op.result().label()+(op.book()==null?"":" · "+op.book().title()));
                plugin.getLogger().info("完成 "+op.result()+" "+op.id());
                new StationCompleteEvent(op).callEvent();
            } else say(m.owner,ConfigSet.text("cancelled"));
        }));
    }
    private void uncertain(TradeStore.Intent op,Throwable ex) {
        plugin.getLogger().log(Level.SEVERE,"交易待核账 "+op.id(),ex);
        say(op.player(),"请勿重试，联系管理员核账 "+op.id());
    }
    private void report(UUID id,UUID quote,Throwable e) {
        while (e instanceof java.util.concurrent.CompletionException && e.getCause()!=null) e=e.getCause();
        if (e instanceof IllegalArgumentException) say(id,e.getMessage());
        else {
            plugin.getLogger().log(Level.SEVERE,"操作异常 "+quote,e);
            say(id,ConfigSet.text("station-error"));
        }
    }
}
