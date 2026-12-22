package cn.artefact.enchanted;

import java.util.*;
import org.bukkit.Material;
import cn.artefact.enchanted.BookCodec.Type;
import cn.artefact.enchanted.MagicBook.Category;

final class Appearance {
    static final Map<String,Integer> DESK=Map.ofEntries(
            Map.entry("inscribe",1),
            Map.entry("reduce",2),
            Map.entry("merge",3),
            Map.entry("extract",4),
            Map.entry("upgrade",5),
            Map.entry("expand",6),
            Map.entry("spell-1",9),
            Map.entry("spell-2",10),
            Map.entry("spell-3",11),
            Map.entry("spell-4",12),
            Map.entry("spell-5",13),
            Map.entry("spell-6",14),
            Map.entry("spell-7",15),
            Map.entry("select-all",16),
            Map.entry("deselect-all",17),
            Map.entry("input-1",19),
            Map.entry("input-2",21),
            Map.entry("input-3",23),
            Map.entry("result",25),
            Map.entry("cost",31),
            Map.entry("guide-1",28),
            Map.entry("guide-2",30),
            Map.entry("guide-3",32),
            Map.entry("confirm",40),
            Map.entry("close",49));
    static final Map<String,Integer> TABLE=Map.ofEntries(
            Map.entry("info",4),
            Map.entry("input",13),
            Map.entry("offer-1",20),
            Map.entry("offer-2",22),
            Map.entry("offer-3",24),
            Map.entry("refresh-melee",19),
            Map.entry("refresh-helmet",21),
            Map.entry("refresh-pickaxe",23),
            Map.entry("refresh-chestplate",25),
            Map.entry("cost",31),
            Map.entry("confirm",40),
            Map.entry("close",49));
    record Button(int slot,Material icon,String name) {}
    record Layout(String title,Map<Integer,Button> buttons,Map<Integer,Integer> actions) {
        int logical(int slot) { return actions.getOrDefault(slot,-1); }
        static Layout parse(YamlNode menu,Map<String,Integer> bindings) {
            menu.only("title","buttons");
            var keys=menu.child("buttons").only(bindings.keySet().toArray(String[]::new));
            var buttons=new HashMap<Integer,Button>();
            var actions=new HashMap<Integer,Integer>();
            bindings.forEach((id,logical)->{
                var b=keys.child(id).only("slot","icon","name");
                int slot=b.number("slot",0,53);
                if (actions.put(slot,logical)!=null) throw new IllegalArgumentException(b.path()+".slot 位置重复 "+slot);
                Material icon=b.text("icon").equals("AUTO")?null:material(b,"icon");
                buttons.put(logical,new Button(slot,icon,b.has("name")?b.text("name"):"{text}"));
            });
            return new Layout(menu.text("title"),Map.copyOf(buttons),Map.copyOf(actions));
        }
    }
    record Item(Material material,String name,Set<String> legacy) {}
    final Layout desk,table;
    final Map<String,String> samples,categories,messages;
    final Map<Type,Item> items;
    final int stack;
    final String prefix;
    Appearance(YamlNode styles,YamlNode menu,YamlNode text) {
        menu.only("desk","table");
        desk=Layout.parse(menu.child("desk"),DESK);
        table=Layout.parse(menu.child("table"),TABLE);
        styles.only("samples","categories","items","book-stack","prefix");
        prefix=styles.text("prefix");
        stack=styles.number("book-stack",1,64);
        samples=styles.child("samples").texts(ids(Sample.values()));
        categories=styles.child("categories").texts(ids(Category.values()));
        var definitions=styles.child("items").only(ids(Type.values()).toArray(String[]::new));
        var parsed=new EnumMap<Type,Item>(Type.class);
        for (var t:Type.values()) {
            var n=definitions.child(t.name().toLowerCase(Locale.ROOT)).only("material","name","legacy-materials");
            Material material=material(n,"material");
            if (t==Type.WRITTEN && material!=Material.ENCHANTED_BOOK) throw n.bad("material");
            var legacy=new HashSet<String>();
            legacy.add(t.material.name());
            if (n.has("legacy-materials")) for (String key:n.strings("legacy-materials")) {
                try { legacy.add(Material.valueOf(key).name()); } catch (IllegalArgumentException e) { throw n.bad("legacy-materials"); }
            }
            String name=n.text("name");
            if ((t==Type.WRITTEN && (!name.contains("{title}") || !name.contains("{risk}")))
                    || t==Type.BLANK && !name.contains("{category}")) throw n.bad("name");
            parsed.put(t,new Item(material,name,Set.copyOf(legacy)));
        }
        items=Map.copyOf(parsed);
        var defaults=YamlNode.bundled("messages.yml");
        messages=text.texts(defaults.keys());
        for (String key:messages.keySet()) {
            var parameters=java.util.regex.Pattern.compile("\\{[a-z]+}").matcher(defaults.text(key));
            while (parameters.find()) if (!messages.get(key).contains(parameters.group())) throw text.bad(key);
        }
    }
    static Set<String> ids(Enum<?>[] values) {
        var names=new HashSet<String>();
        for (var v:values) names.add(v.name().toLowerCase(Locale.ROOT));
        return Set.copyOf(names);
    }
    private static Material material(YamlNode n,String key) {
        Material result;
        try { result=Material.valueOf(n.text(key)); }
        catch (IllegalArgumentException ex) { throw n.bad(key); }
        if (result.name().startsWith("LEGACY_") || result==Material.AIR) throw n.bad(key);
        return result;
    }
    void validateMaterials() {
        items.forEach((type,item)->{
            if (!item.material.isItem()) throw new IllegalArgumentException("items.yml "+type+" 无物品材质");
        });
        for (var layout:List.of(desk,table)) for (var button:layout.buttons.values())
            if (button.icon!=null && !button.icon.isItem()) throw new IllegalArgumentException("menus.yml 无效图标 "+button.icon);
    }
    boolean accepts(Type t,String material) {
        var item=items.get(t);
        return item.material.name().equals(material) || item.legacy.contains(material);
    }
    String itemName(BookCodec item) {
        String template=items.get(item.type()).name;
        if (item.category()!=null) template=template.replace("{category}",categories.get(item.category().id()));
        if (item.book()!=null) template=template.replace("{title}",item.book().title()).replace("{risk}",item.book().risk());
        return template;
    }
}
