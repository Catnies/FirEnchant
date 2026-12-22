package cn.artefact.enchanted;

import io.papermc.paper.persistence.PersistentDataContainerView;
import java.util.*;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import static org.bukkit.persistence.PersistentDataType.*;

/** Finished items only. Forge owns schema/rule/B/H. The only writable field here is AE's E. */
record ForgeSlots(String id,SlotReport report,boolean extraPresent) {
    static final String SWORD="ni:long_sword_starlight";
    static final String SKIN="ce:weapons:starlight_long_sword";
    static final NamespacedKey SCHEMA=forgeKey("enchant_slot_schema");
    static final NamespacedKey RULE=forgeKey("enchant_slot_rule");
    static final NamespacedKey BASE=forgeKey("enchant_base_slots");
    static final NamespacedKey CAP=forgeKey("enchant_slot_cap");
    static final NamespacedKey EXTRA=SlotReport.key("extra_slots");
    private static NamespacedKey forgeKey(String key) { return new NamespacedKey("artefactforge",key); }

    record Entry(String name,String recipe,String target,String rarity,String type) {}
    static Map<String,Entry> catalog(YamlNode config) {
        if (!config.has("forge-managed")) return Map.of();
        var list=config.child("forge-managed");
        var entries=new TreeMap<String,Entry>();
        for (String id:list.keys()) {
            var n=list.child(id).only("name","recipe","target","rarity","type");
            if (!id.startsWith("ni:") || !EquipmentRules.supported(id) || id.equals(Gear.DAGGER))
                throw list.bad(id);
            if (!Set.of("rare","uncommon","epic","exotic").contains(n.text("rarity"))) throw n.bad("rarity");
            if (!Set.of("weapon","armor").contains(n.text("type"))) throw n.bad("type");
            entries.put(id,new Entry(n.text("name"),n.text("recipe"),n.text("target"),n.text("rarity"),n.text("type")));
        }
        return Map.copyOf(entries);
    }

    static boolean applies(EquipmentRules rules,ExternalIds ids,PersistentDataContainerView p) {
        return SlotReport.hasForeignSlots(p) || ids.ids().stream().anyMatch(rules.forge::containsKey);
    }
    static String identity(EquipmentRules rules,ExternalIds ids,String material,int count) {
        if (!ids.failed().isEmpty() || count!=1) throw new IllegalArgumentException("锻造物品身份读取失败或数量异常");
        var ni=ids.ids().stream().filter(k->k.startsWith("ni:")).toList();
        if (ni.size()!=1 || !rules.forge.containsKey(ni.getFirst()))
            throw new IllegalArgumentException("Forge 档案没有匹配的受管 NI ID");
        String id=ni.getFirst();
        if (id.equals(SWORD) && (!material.equals("IRON_SWORD") || ids.ids().stream()
                .anyMatch(k->!k.equals(id) && !k.equals(SKIN))))
            throw new IllegalArgumentException(id+" 材质或外观身份冲突");
        return id;
    }
    static boolean writable(EquipmentRules rules,String id) {
        return rules.starlightEnabled && SWORD.equals(id) && rules.forge.containsKey(id);
    }
    private static <T> T require(PersistentDataContainerView p,NamespacedKey k,PersistentDataType<?,T> type) {
        if (!p.has(k)) throw new IllegalArgumentException("缺少 "+k);
        if (!p.has(k,type)) throw new IllegalArgumentException(k+" 类型错误");
        T value=p.get(k,type);
        if (value==null) throw new IllegalArgumentException(k+" 读取失败");
        return value;
    }
    static ForgeSlots read(String id,PersistentDataContainerView p,int used) {
        if (SlotData.tagged(p) || BookCodec.marked(p) || SlotReport.hasFixedIdentity(p))
            throw new IllegalArgumentException(id+" 与 AE 固定档案、样品或书本身份冲突");
        if (!SlotReport.hasForeignSlots(p))
            throw new IllegalArgumentException(id+" 缺少 Forge 成品槽位，保留原件，暂停写入");
        int schema=require(p,SCHEMA,INTEGER);
        if (schema!=1) throw new IllegalArgumentException(SCHEMA+" 未知版本 "+schema);
        String rule=require(p,RULE,STRING);
        if (rule.isBlank()) throw new IllegalArgumentException(RULE+" 为空");
        int b=require(p,BASE,INTEGER),h=require(p,CAP,INTEGER);
        boolean present=p.has(EXTRA);
        int e=present?require(p,EXTRA,INTEGER):0;
        if (b<1) throw new IllegalArgumentException(BASE+" 必须为正整数");
        if (h<b) throw new IllegalArgumentException(CAP+" 小于基础槽");
        if (e<0 || e>h-b) throw new IllegalArgumentException(EXTRA+" 超出可拓展范围");
        if (used<0) throw new IllegalArgumentException("魔咒占用无效");
        int free=b+e-used;
        var slots=new SlotReport(id,rule,b,h,e,used,free<0?"超额 "+(-free)+"，保留原咒":"空槽 "+free);
        return new ForgeSlots(id,slots,present);
    }
    String describe() {
        return "Forge · "+report.describe()+(extraPresent?"":" · E 未写入");
    }
    void expand(PersistentDataContainer p,int next) {
        if (!equals(read(id,p,report.used())) || report.expandable()<1 || next!=report.extra()+1)
            throw new IllegalArgumentException("锻造档案发生变化或已到上限");
        p.set(EXTRA,INTEGER,next);
    }
}
