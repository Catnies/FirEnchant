package cn.artefact.enchanted;

import io.papermc.paper.persistence.PersistentDataContainerView;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import static org.bukkit.persistence.PersistentDataType.*;
import static cn.artefact.enchanted.SlotReport.key;

final class SlotData {
    static final NamespacedKey SAMPLE = key("test_sample");
    static final NamespacedKey INSTANCE = key("test_instance");

    static boolean tagged(PersistentDataContainerView data) {
        return data.has(SAMPLE) || data.has(INSTANCE);
    }

    /** Called only on an isolated, newly built sample before it is delivered. */
    static void issue(PersistentDataContainer data, Sample sample, UUID id) {
        initialize(data, Sample.RULE, sample.source(), sample.base, sample.cap);
        data.set(SAMPLE, STRING, sample.id());
        data.set(INSTANCE, STRING, id.toString());
    }

    /** Only use on detached items, never on live inventory stacks or during preview. */
    static void initialize(PersistentDataContainer data, String rule, String source, int base, int cap) {
        if (tagged(data) || SlotReport.hasFixedFields(data) || SlotReport.hasForeignSlots(data))
            throw new IllegalArgumentException("已有档案，禁止重新定槽");
        if (base < 0 || cap < base || !SlotReport.safe(rule) || !SlotReport.safe(source))
            throw new IllegalArgumentException("固定档案参数不合法");
        data.set(key("fixed_schema"), INTEGER, 1);
        data.set(key("fixed_rule"), STRING, rule);
        data.set(key("fixed_source"), STRING, source);
        data.set(key("fixed_base"), INTEGER, base);
        data.set(key("fixed_cap"), INTEGER, cap);
        var stored = SlotReport.read(data, 0);
        if (!rule.equals(stored.rule()) || !source.equals(stored.source()) || stored.base()!=base || stored.cap()!=cap)
            throw new IllegalStateException("固定档案回读失败");
    }

    record Identity(Sample sample, UUID id, SlotReport slots) {}

    static Identity verify(PersistentDataContainerView data, String material, int amount, int used) {
        if (amount != 1 || BookCodec.marked(data) || !data.has(SAMPLE, STRING) || !data.has(INSTANCE, STRING))
            throw new IllegalArgumentException("仅接受一件 AE 测试装备");
        Sample sample = Sample.find(data.get(SAMPLE, STRING));
        SlotReport slots = SlotReport.read(data, used);
        if (slots.base() < 0) throw new IllegalArgumentException(slots.reason());
        if (!sample.kind.material.equals(material) || !sample.source().equals(slots.source())
                || !Sample.RULE.equals(slots.rule()) || slots.base() != sample.base || slots.cap() != sample.cap)
            throw new IllegalArgumentException("样品身份、材质或 M1 档案不匹配");
        String id = data.get(INSTANCE, STRING);
        try {
            UUID instance = UUID.fromString(id);
            if (id.equals(instance.toString())) return new Identity(sample, instance, slots);
        } catch (IllegalArgumentException ignored) {
            // Reject malformed instance IDs instead of generating new ones.
        }
        throw new IllegalArgumentException("样品实例标识异常");
    }

    static void expand(PersistentDataContainer data, Identity expected) {
        SlotReport slots = expected.slots();
        if (!expected.equals(verify(data, expected.sample().kind.material, 1, slots.used())))
            throw new IllegalArgumentException("目标已变化");
        if (slots.expandable() <= 0) throw new IllegalArgumentException("已达本件槽位上限");
        data.set(key("extra_slots"), INTEGER, slots.extra() + 1);
    }

    private SlotData() {}
}
