package cn.artefact.enchanted;

import io.papermc.paper.persistence.PersistentDataContainerView;
import java.util.List;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;

/** Counts actual registry keys. Display text never supplies capacity. */
record SlotReport(String source, String rule, int base, int cap, int extra, int used, String reason) {
    private static final String NS = "artefactenchanted";
    private static final List<String> FIELDS = List.of(
            "fixed_schema", "fixed_rule", "fixed_source", "fixed_base", "fixed_cap", "extra_slots");

    static SlotReport read(PersistentDataContainerView data, int used) {
        if (used < 0) return unknown(used, "非法占用数");
        if (hasForeignSlots(data)) return unknown(used, "检测到锻造槽位字段，禁止混用档案");
        if (!hasFixedFields(data))
            return unknown(used, "未发现 AE 固定档案，不推测容量");
        try {
            int schema = require(data, "fixed_schema", PersistentDataType.INTEGER);
            if (schema != 1) return unknown(used, "未知 fixed_schema " + schema);
            String rule = require(data, "fixed_rule", PersistentDataType.STRING);
            String source = require(data, "fixed_source", PersistentDataType.STRING);
            int base = require(data, "fixed_base", PersistentDataType.INTEGER);
            int cap = require(data, "fixed_cap", PersistentDataType.INTEGER);
            int extra = data.has(key("extra_slots")) ? require(data, "extra_slots", PersistentDataType.INTEGER) : 0;
            if (!safe(rule) || !safe(source)) return unknown(used, "规则或来源标识格式无效");
            if (base < 0 || cap < base || extra < 0 || extra > cap - base)
                return unknown(used, "槽位数值越界");
            int excess = used - (base + extra);
            return new SlotReport(source, rule, base, cap, extra, used,
                    excess > 0 ? "超额 " + excess + "，保留原咒" : "空槽 " + (-excess));
        } catch (IllegalArgumentException ex) {
            return unknown(used, ex.getMessage());
        }
    }

    static boolean safe(String value) {
        return value != null && value.matches("[a-zA-Z0-9_./:-]{1,64}");
    }

    static boolean hasForeignSlots(PersistentDataContainerView data) {
        return data.getKeys().stream().anyMatch(k -> k.getNamespace().equals("artefactforge")
                && (k.getKey().startsWith("enchant_slot_") || k.getKey().equals("enchant_base_slots")));
    }

    static boolean hasFixedIdentity(PersistentDataContainerView data) {
        return FIELDS.stream().anyMatch(k->!k.equals("extra_slots") && data.has(key(k)));
    }

    static boolean hasFixedFields(PersistentDataContainerView data) {
        return FIELDS.stream().anyMatch(k -> data.has(key(k)));
    }

    static NamespacedKey key(String field) { return new NamespacedKey(NS, field); }
    int capacity() { return base < 0 ? -1 : base + extra; }
    int remaining() { return Math.max(0, capacity() - used); }
    int expandable() { return base < 0 ? 0 : cap - capacity(); }
    private static <T> T require(PersistentDataContainerView data, String name, PersistentDataType<T,T> type) {
        if (!data.has(key(name), type)) throw new IllegalArgumentException(name + " 缺失或类型错误");
        T value = data.get(key(name), type);
        if (value == null) throw new IllegalArgumentException(name + " 无法读取");
        return value;
    }

    private static SlotReport unknown(int used, String reason) {
        return new SlotReport("未知", "未知", -1, -1, -1, used, reason);
    }

    String describe() {
        if (base < 0) return "来源未知，U=" + used + "，" + reason;
        return "来源 " + source + "，规则 " + rule + "，B=" + base + " H=" + cap +
                " E=" + extra + " U/C=" + used + "/" + capacity() + "，" + reason + "，可拓展 " + expandable();
    }
}
