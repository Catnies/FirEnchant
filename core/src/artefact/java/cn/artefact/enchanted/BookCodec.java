package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import io.papermc.paper.persistence.PersistentDataContainerView;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.persistence.PersistentDataContainer;
import static org.bukkit.persistence.PersistentDataType.*;
import static cn.artefact.enchanted.SlotReport.key;

record BookCodec(Type type, Category category, MagicBook book) {
    enum Type {
        BLANK(Material.BOOK), WRITTEN(Material.ENCHANTED_BOOK),
        RUNE(Material.PRISMARINE_SHARD), DUST(Material.PRISMARINE_CRYSTALS),
        UPGRADE(Material.AMETHYST_SHARD), EXPAND(Material.ECHO_SHARD), REVERSE(Material.BOOK), REBIRTH(Material.BOOK);
        final Material material;
        Type(Material material) { this.material = material; }
    }
    BookCodec {
        if (type==null || (type==Type.WRITTEN)!=(book!=null) || (type==Type.BLANK || type==Type.WRITTEN)!=(category!=null)
                || book!=null && book.category()!=category) throw new IllegalArgumentException("物品类别错误");
    }
    static BookCodec written(MagicBook b) { return new BookCodec(Type.WRITTEN,b.category(),b); }
    static BookCodec blank(Category c) { return new BookCodec(Type.BLANK,c,null); }
    static final BookCodec RUNE = new BookCodec(Type.RUNE,null,null);
    static final BookCodec DUST = new BookCodec(Type.DUST,null,null);
    static BookCodec token(Type t) { return new BookCodec(t,null,null); }
    private static final List<String> DETAILS = List.of("enchantment_key","level","failure_bp","dust_used");

    static boolean marked(PersistentDataContainerView p) {
        return p.has(key("item_type")) || p.has(key("schema")) || p.has(key("category"))
                || DETAILS.stream().anyMatch(k -> p.has(key(k)));
    }
    void write(PersistentDataContainer p) {
        p.set(key("item_type"),STRING,type.name());
        p.set(key("schema"),INTEGER,1);
        if (category!=null) p.set(key("category"),STRING,category.id());
        if (book!=null) {
            p.set(key("enchantment_key"),STRING,"minecraft:"+book.key());
            p.set(key("level"),INTEGER,book.level());
            p.set(key("failure_bp"),INTEGER,book.failureBp());
            p.set(key("dust_used"),INTEGER,book.dustUsed());
        }
    }
    static BookCodec decode(PersistentDataContainerView p, String material) {
        try {
            if (!Integer.valueOf(1).equals(p.get(key("schema"),INTEGER)) || SlotData.tagged(p)
                    || SlotReport.hasFixedFields(p) || SlotReport.hasForeignSlots(p)) throw new IllegalArgumentException();
            var type = Type.valueOf(p.get(key("item_type"),STRING));
            if (!ConfigSet.style().accepts(type,material)) throw new IllegalArgumentException();
            var cat = p.has(key("category")) ? Category.parse(p.get(key("category"),STRING)) : null;
            if (type!=Type.WRITTEN) {
                if (DETAILS.stream().anyMatch(k -> p.has(key(k)))) throw new IllegalArgumentException();
                return new BookCodec(type,cat,null);
            }
            String id = p.get(key("enchantment_key"),STRING);
            if (!id.startsWith("minecraft:")) throw new IllegalArgumentException();
            return written(new MagicBook(cat,id.substring(10),p.get(key("level"),INTEGER),
                    p.get(key("failure_bp"),INTEGER),p.get(key("dust_used"),INTEGER)));
        } catch (IllegalArgumentException | NullPointerException | ClassCastException e) {
            throw new IllegalArgumentException("非 AE 分类书或耗材，或档案不完整");
        }
    }
    static BookCodec read(ItemStack item) {
        if (item==null || item.isEmpty() || !item.getEnchantments().isEmpty() || item.getAmount()>item.getMaxStackSize())
            throw new IllegalArgumentException("无效书本或耗材");
        ExternalIds.requireLocal(item);
        var result = decode(item.getPersistentDataContainer(),item.getType().name());
        if (result.book!=null) {
            var enchant = SampleItems.enchant(result.book.key());
            if (!(item.getItemMeta() instanceof EnchantmentStorageMeta meta)
                    || !meta.getStoredEnchants().equals(Map.of(enchant,result.book.level()))
                    || result.book.level()>enchant.getMaxLevel())
                throw new IllegalArgumentException("真实储存魔咒与书档案不符");
        }
        return result;
    }
    String title() { return ConfigSet.style().itemName(this); }
    ItemStack create() {
        if (book!=null) ConfigSet.gear().checkBook(book);
        var item = ItemStack.of(ConfigSet.style().items.get(type).material());
        if (!item.editMeta(meta -> {
            write(meta.getPersistentDataContainer());
            meta.displayName(Component.text(ConfigSet.style().prefix+title(), NamedTextColor.AQUA));
            if (book!=null) {
                meta.setMaxStackSize(ConfigSet.style().stack);
                ((EnchantmentStorageMeta)meta).addStoredEnchant(SampleItems.enchant(book.key()),book.level(),false);
                meta.lore(List.of(Component.text(book.dustStatus()),
                        Component.text(ConfigSet.text("desk-only"),NamedTextColor.GRAY)));
            }
        })) throw new IllegalStateException("制书失败");
        var copy = ItemStack.deserializeBytes(item.serializeAsBytes());
        if (!equals(read(copy)) || !Objects.equals(item,copy)) throw new IllegalStateException("耗材回读失败");
        return copy;
    }
    String give(PlayerInventory inv) {
        return give(inv,1);
    }
    String give(PlayerInventory inv,int count) {
        int slot = inv.firstEmpty();
        if (slot<0 || slot>=inv.getStorageContents().length) throw new IllegalArgumentException("请先清出一格");
        var item=create();
        if (count<1 || count>item.getMaxStackSize()) throw new IllegalArgumentException("无效测试数量");
        item.setAmount(count);
        inv.setItem(slot,item);
        return "已发放 "+title()+" × "+count;
    }
}
