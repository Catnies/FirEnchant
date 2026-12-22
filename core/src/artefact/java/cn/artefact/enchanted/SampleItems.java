package cn.artefact.enchanted;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

final class SampleItems {
    static Enchantment enchant(String key) {
        Enchantment value = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
                .get(NamespacedKey.minecraft(key));
        if (value == null) throw new IllegalArgumentException("服务端缺少魔咒 " + key);
        return value;
    }

    static Map<String,Integer> levels(ItemStack item) {
        Map<String,Integer> result = new HashMap<>();
        item.getEnchantments().forEach((entry, level) -> {
            var key = entry.key();
            result.put("minecraft".equals(key.namespace()) ? key.value() : key.asString(), level);
        });
        return result;
    }

    static SlotPolicy policy(Sample sample) {
        var blank=ItemStack.of(Material.valueOf(sample.kind.material));
        return ConfigSet.gear().policy(EquipmentRules.id(sample),key->enchant(key).canEnchantItem(blank),
                (a,b)->enchant(a).conflictsWith(enchant(b)));
    }

    static SlotData.Identity read(ItemStack item) {
        if (item == null || item.isEmpty()) throw new IllegalArgumentException("请主手持有一件测试装备");
        ExternalIds.requireLocal(item);
        return SlotData.verify(item.getPersistentDataContainer(), item.getType().name(), item.getAmount(),
                item.getEnchantments().size());
    }

    static ItemStack create(Sample sample) {
        policy(sample).checkInitial(sample.initial);
        ItemStack result = ItemStack.of(Material.valueOf(sample.kind.material));
        UUID instance = UUID.randomUUID();
        if (!result.editMeta(meta -> {
            meta.displayName(Component.text(ConfigSet.style().prefix + sample.title(), NamedTextColor.AQUA)
                    .decoration(TextDecoration.ITALIC, false));
            SlotData.issue(meta.getPersistentDataContainer(), sample, instance);
        })) throw new IllegalStateException("无法创建样品");
        sample.initial.forEach((key, level) -> result.addEnchantment(enchant(key), level));
        var identity = read(result);
        if (!identity.id().equals(instance) || identity.sample() != sample || !levels(result).equals(sample.initial))
            throw new IllegalStateException("新样品回读失败");
        render(result, identity);
        return result;
    }

    private static void render(ItemStack item, SlotData.Identity identity) {
        SlotReport s = identity.slots();
        String space = s.used() > s.capacity() ? "超额 " + (s.used() - s.capacity()) : "空槽 " + s.remaining();
        var lore = List.of(
                Component.text("魔咒  " + s.used() + " / " + s.capacity() + "    " + space,
                        s.used() > s.capacity() ? NamedTextColor.RED : NamedTextColor.GOLD),
                Component.text("基础 " + s.base() + "  ·  拓展 +" + s.extra() + "  ·  上限 " + s.cap(), NamedTextColor.GRAY),
                Component.text("仅供测试  ·  " + identity.id().toString().substring(0, 8), NamedTextColor.DARK_GRAY));
        if (!item.editMeta(meta -> meta.lore(lore))) throw new IllegalStateException("无法写入样品提示");
    }

    private static ItemStack roundTrip(ItemStack item) {
        var copy = ItemStack.deserializeBytes(item.serializeAsBytes());
        if (!read(item).equals(read(copy)) || !levels(item).equals(levels(copy)) || !item.equals(copy))
            throw new IllegalStateException("物品序列化前后不一致");
        return copy;
    }

    static String give(PlayerInventory inventory, Sample sample) {
        int slot = inventory.firstEmpty();
        if (slot < 0 || slot >= inventory.getStorageContents().length)
            throw new IllegalArgumentException("背包已满，请先清出一格");
        ItemStack result = roundTrip(create(sample));
        var existing = inventory.getItem(slot);
        if (existing != null && !existing.isEmpty()) throw new IllegalArgumentException("目标格已被占用");
        String report = read(result).slots().describe();
        inventory.setItem(slot, result);
        return "已发放 " + sample.title() + " · " + report;
    }

    static String check(PlayerInventory inventory) {
        ItemStack item = inventory.getItemInMainHand();
        var before = read(item);
        roundTrip(item);
        return "序列化回读一致 · " + before.id() + " · " + before.slots().describe();
    }

    static String change(PlayerInventory inventory, SlotPolicy.Change change) {
        int slot = inventory.getHeldItemSlot();
        ItemStack held = inventory.getItemInMainHand();
        var original = roundTripAfterCheck(held);
        ItemStack ready = prepare(original, change);
        if (inventory.getHeldItemSlot() != slot || !original.equals(inventory.getItemInMainHand()))
            throw new IllegalArgumentException("主手发生变化，请重试");
        inventory.setItemInMainHand(ready);
        return "测试操作完成 · " + read(ready).slots().describe();
    }

    private static ItemStack roundTripAfterCheck(ItemStack item) {
        read(item);
        return roundTrip(item);
    }

    static ItemStack prepare(ItemStack held, SlotPolicy.Change change) {
        var before = read(held);
        var plan = policy(before.sample()).predict(before.slots(), levels(held), change);
        ItemStack candidate = roundTrip(held);
        switch (change.operation()) {
            case PUT -> {
                if (!candidate.editMeta(meta -> meta.addEnchant(enchant(change.key()), change.level(), false)))
                    throw new IllegalArgumentException("无法写入魔咒");
            }
            case REMOVE -> candidate.removeEnchantment(enchant(change.key()));
            case EXPAND -> {
                if (!candidate.editPersistentDataContainer(data -> SlotData.expand(data, before)))
                    throw new IllegalStateException("拓展未写入");
            }
        }
        var after = read(candidate);
        render(candidate, after);
        ItemStack ready = roundTrip(candidate);
        if (!after.equals(read(ready)) || !after.id().equals(before.id()) || after.sample() != before.sample()
                || !levels(ready).equals(plan.levels()) || after.slots().extra() != plan.extra())
            throw new IllegalStateException("装备与预期结果不一致");
        return ready;
    }

    private SampleItems() {}
}
