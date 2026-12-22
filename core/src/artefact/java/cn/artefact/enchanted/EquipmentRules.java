package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

final class EquipmentRules {
    record Spell(String label,int max,Set<Category> categories) {}
    record Pair(String a,String b) {
        Pair {
            if (a.equals(b)) throw new IllegalArgumentException("互斥项不能重复 "+a);
            if (a.compareTo(b)>0) { String tmp=a; a=b; b=tmp; }
        }
    }
    record Profile(String group,Category book,boolean enabled,boolean expandable,Map<String,Integer> limits,
                   Set<String> incompatible,Set<Pair> allow,Set<Pair> conflicts) {}
    final Map<String,Spell> spells;
    final Set<String> locked;
    final Map<String,ForgeSlots.Entry> forge;
    final boolean starlightEnabled;
    final boolean daggerEnabled;
    final int base,cap;
    final Set<Pair> global;
    final Map<String,Profile> groups,items;
    static String id(Sample sample) { return "ae:"+sample.id(); }
    static boolean supported(String id) {
        return id.matches("ni:[^\\s:]+") || id.matches("ce:[a-z0-9._-]+:[a-z0-9._/-]+");
    }

    EquipmentRules(YamlNode ench,YamlNode equipment) {
        ench.only("enchantments","locked","conflicts");
        var definitions=ench.child("enchantments");
        var entries=new TreeMap<String,Spell>();
        for (String key:definitions.keys()) {
            if (!key.matches("[a-z0-9._/-]+")) throw definitions.bad(key);
            var def=definitions.child(key).only("name","max","categories");
            var categories=EnumSet.noneOf(Category.class);
            for (String cat:def.strings("categories")) {
                try { categories.add(Category.parse(cat)); }
                catch (IllegalArgumentException ex) { throw def.bad("categories."+cat); }
            }
            if (categories.isEmpty() || key.equals("mending") && !categories.equals(Set.of(Category.PICKAXE)))
                throw def.bad("categories");
            entries.put(key,new Spell(def.text("name"),def.number("max",1,255),Set.copyOf(categories)));
        }
        spells=Map.copyOf(entries);
        var fixed=new HashSet<>(Sample.LOCKED);
        for (String key:ench.strings("locked")) {
            if (!key.matches("[a-z0-9._/-]+")) throw ench.bad("locked."+key);
            fixed.add(key);
        }
        locked=Set.copyOf(fixed);
        global=pairs(ench,"conflicts");
        equipment.only("categories","items","iron-dagger-pilot","forge-managed","forge-starlight-enabled");
        forge=ForgeSlots.catalog(equipment);
        starlightEnabled=equipment.flag("forge-starlight-enabled",false);
        var pilot=equipment.has("iron-dagger-pilot")?equipment.child("iron-dagger-pilot").only("enabled","base","cap"):null;
        daggerEnabled=pilot!=null && pilot.flag("enabled",false);
        base=pilot==null?1:pilot.number("base",1,6);
        cap=pilot==null?2:pilot.number("cap",base,base+1);
        var classes=equipment.child("categories");
        var defaults=new TreeMap<String,Profile>();
        for (String key:classes.keys()) {
            var n=classes.child(key);
            Category cat;
            try { cat=Category.parse(n.text("book")); }
            catch (IllegalArgumentException ex) { throw n.bad("book"); }
            defaults.put(key,resolve(n,key,cat,null));
        }
        groups=Map.copyOf(defaults);
        var ids=equipment.child("items");
        var records=new TreeMap<String,Profile>();
        for (String id:ids.keys()) {
            var n=ids.child(id);
            var group=n.text("inherit");
            var base=groups.get(group);
            if (base==null) throw n.bad("inherit."+group);
            if (id.startsWith("ae:")) {
                var sample=Sample.find(id.substring(3));
                if (sample.kind!=base.book.kind) throw n.bad("inherit");
            } else if (!supported(id)) throw ids.bad(id);
            records.put(id,resolve(n,group,base.book,base));
        }
        items=Map.copyOf(records);
        if (starlightEnabled && (!forge.containsKey(ForgeSlots.SWORD)
                || profile(ForgeSlots.SWORD).book()!=Category.MELEE)) throw equipment.bad("forge-starlight-enabled");
        if (daggerEnabled && profile(Gear.DAGGER).book()!=Category.MELEE) throw ids.bad(Gear.DAGGER);
    }
    private Set<Pair> pairs(YamlNode n,String key) {
        if (!n.has(key)) return Set.of();
        var result=new HashSet<Pair>();
        for (Object value:n.list(key)) {
            if (!(value instanceof List<?> pair) || pair.size()!=2 || !(pair.get(0) instanceof String a)
                    || !(pair.get(1) instanceof String b) || !spells.containsKey(a) || !spells.containsKey(b)
                    || a.equals(b) || !result.add(new Pair(a,b))) throw n.bad(key+" "+value);
        }
        return Set.copyOf(result);
    }
    private Profile resolve(YamlNode n,String name,Category cat,Profile parent) {
        n.only(parent==null?"book":"inherit","enchantable","expandable","enchantments","allow-only",
                "deny","allow-incompatible","allow-pairs","conflicts");
        boolean enabled=n.flag("enchantable",parent==null || parent.enabled);
        boolean expandable=n.flag("expandable",parent==null || parent.expandable);
        if (n.has("allow-only") && n.has("enchantments")) throw n.bad("allow-only");
        var limits=new TreeMap<String,Integer>();
        if (parent!=null && !n.has("allow-only")) limits.putAll(parent.limits);
        if (n.has("allow-only") || n.has("enchantments")) {
            var configured=n.child(n.has("allow-only")?"allow-only":"enchantments");
            for (String k:configured.keys()) {
                int max=max(cat,k);
                if (max==0) throw configured.bad(k);
                limits.put(k,Math.min(max,configured.number(k,1,255)));
            }
        }
        if (n.has("deny")) for (String key:n.strings("deny")) {
            if (max(cat,key)==0) throw n.bad("deny."+key);
            limits.remove(key);
        }
        var skip=n.has("allow-incompatible")?n.strings("allow-incompatible"):parent==null?Set.<String>of():parent.incompatible;
        for (String k:skip) if (max(cat,k)==0) throw n.bad("allow-incompatible."+k);
        var allow=n.has("allow-pairs")?pairs(n,"allow-pairs"):parent==null?Set.<Pair>of():parent.allow;
        var custom=new HashSet<>(parent==null?global:parent.conflicts);
        custom.addAll(pairs(n,"conflicts"));
        for (Pair pair:allow) if (max(cat,pair.a)==0 || max(cat,pair.b)==0 || custom.contains(pair))
            throw n.bad("allow-pairs."+pair);
        return new Profile(name,cat,enabled,expandable,Map.copyOf(limits),skip,allow,Set.copyOf(custom));
    }

    int max(Category book,String key) {
        Spell s=spells.get(key);
        return s!=null && s.categories.contains(book)?s.max:0;
    }
    boolean canReturn(Category cat,String k,int level) {
        return !locked.contains(k) && level>=1 && Math.max(1,level-1)<=max(cat,k);
    }
    void checkBook(MagicBook book) {
        if (locked.contains(book.key()) || book.level()>max(book.category(),book.key()))
            throw new IllegalArgumentException(ConfigSet.text("old-book"));
    }
    Profile profile(String id) {
        Profile p=items.get(id);
        if (p==null) throw new IllegalArgumentException("equipment.yml 未登记物品 "+id);
        return p;
    }
    SlotPolicy policy(String id,Predicate<String> fits,BiPredicate<String,String> vanilla) {
        var p=profile(id);
        var allowed=new TreeMap<String,Integer>();
        if (p.enabled) p.limits.forEach((key,cap)->{
            if (!locked.contains(key) && (p.incompatible.contains(key) || fits.test(key))) allowed.put(key,cap);
        });
        var removals=new TreeMap<String,Integer>();
        for (var k:spells.keySet()) if (max(p.book,k)>0 && !locked.contains(k)) removals.put(k,max(p.book,k)+1);
        return new SlotPolicy(allowed,locked,(a,b)->{
            Pair pair=new Pair(a,b);
            return p.conflicts.contains(pair) || !p.allow.contains(pair) && vanilla.test(a,b);
        },removals,p.enabled && p.expandable && !allowed.isEmpty());
    }
    void checkRegistry() {
        for (var key:locked) resolveRegistered(key);
        spells.forEach((k,s)->{
            if (resolveRegistered(k).getMaxLevel()<s.max)
                throw new IllegalArgumentException("enchantments.yml enchantments."+k+".max 超过原版上限");
        });
    }
    private static org.bukkit.enchantments.Enchantment resolveRegistered(String k) {
        try { return SampleItems.enchant(k); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("enchantments.yml 未注册的魔咒 "+k,e); }
    }
}
