package cn.artefact.enchanted;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Publish one snapshot after all eight files and registry references pass. Async jobs retain immutable quotes. */
record ConfigSet(Settings settings,EquipmentRules equipment,BookPolicy books,WorkshopRules workshop,Appearance appearance) {
    static final List<String> FILES=List.of("config.yml","equipment.yml","enchantments.yml","books.yml",
            "workshop.yml","items.yml","menus.yml","messages.yml");
    private static volatile ConfigSet current;
    private static class Defaults {
        static final EquipmentRules GEAR=new EquipmentRules(YamlNode.bundled("enchantments.yml"),YamlNode.bundled("equipment.yml"));
        static final Appearance STYLE=new Appearance(YamlNode.bundled("items.yml"),YamlNode.bundled("menus.yml"),YamlNode.bundled("messages.yml"));
    }
    static EquipmentRules gear() { var c=current; return c==null?Defaults.GEAR:c.equipment; }
    static Appearance style() { var c=current; return c==null?Defaults.STYLE:c.appearance; }
    static int dustLimit() { var c=current; return c==null?5:c.workshop.maxDust(); }
    static String text(String key) { return style().messages.get(key); }
    static ConfigSet read(Path dir) throws IOException {
        var config=Settings.load(dir.resolve("config.yml"));
        var gear=new EquipmentRules(YamlNode.file(dir,"enchantments.yml"),YamlNode.file(dir,"equipment.yml"));
        var books=BookPolicy.load(dir.resolve("books.yml"),gear);
        var workshop=WorkshopRules.load(dir.resolve("workshop.yml"));
        var style=new Appearance(YamlNode.file(dir,"items.yml"),YamlNode.file(dir,"menus.yml"),YamlNode.file(dir,"messages.yml"));
        return new ConfigSet(config,gear,books,workshop,style);
    }
    void validateRegistry() {
        equipment.checkRegistry();
        books.checkRegistry();
        appearance.validateMaterials();
    }
    static void publish(ConfigSet next) { current=next; }
}
