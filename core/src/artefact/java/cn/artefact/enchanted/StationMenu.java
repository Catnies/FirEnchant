package cn.artefact.enchanted;

import cn.artefact.enchanted.InventoryPlan.Source;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** Real input slots are kept separate from generated controls, including while settlement is pending. */
final class StationMenu implements InventoryHolder {
    final UUID owner;
    final WorkshopRules rules;
    final WorkshopMenu workshop=new WorkshopMenu();
    final Stations.Site site;
    final Inventory top;
    final Appearance.Layout layout;
    Source gear, book, rune;
    TradeStore.Round round;
    int choice=-1;
    boolean loading;
    boolean locked;
    boolean dirty;
    UUID quote;
    private static final int[] OFFERS={20,22,24};

    StationMenu(UUID owner, Stations.Site site,WorkshopRules rules) {
        this.rules=rules;
        this.owner=owner;
        this.site=site;
        layout=site.table()?ConfigSet.style().table:ConfigSet.style().desk;
        top=Bukkit.createInventory(this,54,Component.text(layout.title()));
        render();
    }
    @Override public Inventory getInventory() { return top; }

    ItemStack input(int logical) {
        return top.getItem(layout.buttons().get(logical).slot());
    }
    void setInput(int logical,ItemStack stack) {
        if (!InputSlots.cells(site.table()).contains(logical)) throw new IllegalArgumentException("输入格无效");
        top.setItem(layout.buttons().get(logical).slot(),stack);
    }
    Source sourceAt(int logical) {
        var item=input(logical);
        return InputSlots.empty(item)?null:new Source(InputSlots.OFFSET+logical,item);
    }
    void icon(int slot,Material material,String name,String... lore) {
        if (!site.table() && InputSlots.DESK.contains(slot)) {
            slot+=9;
            name="↑ "+name;
        } else if (site.table() && slot==4) name="↓ "+name;
        if (InputSlots.cells(site.table()).contains(slot)) throw new IllegalStateException("按钮占用了输入格");
        var button=layout.buttons().get(slot);
        ItemStack item=ItemStack.of(button.icon()==null || locked || loading?material:button.icon());
        String title=locked || loading?name:(name.startsWith("✓ ") && !button.name().contains("{text}")?"✓ ":"")
                +button.name().replace("{text}",name);
        item.editMeta(meta->{
            meta.displayName(Component.text(title,NamedTextColor.GOLD).decoration(TextDecoration.ITALIC,false));
            meta.lore(java.util.Arrays.stream(lore).map(s -> (Component)Component.text(s,NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC,false)).toList());
        });
        top.setItem(button.slot(),item);
    }
    String source(Source s) {
        if (s==gear) {
            var stats=Gear.read(s.stack()).slots();
            return "魔咒 "+stats.used()+" / "+stats.capacity()+" · 可拓展 "+stats.expandable();
        }
        return "已放入 "+s.stack().getAmount()+" 件";
    }

    void render() {
        quote=null;
        var cells=InputSlots.cells(site.table());
        for (int raw=0;raw<top.getSize();raw++) {
            int logical=layout.logical(raw);
            if (!cells.contains(logical)) top.clear(raw);
        }
        var pane=ItemStack.of(Material.GRAY_STAINED_GLASS_PANE);
        pane.editMeta(meta->meta.displayName(Component.text(" ")));
        for (int cell:cells) {
            if (!site.table() && !InputSlots.active(workshop.action,cell)) continue;
            int raw=layout.buttons().get(cell).slot();
            for (int near:new int[]{raw-1,raw+1}) {
                if (near>=0 && near<54 && near/9==raw/9 && layout.logical(near)<0) top.setItem(near,pane);
            }
        }
        icon(49,Material.BARRIER,"取消并关闭",ConfigSet.text("close-help"));
        if (locked) { icon(40,Material.CLOCK,ConfigSet.text("waiting")); return; }
        if (site.table()) {
            if (workshop.action==null) drawMenu(); else workshop.table(this);
        } else {
            workshop.tabs(this);
            if (workshop.action==null) deskMenu(); else workshop.render(this);
        }
    }
    private void drawMenu() {
        icon(4,Material.BOOK,book==null?ConfigSet.text("select-blank"):BookCodec.read(book.stack()).title(),
                book==null?ConfigSet.text("choose-input"):source(book),ConfigSet.text("special-books"),"当前有效书架 "+site.shelves()+" / 15 · 选书必得成书");
        if (loading) { icon(22,Material.CLOCK,ConfigSet.text("loading")); return; }
        if (round==null) return;
        for (int i=0;i<round.offers().size();i++) {
            var offer=round.offers().get(i);
            var b=offer.book();
            var price=offer.price();
            icon(OFFERS[i],i==choice?Material.LIME_DYE:Material.ENCHANTED_BOOK,
                    (i==choice?"已选 · ":"")+b.title(),"铭刻失败率 "+b.risk(),
                    "需要等级 "+price.levels()+" · 书架 "+price.shelves(),
                    "实际扣除 "+price.cost()+" 级和 "+price.cost()+" 青金石","第 "+round.number()+" 轮 · 点击选择");
        }
        if (choice<0) return;
        var offer=round.offers().get(choice);
        var b=offer.book();
        icon(31,Material.PAPER,b.title()+" · 失败率 "+b.risk(),"扣空白书 1 · 青金石 "+offer.price().cost()+
                " · 等级 "+offer.price().cost(),ConfigSet.text("draw-space"),
                round.unclaimed()?ConfigSet.text("draw-overwrite"):ConfigSet.text("draw-last"));
        quote=UUID.randomUUID();
        icon(40,Material.EMERALD,ConfigSet.text("draw-confirm"),"获得 "+b.title()+" · 铭刻失败率 "+b.risk());
    }
    private void deskMenu() {
        icon(1,Material.FEATHER,"✓ 铭刻",ConfigSet.text("desk-instructions"));
        icon(19,Material.IRON_SWORD,gear==null?ConfigSet.text("choose-gear"):Gear.read(gear.stack()).title(),
                gear==null?ConfigSet.text("sample-only"):source(gear));
        var b=book==null?null:BookCodec.read(book.stack()).book();
        icon(21,Material.ENCHANTED_BOOK,b==null?ConfigSet.text("choose-book"):b.title(),
                b==null?ConfigSet.text("get-book"):source(book)+" · 失败率 "+b.risk());
        icon(23,Material.PRISMARINE_SHARD,rune==null?ConfigSet.text("no-rune"):ConfigSet.text("rune-selected"),
                rune==null?ConfigSet.text("failure-dust"):source(rune));
        if (b==null || gear==null) return;
        try {
            var after=Gear.read(InventoryPlan.preview(gear,b)).slots();
            icon(25,Material.ENCHANTED_BOOK,"成功 · "+b.title(),"魔咒 "+after.used()+" / "+after.capacity(),
                    ConfigSet.text("inscribe-success"));
            icon(31,Material.PAPER,"铭刻失败率 "+b.risk(),ConfigSet.text("inscribe-failure"),
                    rune==null?ConfigSet.text("book-loss"):ConfigSet.text("rune-loss"),
                    rune!=null?ConfigSet.text("free"):book.stack().getAmount()==1?ConfigSet.text("reuse-slot"):ConfigSet.text("dust-slot"));
            quote=UUID.randomUUID();
            icon(40,Material.EMERALD,"确认铭刻 · "+b.title(),rune==null?ConfigSet.text("unprotected"):ConfigSet.text("protected"),"失败率 "+b.risk());
        } catch (IllegalArgumentException e) { icon(31,Material.BARRIER,ConfigSet.text("invalid-inscription"),e.getMessage()); }
    }
    void selectTop(int raw) {
        if (!site.table() && workshop.action!=null) workshop.click(this,raw);
        if (site.table() && round!=null && workshop.action==null)
            for (int i=0;i<round.offers().size();i++) if (raw==OFFERS[i]) choice=i;
        render();
    }
}
