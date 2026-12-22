package cn.artefact.enchanted;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import static cn.artefact.enchanted.SlotReport.key;
import static org.bukkit.persistence.PersistentDataType.INTEGER;

/** AE fixtures, the NI dagger and authorized Forge items use separate slot sources. */
record Gear(String id,Sample sample,SlotReport slots,boolean fresh) {
    static final String DAGGER="ni:iron_dagger", MODEL="ce:weapons:iron_dagger", RULE="M4";
    static boolean pilot(ExternalIds external,String material,int amount) {
        return amount==1 && material.equals("TRIDENT") && external.failed().isEmpty()
                && (external.ids().equals(List.of(DAGGER)) || external.ids().equals(List.of(DAGGER,MODEL)));
    }
    static boolean protectedItem(ItemStack item) {
        if (SlotReport.hasForeignSlots(item.getPersistentDataContainer())) return true;
        if (item.getType()!=Material.TRIDENT && item.getType()!=Material.IRON_SWORD) return false;
        var identity=ExternalIds.read(item);
        return identity.ids().contains(DAGGER) || identity.ids().contains(ForgeSlots.SWORD)
                || !identity.failed().isEmpty() && item.getType()==Material.TRIDENT;
    }
    static Gear read(ItemStack item) {
        if (InputSlots.empty(item)) throw new IllegalArgumentException("请放入装备");
        var p=item.getPersistentDataContainer();
        if (SlotData.tagged(p)) {
            var ae=SampleItems.read(item);
            return new Gear(EquipmentRules.id(ae.sample()),ae.sample(),ae.slots(),false);
        }
        var config=ConfigSet.gear();
        var external=ExternalIds.read(item);
        if (ForgeSlots.applies(config,external,p)) {
            String id=ForgeSlots.identity(config,external,item.getType().name(),item.getAmount());
            var source=ForgeSlots.read(id,p,item.getEnchantments().size());
            if (!ForgeSlots.writable(config,id)) throw new IllegalArgumentException(id+" 当前仅支持查看锻造槽位");
            return new Gear(id,null,source.report(),false);
        }
        if (!config.daggerEnabled || !pilot(external,item.getType().name(),item.getAmount())
                || BookCodec.marked(p) || SlotReport.hasForeignSlots(p))
            throw new IllegalArgumentException("请放入受支持的测试装备、铁制匕首或锻造璀璨星辰");
        config.profile(DAGGER);
        int used=item.getEnchantments().size();
        if (!SlotReport.hasFixedFields(p))
            return new Gear(DAGGER,null,new SlotReport(DAGGER,RULE,config.base,config.cap,0,used,"首次成功后固化"),true);
        var report=SlotReport.read(p,used);
        if (report.base()<0 || !DAGGER.equals(report.source()) || !RULE.equals(report.rule()) ||
                report.cap()>7 || report.cap()-report.base()>1)
            throw new IllegalArgumentException("铁制匕首槽位档案异常");
        return new Gear(DAGGER,null,report,false);
    }
    Sample.Kind kind() { return sample==null?Sample.Kind.SWORD:sample.kind; }
    boolean forged() { return ForgeSlots.SWORD.equals(id); }
    String title() { return forged()?ConfigSet.gear().forge.get(id).name():sample==null?"NI 铁制匕首":sample.title(); }
    SlotPolicy policy() {
        if (sample!=null) return SampleItems.policy(sample);
        var blank=ItemStack.of(forged()?Material.IRON_SWORD:Material.TRIDENT);
        return ConfigSet.gear().policy(id,k->SampleItems.enchant(k).canEnchantItem(blank),
                (a,b)->SampleItems.enchant(a).conflictsWith(SampleItems.enchant(b)));
    }
    static ItemStack prepare(ItemStack original,SlotPolicy.Change change) {
        var gear=read(original);
        if (gear.sample!=null) return SampleItems.prepare(original,change);
        var plan=gear.policy().predict(gear.slots,SampleItems.levels(original),change);
        var candidate=copy(original);
        var stamp=gear.forged()?ForgeSlots.read(gear.id,original.getPersistentDataContainer(),gear.slots.used()):null;
        if ((gear.fresh || change.operation()==SlotPolicy.Operation.EXPAND) && !candidate.editPersistentDataContainer(p->{
            if (gear.fresh) SlotData.initialize(p,RULE,DAGGER,gear.slots.base(),gear.slots.cap());
            if (change.operation()==SlotPolicy.Operation.EXPAND) {
                if (stamp!=null) stamp.expand(p,plan.extra());
                else p.set(key("extra_slots"),INTEGER,plan.extra());
            }
        })) throw new IllegalStateException("无法保存槽位");
        switch (change.operation()) {
            case PUT -> candidate.editMeta(meta->meta.addEnchant(SampleItems.enchant(change.key()),change.level(),false));
            case REMOVE -> candidate.removeEnchantment(SampleItems.enchant(change.key()));
            case EXPAND -> { }
        }
        var after=copy(candidate);
        var stored=read(after);
        if (stamp!=null) {
            var current=ForgeSlots.read(gear.id,after.getPersistentDataContainer(),stored.slots.used());
            if (!current.report().rule().equals(stamp.report().rule())
                    || current.extraPresent()!=(stamp.extraPresent() || change.operation()==SlotPolicy.Operation.EXPAND))
                throw new IllegalStateException("Forge 规则或拓展字段不一致");
        }
        if (stored.fresh || !stored.id.equals(gear.id) || stored.slots.extra()!=plan.extra()
                || stored.slots.base()!=gear.slots.base() || stored.slots.cap()!=gear.slots.cap()
                || !SampleItems.levels(after).equals(plan.levels())
                || !ExternalIds.read(original).equals(ExternalIds.read(after)))
            throw new IllegalStateException("装备身份或结果不一致");
        // Revert only our intended differences on a detached copy and compare all original components.
        var proof=copy(after);
        proof.editPersistentDataContainer(p->{
            if (gear.fresh) for (String field:List.of("fixed_rule","fixed_schema","fixed_source","fixed_base","fixed_cap"))
                p.remove(key(field));
            if (original.getPersistentDataContainer().has(key("extra_slots")))
                p.set(key("extra_slots"),INTEGER,gear.slots.extra());
            else p.remove(key("extra_slots"));
        });
        if (!proof.matchesWithoutData(original,Set.of(io.papermc.paper.datacomponent.DataComponentTypes.ENCHANTMENTS))) throw new IllegalArgumentException("装备其他数据出现变化，取消操作");
        return after;
    }
    private static ItemStack copy(ItemStack input) {
        var detached=ItemStack.deserializeBytes(input.serializeAsBytes());
        if (!input.equals(detached)) throw new IllegalArgumentException("装备序列化不一致");
        return detached;
    }
}
