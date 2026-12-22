package cn.artefact.enchanted;

import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import static cn.artefact.enchanted.SlotPolicy.Operation.*;

/** Local integration fixtures only. No path, binary or item supplied via commands. */
final class ForgeSamples {
    private static final Map<String,String> PINS=Map.of(
            "s03","c1d6702852f166a6656a42bb76aff36992fcc2b1f235abc143caf7e2f2ff64e8",
            "s04","a2495f2368b4d70e746999805007b2b2f429258398e64640b926430e1f37f36a");
    static final List<String> SPELLS=List.of("sharpness","unbreaking","looting","knockback","fire_aspect");
    static byte[] bytes(Path data,String name) {
        String pin=PINS.get(name);
        if (pin==null) throw new IllegalArgumentException("未知联调样品");
        var file=data.resolve("forge-samples").resolve(name.toUpperCase(Locale.ROOT)+".bin");
        try (var stream=Files.newInputStream(file)) {
            byte[] bytes=stream.readNBytes(4097);
            if (bytes.length>4096 || !pin.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))))
                throw new IllegalArgumentException(name+" 样品校验失败");
            return bytes;
        } catch (IOException ex) { throw new IllegalArgumentException("缺少联调样品 "+file.getFileName(),ex); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private static ItemStack sample(Path data,String name) {
        var item=ItemStack.deserializeBytes(bytes(data,name));
        int base=name.equals("s03")?3:4;
        var gear=Gear.read(item);
        if (!gear.forged() || !gear.slots().rule().equals("W1") || gear.slots().base()!=base
                || gear.slots().cap()!=base+1 || gear.slots().used()!=0
                || item.getPersistentDataContainer().has(ForgeSlots.EXTRA))
            throw new IllegalArgumentException(name+" 样品读数异常");
        return item;
    }

    // Run on copies on the primary thread when the local test server starts. No player or payment.
    static void verify(Path data,String name) {
        var baseline=sample(data,name);
        var item=baseline;
        int base=Gear.read(baseline).slots().base();
        for (int i=0;i<base;i++) item=Gear.prepare(item,new SlotPolicy.Change(PUT,SPELLS.get(i),1));
        var extra=new SlotPolicy.Change(PUT,SPELLS.get(base),1);
        var expand=new SlotPolicy.Change(EXPAND,"",0);
        reject(item,extra);
        item=Gear.prepare(item,new SlotPolicy.Change(PUT,"sharpness",2));
        if (item.getPersistentDataContainer().has(ForgeSlots.EXTRA)) throw new IllegalStateException("升阶不应补写 E");
        item=Gear.prepare(item,expand);
        reject(item,expand);
        item=Gear.prepare(item,extra);
        if (Gear.read(item).slots().used()!=base+1) throw new IllegalStateException("填槽失败");
        item=Gear.prepare(item,new SlotPolicy.Change(REMOVE,"sharpness",0));
        var report=Gear.read(item).slots();
        if (report.used()!=base || report.extra()!=1 || !baseline.equals(sample(data,name)))
            throw new IllegalStateException("样品原件或容量发生异常变化");
    }
    private static void reject(ItemStack item,SlotPolicy.Change change) {
        try { Gear.prepare(item,change); }
        catch (IllegalArgumentException expected) { return; }
        throw new IllegalStateException("未拦截越界操作 "+change);
    }

    static String give(PlayerInventory inv,String name,Path dir) {
        var output=new ArrayList<ItemStack>();
        if (name.equals("books")) {
            for (String key:SPELLS) output.add(book(key,1));
            output.add(book("sharpness",2));
            output.add(BookCodec.token(BookCodec.Type.EXPAND).create());
        } else output.add(sample(dir,name));
        var free=new ArrayList<Integer>();
        for (int i=0;i<36;i++) if (InputSlots.empty(inv.getItem(i))) free.add(i);
        if (free.size()<output.size()) throw new IllegalArgumentException("请留出 "+output.size()+" 个背包空格");
        for (int i=0;i<output.size();i++) inv.setItem(free.get(i),output.get(i));
        return name.equals("books")?"已发放六本必成书和一枚拓展符文":"已发放 "+name.toUpperCase(Locale.ROOT)+" · "+Gear.read(output.getFirst()).slots().describe();
    }
    private static ItemStack book(String key,int level) {
        return BookCodec.written(new MagicBook(MagicBook.Category.MELEE,key,level,0,0)).create();
    }
    private ForgeSamples() {}
}
