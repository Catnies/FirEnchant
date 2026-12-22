package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import cn.artefact.enchanted.MagicBook.Result;
import cn.artefact.enchanted.InventoryPlan.Source;
import cn.artefact.enchanted.BookCodec.Type;
import java.util.*;
import org.bukkit.Material;

final class WorkshopMenu {
    Result action;
    final List<Source> copies=new ArrayList<>();
    private final Set<String> selected=new TreeSet<>();
    TradeStore.Last last;
    static final Result[] ACTIONS={null,Result.REDUCE,Result.MERGE,Result.EXTRACT,Result.UPGRADE,Result.EXPAND};
    private static final String[] LABELS={"铭刻","降险","合书","祛魔","升级","拓展"};
    private static final Material[] ICONS={Material.FEATHER,Material.PRISMARINE_CRYSTALS,Material.BOOK,
            Material.GRINDSTONE,Material.AMETHYST_SHARD,Material.ECHO_SHARD};

    void switchTo(StationMenu m,Result mode) {
        m.gear=m.book=m.rune=null;
        m.choice=-1; m.round=null; m.quote=null;
        action=mode; last=null; copies.clear(); selected.clear();
    }
    void tabs(StationMenu m) {
        for (int i=0;i<6;i++)
            m.icon(i+1,ICONS[i],(action==ACTIONS[i]?"✓ ":"")+LABELS[i],ConfigSet.text("switch-tab"));
    }
    void sync(StationMenu m) {
        var previous=m.gear;
        m.gear=m.book=m.rune=null;
        copies.clear();
        if (action==Result.MERGE) {
            for (int slot:List.of(19,21,23)) {
                var stack=m.sourceAt(slot);
                if (stack!=null) {
                    int take=InputSlots.mergeQuantity(copies.size(),stack.stack().getAmount());
                    for (int i=0;i<take;i++) copies.add(stack);
                }
            }
        } else {
            m.gear=m.sourceAt(19);
            m.book=m.sourceAt(21);
            m.rune=m.sourceAt(23);
        }
        if (!Objects.equals(previous,m.gear)) selected.clear();
    }
    Map<Integer,Integer> counts() {
        var amounts=new HashMap<Integer,Integer>();
        for (var s:copies) amounts.put(s.slot(),s.stack().getAmount());
        return WorkshopRules.countInputs(copies.stream().map(Source::slot).toList(),amounts);
    }
    MagicBook product(StationMenu m) {
        return switch(action) {
            case REDUCE -> {
                if (m.book==null || m.rune==null) throw new IllegalArgumentException(ConfigSet.text("reduce-input"));
                yield m.rules.reduce(BookCodec.read(m.book.stack()).book(),m.rune.stack().getAmount());
            }
            case MERGE -> WorkshopRules.merge(copies.stream().map(s->BookCodec.read(s.stack()).book()).toList());
            case REVERSE -> {
                if (last==null) throw new IllegalArgumentException(ConfigSet.text("no-record"));
                ConfigSet.gear().checkBook(last.book());
                yield last.book();
            }
            default -> null;
        };
    }
    private Map<String,Integer> levels(StationMenu m) { return new TreeMap<>(SampleItems.levels(m.gear.stack())); }
    private Category category(StationMenu m) { return Category.of(Gear.read(m.gear.stack()).kind()); }
    WorkshopRules.Removal fee(StationMenu m) {
        return m.rules.removal(category(m),levels(m),selected);
    }
    List<SlotPolicy.Change> options(StationMenu m) {
        if (action==Result.EXPAND) {
            var plus=new SlotPolicy.Change(SlotPolicy.Operation.EXPAND,"",0);
            Gear.prepare(m.gear.stack(),plus);
            return List.of(plus);
        }
        var identity=Gear.read(m.gear.stack());
        return WorkshopRules.upgrades(identity.policy(),identity.slots(),levels(m));
    }
    void click(StationMenu m,int slot) {
        if (action==Result.EXTRACT && m.gear!=null) {
            var cat=category(m);
            if (slot==16) selected.clear();
            int index=9;
            for (var e:levels(m).entrySet()) {
                int pos=index++;
                if (!WorkshopRules.removable(cat,e.getKey(),e.getValue())) continue;
                if (slot==16) selected.add(e.getKey());
                if (slot==pos && pos<16 && !selected.add(e.getKey())) selected.remove(e.getKey());
            }
            if (slot==17) selected.clear();
        }
    }
    private void confirm(StationMenu m,String title,String... text) {
        m.quote=UUID.randomUUID();
        m.icon(40,Material.EMERALD,"确认"+title,text);
    }
    void table(StationMenu m) {
        m.icon(4,Material.BOOK,m.book==null?ConfigSet.text("select-blank"):BookCodec.read(m.book.stack()).title(),ConfigSet.text("choose-input"));
        if (m.loading) { m.icon(22,Material.CLOCK,ConfigSet.text("loading-record")); return; }
        if (action==Result.REVERSE) {
            var b=last.book();
            m.icon(22,Material.ENCHANTED_BOOK,b.title(),"抽出时失败率 "+b.risk()+" · 已用尘 "+b.dustUsed(),
                    ConfigSet.text("reverse-help"));
            confirm(m,"反转",ConfigSet.text("reverse-cost"));
        } else {
            int i=0;
            for (var cat:Category.values()) {
                boolean chosen=m.round!=null && m.round.category()==cat;
                m.icon(19+2*i++,chosen?Material.LIME_DYE:Material.BOOK,cat.label(),ConfigSet.text("choose-refresh"));
            }
            if (m.round==null) return;
            if (m.round.refreshed()) {
                m.icon(31,Material.PAPER,ConfigSet.text("expired"),ConfigSet.text("expired-help"));
                return;
            }
            m.icon(31,Material.PAPER,"刷新 "+m.round.category().label()+" · 当前第 "+m.round.number()+" 轮",
                    m.round.offers().stream().map(o->o.book().title()+" "+o.book().risk()).toArray(String[]::new));
            confirm(m,"重生",ConfigSet.text("refresh-cost"),ConfigSet.text("refresh-help"));
        }
    }
    private static void material(StationMenu m,int pos,Source s,String empty) {
        m.icon(pos,s==null?Material.GRAY_STAINED_GLASS_PANE:s.stack().getType(),
                s==null?empty:BookCodec.read(s.stack()).title(),ConfigSet.text("choose-input"));
    }
    void render(StationMenu m) {
        try {
            if (action==Result.MERGE || action==Result.REDUCE) {
                if (action==Result.MERGE) {
                    counts();
                    for(int i=0;i<3;i++) material(m,19+i*2,null,"放入成书 · "+Math.min(3,copies.size())+"/3");
                    m.icon(31,Material.PAPER,ConfigSet.text("merge-rule"),ConfigSet.text("merge-help"));
                } else {
                    material(m,21,m.book,ConfigSet.text("reduce-book"));
                    material(m,23,m.rune,ConfigSet.text("reduce-dust"));
                    m.icon(31,Material.PAPER,ConfigSet.text("quantity-help"));
                    if (m.book==null || m.rune==null) return;
                }
                if (action==Result.MERGE && copies.size()<3) return;
                var b=product(m);
                m.icon(25,Material.ENCHANTED_BOOK,b.title(),"失败率 "+b.risk(),b.dustStatus());
                String cost=ConfigSet.text("merge-cost");
                if (action==Result.REDUCE) {
                    int use=b.dustUsed()-BookCodec.read(m.book.stack()).book().dustUsed();
                    cost="用尘 "+use+" 份 · 退回 "+(m.rune.stack().getAmount()-use)+" 份";
                    m.icon(31,Material.PAPER,cost,ConfigSet.text("quantity-help"));
                }
                confirm(m,action==Result.MERGE?"合书":"降险",cost,"产出一本 · 失败率 "+b.risk(),ConfigSet.text("split-space"));
                return;
            }
            m.icon(19,m.gear==null?Material.ARMOR_STAND:m.gear.stack().getType(),
                    m.gear==null?ConfigSet.text("choose-gear"):Gear.read(m.gear.stack()).title(),
                    m.gear==null?ConfigSet.text("choose-input"):m.source(m.gear));
            if (action!=Result.EXTRACT) material(m,23,m.rune,action==Result.UPGRADE?ConfigSet.text("upgrade-item"):ConfigSet.text("expand-item"));
            if (m.gear==null) return;
            if (action==Result.EXTRACT) { extract(m); return; }
            var options=options(m);
            if (action==Result.UPGRADE) {
                m.icon(25,Material.ANVIL,ConfigSet.text("upgrade-help"),options.stream()
                        .map(c->MagicBook.name(c.key())+" → "+c.level()).toArray(String[]::new));
            } else {
                var slots=Gear.read(m.gear.stack()).slots();
                m.icon(25,Material.ANVIL,"容量 "+slots.capacity()+" → "+(slots.capacity()+1),"已占用 "+slots.used()+" · 上限 "+slots.cap());
            }
            if (m.rune!=null) confirm(m,action==Result.UPGRADE?"升级":"拓展",ConfigSet.text("rune-cost"));
        } catch (IllegalArgumentException e) { m.icon(31,Material.BARRIER,e.getMessage()); }
    }
    private void extract(StationMenu m) {
        var cat=category(m);
        int pos=9;
        for (var entry:levels(m).entrySet()) {
            if (pos>=16) throw new IllegalArgumentException("可显示项超过七项，暂停祛魔");
            String key=entry.getKey();
            int n=entry.getValue();
            boolean can=WorkshopRules.removable(cat,key,n);
            m.icon(pos++,!can?Material.BARRIER:selected.contains(key)?Material.LIME_DYE:Material.PAPER,
                    (selected.contains(key)?"✓ ":"")+MagicBook.name(key)+" "+n,
                    can?"返 "+cat.label()+" · "+MagicBook.name(key)+" "+Math.max(1,n-1):ConfigSet.text("locked-return"));
        }
        m.icon(16,Material.LIME_DYE,ConfigSet.text("select-all"));
        m.icon(17,Material.RED_DYE,ConfigSet.text("deselect"));
        if (selected.isEmpty()) { m.icon(31,Material.PAPER,ConfigSet.text("select-spells")); return; }
        var fee=fee(m);
        int n=fee.levels().size();
        m.icon(25,Material.ENCHANTED_BOOK,"返还 "+n+" 本 · 各自随机风险，用尘归零",fee.levels().entrySet().stream()
                .map(e->MagicBook.name(e.getKey())+" "+Math.max(1,e.getValue()-1)).toArray(String[]::new));
        String cost=ConfigSet.text("extract-cost").replace("{books}",Integer.toString(n))
                .replace("{money}",Integer.toString(fee.cost())).replace("{xp}",Integer.toString(fee.xp()));
        m.icon(31,Material.GOLD_INGOT,ConfigSet.text("real-cost"),cost,"腾出 "+n+" 槽 · 普通书从背包扣除");
        confirm(m,"祛魔",cost,ConfigSet.text("extract-help"));
    }
}
