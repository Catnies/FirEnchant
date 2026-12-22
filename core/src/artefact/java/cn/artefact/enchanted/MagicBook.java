package cn.artefact.enchanted;

import java.util.Locale;

record MagicBook(Category category, String key, int level, int failureBp, int dustUsed) {
    enum Category {
        MELEE(Sample.Kind.SWORD), HELMET(Sample.Kind.HELMET), PICKAXE(Sample.Kind.PICKAXE),
        CHESTPLATE(Sample.Kind.CHESTPLATE);
        String label() { return ConfigSet.style().categories.get(id()); }
        final Sample.Kind kind;
        Category(Sample.Kind kind) { this.kind = kind; }
        String id() { return name().toLowerCase(Locale.ROOT); }
        static Category of(Sample.Kind kind) {
            for (var c:values()) if (c.kind==kind) return c;
            throw new IllegalArgumentException("没有对应书类");
        }
        static Category parse(String name) {
            for (var c : values()) if (c.id().equals(name)) return c;
            throw new IllegalArgumentException("未知书类");
        }
    }
    MagicBook {
        if (category == null || key == null || level < 1 || level > 255 || !key.matches("[a-z0-9._/-]+")
                || failureBp < 0 || failureBp > 10000 || dustUsed < 0 || dustUsed > 255)
            throw new IllegalArgumentException("成书类别、魔咒、等级、风险或用尘次数无效");
    }
    static String name(String k) { var spell=ConfigSet.gear().spells.get(k);
        return spell!=null?spell.label():switch(k) {
            case "vanishing_curse" -> "消失诅咒";
            case "binding_curse" -> "绑定诅咒";
            default -> k;
        }; }
    String title() { return category.label() + " · " + name(key) + " " + level; }
    String dustStatus() {
        return ConfigSet.text("dust-status").replace("{used}",Integer.toString(dustUsed))
                .replace("{left}",Integer.toString(Math.max(0,ConfigSet.dustLimit()-dustUsed)));
    }
    String risk() { return String.format(Locale.ROOT,"%d.%02d%%", failureBp/100, failureBp%100); }
    String encode() { return category.id()+":"+key+":"+level+":"+failureBp+":"+dustUsed; }
    static MagicBook decode(String value) {
        MagicBook b=decodeStored(value);
        ConfigSet.gear().checkBook(b);
        if (b.dustUsed()>ConfigSet.dustLimit()) throw new IllegalArgumentException("超出用尘次数");
        return b;
    }
    static MagicBook decodeStored(String value) {
        String[] f = value.split(":",-1);
        if (f.length != 5) throw new IllegalArgumentException("成书快照损坏");
        return new MagicBook(Category.parse(f[0]),f[1],Integer.parseInt(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4]));
    }

    enum Result {
        REDUCE, MERGE, EXTRACT, UPGRADE, EXPAND,
        REVERSE, REBIRTH,
        DRAW(false,false,false,false), SUCCESS(true,true,false,false),
        FAILED(false,true,false,true), PROTECTED(false,false,true,false);
        String label() { return ConfigSet.text("result-"+name().toLowerCase(Locale.ROOT)); }
        Result() { this(false,false,false,false); }
        final boolean replaceGear, consumeBook, consumeRune, returnDust;
        Result(boolean gear, boolean book, boolean rune, boolean dust) {
            replaceGear = gear; consumeBook = book; consumeRune = rune; returnDust = dust;
        }
    }
    Result resolve(int roll, boolean protectedBook) {
        if (roll < 0 || roll >= 10000) throw new IllegalArgumentException("随机值越界");
        if (roll >= failureBp) return Result.SUCCESS;
        return protectedBook ? Result.PROTECTED : Result.FAILED;
    }
    SlotPolicy.Change inscription(Sample.Kind kind) {
        ConfigSet.gear().checkBook(this);
        if (kind != category.kind) throw new IllegalArgumentException(ConfigSet.text("wrong-category"));
        return new SlotPolicy.Change(SlotPolicy.Operation.PUT,key,level);
    }
}
