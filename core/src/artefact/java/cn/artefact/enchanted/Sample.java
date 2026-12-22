package cn.artefact.enchanted;

import java.util.Map;
import java.util.Set;

/** Isolated fixtures, not NI definitions. Existing items keep their original B/H when profiles change. */
enum Sample {
    SWORD(Kind.SWORD, 2, 3, Map.of()),
    HELMET(Kind.HELMET, 1, 2, Map.of()),
    CHESTPLATE(Kind.CHESTPLATE, 2, 3, Map.of("protection",2,"unbreaking",3)),
    PICKAXE(Kind.PICKAXE, 2, 3, Map.of()),
    FULL(Kind.SWORD, 2, 3, Map.of("sharpness",1,"unbreaking",1)),
    OVER(Kind.HELMET, 1, 2, Map.of("protection",1,"unbreaking",1)),
    CURSE(Kind.SWORD, 1, 2, Map.of("vanishing_curse",1));

    enum Kind {
        SWORD("IRON_SWORD"), HELMET("CHAINMAIL_HELMET"),
        CHESTPLATE("CHAINMAIL_CHESTPLATE"), PICKAXE("IRON_PICKAXE");

        final String material;
        Kind(String material) { this.material=material; }
    }

    static final Set<String> LOCKED = Set.of("vanishing_curse","binding_curse");
    static final String RULE = "M1";
    String title() { return ConfigSet.style().samples.get(id()); }
    final Kind kind;
    final int base;
    final int cap;
    final Map<String,Integer> initial;

    Sample(Kind kind, int base, int cap, Map<String,Integer> initial) {
        this.kind = kind;
        this.base = base;
        this.cap = cap;
        this.initial = initial;
    }

    String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    String source() { return "test:" + id(); }

    static Sample find(String id) {
        for (Sample sample : values()) if (sample.id().equals(id)) return sample;
        throw new IllegalArgumentException("未知测试装备");
    }
}
