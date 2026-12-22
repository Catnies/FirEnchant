package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Result;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A prediction, held only on the server thread. No preview ever owns a player's item. */
final class InventoryPlan {
    record Source(int slot, ItemStack stack) {
        Source {
            if (slot<InputSlots.OFFSET || slot>=InputSlots.OFFSET+54 || empty(stack)) throw new IllegalArgumentException("请放入实物");
            stack=copy(stack);
        }
    }
    private final StationMenu menu;
    private ItemStack get(Player p,int index) {
        return index<InputSlots.OFFSET?p.getInventory().getItem(index):menu.input(index-InputSlots.OFFSET);
    }
    private void set(Player p,int index,ItemStack value) {
        if (index<InputSlots.OFFSET) p.getInventory().setItem(index,value);
        else menu.setInput(index-InputSlots.OFFSET,value);
    }
    private final Map<Integer,ItemStack> before = new TreeMap<>();
    private final Map<Result,Map<Integer,ItemStack>> changes = new EnumMap<>(Result.class);
    private final int level;
    private final float progress;
    private final int cost;
    final MagicBook book;
    final boolean protection;
    Result fixed;
    int money,points,oldPoints;
    String detail="";

    private InventoryPlan(Player player, StationMenu menu, MagicBook book, int cost, boolean protection, Source... sources) {
        this.menu=menu;
        this.book=book;
        this.cost=cost;
        this.protection=protection;
        level=player.getLevel();
        progress=player.getExp();
        for (var source:sources) if (source!=null) {
            if (before.put(source.slot,source.stack)!=null) throw new IllegalArgumentException("输入格重复");
        }
        check(player);
    }

    private static boolean empty(ItemStack item) { return item==null || item.isEmpty(); }
    private static ItemStack copy(ItemStack item) {
        return empty(item)?null:ItemStack.deserializeBytes(item.serializeAsBytes());
    }
    private static ItemStack less(ItemStack item, int count) {
        if (count<=0 || count>item.getAmount()) throw new IllegalArgumentException("数量不足");
        return count==item.getAmount() ? null : item.asQuantity(item.getAmount()-count);
    }
    private static int free(Player p) {
        int slot=p.getInventory().firstEmpty();
        if (slot<0 || slot>=36) throw new IllegalArgumentException("背包已满，请先留出一格");
        return slot;
    }

    static Map<Integer,Integer> payment(int[] slots, int cost) {
        return payment(slots,cost,"普通青金石不足");
    }
    private static Map<Integer,Integer> payment(int[] slots,int cost,String error) {
        var taken=new TreeMap<Integer,Integer>();
        for (int i=0; i<slots.length && cost>0; i++) {
            int n=Math.min(slots[i],cost);
            if (n>0) { taken.put(i,n); cost-=n; }
        }
        if (cost!=0) throw new IllegalArgumentException(error);
        return taken;
    }

    static InventoryPlan draw(Player p, StationMenu m, Source blank, BookPolicy.Offer offer, int shelves) {
        if (blank==null || !BookCodec.blank(offer.book().category()).equals(BookCodec.read(blank.stack)))
            throw new IllegalArgumentException("请选择对应的空白分类书");
        offer.price().check(p.getLevel(),shelves);
        int cost=offer.price().cost();
        var plan=new InventoryPlan(p,m,offer.book(),cost,false,blank);
        int target=blank.stack.getAmount()==1?blank.slot:free(p);
        if (target!=blank.slot) plan.before.put(target,null);
        var after=new TreeMap<Integer,ItemStack>();
        after.put(blank.slot,less(blank.stack,1));
        var contents=p.getInventory().getStorageContents();
        int[] counts=new int[contents.length];
        var lapis=ItemStack.of(Material.LAPIS_LAZULI);
        for (int i=0;i<counts.length;i++) {
            if (!empty(contents[i]) && lapis.isSimilar(contents[i])) counts[i]=contents[i].getAmount();
        }
        payment(counts,cost).forEach((slot,take)-> {
            plan.before.put(slot,copy(contents[slot]));
            after.put(slot,less(contents[slot],take));
        });
        after.put(target,BookCodec.written(plan.book).create());
        plan.changes.put(Result.DRAW,after);
        return plan.withReturns(p);
    }

    static ItemStack preview(Source gear, MagicBook book) {
        if (gear==null || book==null) throw new IllegalArgumentException("请选择装备和分类成书");
        var kind=Gear.read(gear.stack).kind();
        return Gear.prepare(gear.stack,book.inscription(kind));
    }

    static InventoryPlan inscribe(Player p, StationMenu m, Source gear, Source written, Source rune) {
        if (gear==null || written==null) throw new IllegalArgumentException("请先选择装备和成书");
        var book=BookCodec.read(written.stack).book();
        if (book==null || rune!=null && !BookCodec.RUNE.equals(BookCodec.read(rune.stack)))
            throw new IllegalArgumentException("需要成书或保护符文");
        var plan=new InventoryPlan(p,m,book,0,rune!=null,gear,written,rune);
        ItemStack upgraded=preview(gear,book);
        for (Result branch : List.of(Result.SUCCESS,rune==null ? Result.FAILED : Result.PROTECTED)) {
            var edits=new TreeMap<Integer,ItemStack>();
            if (branch.replaceGear) edits.put(gear.slot,upgraded);
            if (branch.consumeBook) edits.put(written.slot,less(written.stack,1));
            if (branch.consumeRune) edits.put(rune.slot,less(rune.stack,1));
            if (branch.returnDust) {
                int slot=written.stack.getAmount()==1 ? written.slot : free(p);
                if (slot!=written.slot) plan.before.put(slot,null);
                edits.put(slot,BookCodec.DUST.create());
            }
            plan.changes.put(branch,edits);
        }
        return plan.withReturns(p);
    }

    static InventoryPlan prepareWorkshop(Player p,StationMenu m,boolean commit) {
        var w=m.workshop;
        Result action=w.action;
        var rules=m.rules;
        var random=java.util.concurrent.ThreadLocalRandom.current();
        var edits=new TreeMap<Integer,ItemStack>();
        var plan=new InventoryPlan(p,m,w.product(m),0,false,m.gear,m.book,m.rune);
        plan.fixed=action;
        plan.changes.put(action,edits);
        switch (action) {
            case REDUCE -> {
                var old=BookCodec.read(m.book.stack).book();
                int count=plan.book.dustUsed()-old.dustUsed();
                if (m.rune==null || !BookCodec.DUST.equals(BookCodec.read(m.rune.stack)))
                    throw new IllegalArgumentException("请选择魔咒尘");
                edits.put(m.rune.slot,less(m.rune.stack,count));
                edits.put(m.book.slot,less(m.book.stack,1));
                plan.output(p,edits);
            }
            case MERGE -> {
                var counts=w.counts();
                for (Source s:w.copies) {
                    var prev=plan.before.putIfAbsent(s.slot,s.stack);
                    if (prev!=null && !same(prev,s.stack)) throw new IllegalArgumentException("原书已变化");
                    edits.put(s.slot,less(s.stack,counts.get(s.slot)));
                }
                plan.output(p,edits);
            }
            case UPGRADE, EXPAND -> {
                var expected=action==Result.UPGRADE?BookCodec.Type.UPGRADE:BookCodec.Type.EXPAND;
                if (m.gear==null || m.rune==null || BookCodec.read(m.rune.stack).type()!=expected)
                    throw new IllegalArgumentException("请选择装备与对应符文");
                var options=w.options(m);
                int i=commit?random.nextInt(options.size()):0;
                var change=options.get(i);
                plan.detail="selected="+i+"/"+options.size()+" "+change;
                edits.put(m.gear.slot,Gear.prepare(m.gear.stack,change));
                edits.put(m.rune.slot,less(m.rune.stack,1));
            }
            case REVERSE, REBIRTH -> {
                var expected=action==Result.REVERSE?BookCodec.Type.REVERSE:BookCodec.Type.REBIRTH;
                if (m.book==null || BookCodec.read(m.book.stack).type()!=expected)
                    throw new IllegalArgumentException("请选择对应道具");
                edits.put(m.book.slot,less(m.book.stack,1));
                if (action==Result.REVERSE) {
                    plan.output(p,edits);
                    plan.detail="draw="+w.last.operation();
                } else {
                    if (m.round==null || m.round.refreshed() || m.round.offers().isEmpty())
                        throw new IllegalArgumentException("请重新选择可刷新的类别");
                    plan.detail="category="+m.round.category().id()+" round="+m.round.number();
                }
            }
            case EXTRACT -> {
                var fee=w.fee(m);
                plan.money=fee.cost();
                plan.points=fee.xp();
                plan.oldPoints=p.calculateTotalExperiencePoints();
                if (plan.oldPoints<plan.points) throw new IllegalArgumentException("经验不足，需要 "+plan.points+" 点");
                var contents=p.getInventory().getStorageContents();
                var plain=ItemStack.of(Material.BOOK);
                int[] books=new int[contents.length];
                var space=new ArrayList<Integer>();
                for (int i=0;i<books.length;i++) {
                    if (empty(contents[i])) space.add(i);
                    else if (plain.isSimilar(contents[i])) books[i]=contents[i].getAmount();
                }
                int n=fee.levels().size();
                payment(books,n,"普通书不足，需要 "+n+" 本").forEach((slot,count)->{
                    plan.before.put(slot,copy(contents[slot]));
                    edits.put(slot,less(contents[slot],count));
                    if (empty(edits.get(slot))) space.add(slot);
                });
                if (space.size()<n) throw new IllegalArgumentException("背包空间不足，请为返书和装备留出位置");
                var gear=m.gear.stack;
                for (String key:fee.levels().keySet())
                    gear=Gear.prepare(gear,new SlotPolicy.Change(SlotPolicy.Operation.REMOVE,key,0));
                edits.put(m.gear.slot,gear);
                var returns=fee.returns(rules.low(),commit?rules.high():rules.low(),random);
                plan.detail="remove="+fee.levels()+" returns="+returns.stream().map(MagicBook::encode).toList();
                for (int i=0;i<n;i++) {
                    if (!plan.before.containsKey(space.get(i))) plan.before.put(space.get(i),null);
                    edits.put(space.get(i),BookCodec.written(returns.get(i)).create());
                }
            }
            default -> throw new IllegalArgumentException("无效操作");
        }
        return plan.withReturns(p);
    }

    // Compute the actual destination of every remaining stack before reserving a trade.
    // All possible inscription outcomes must fit, so a full inventory cannot reveal a roll.
    private InventoryPlan withReturns(Player p) {
        var storage=p.getInventory().getStorageContents();
        for (int cell:InputSlots.cells(menu.site.table())) {
            int index=InputSlots.OFFSET+cell;
            if (!before.containsKey(index)) before.put(index,copy(menu.input(cell)));
        }
        for (var edits:changes.values()) {
            for (int cell:InputSlots.cells(menu.site.table())) {
                int index=InputSlots.OFFSET+cell;
                var stack=edits.getOrDefault(index,before.get(index));
                if (!empty(stack)) {
                    int left=stack.getAmount();
                    for (int pass=0;pass<2 && left>0;pass++) for (int i=0;i<storage.length && left>0;i++) {
                        var dest=edits.getOrDefault(i,storage[i]);
                        if (pass==0 ? empty(dest) || !dest.isSimilar(stack) : !empty(dest)) continue;
                        int n=empty(dest)?0:dest.getAmount();
                        int amount=InputSlots.transfer(left,n,stack.getMaxStackSize());
                        if (amount==0) continue;
                        if (!before.containsKey(i)) before.put(i,copy(storage[i]));
                        edits.put(i,stack.asQuantity(n+amount));
                        left-=amount;
                    }
                    if (left>0) throw new IllegalArgumentException("请为成品和剩余材料留出背包空间");
                }
                edits.put(index,null);
            }
        }
        check(p);
        return this;
    }
    private void output(Player p,Map<Integer,ItemStack> edits) {
        int slot=edits.entrySet().stream().filter(e->empty(e.getValue())).mapToInt(Map.Entry::getKey)
                .findFirst().orElseGet(()->free(p));
        if (!before.containsKey(slot)) before.put(slot,null);
        edits.put(slot,BookCodec.written(book).create());
    }

    // Only restore this transaction's known writes. Never overwrite an unrelated third state.
    boolean restoreExtraction(Player p) {
        if (fixed!=Result.EXTRACT || !p.isOnline()) return false;
        var edits=changes.get(fixed);
        int now=p.calculateTotalExperiencePoints();
        if (now!=oldPoints && now!=oldPoints-points) return false;
        for (var e:before.entrySet()) {
            var current=get(p,e.getKey());
            if (!same(e.getValue(),current) && !same(edits.get(e.getKey()),current)) return false;
        }
        for (var e:before.entrySet()) {
            var current=get(p,e.getKey());
            if (same(e.getValue(),current)) continue;
            if (!same(edits.get(e.getKey()),current)) return false;
            set(p,e.getKey(),copy(e.getValue()));
        }
        if (now!=oldPoints) p.setExperienceLevelAndProgress(oldPoints);
        check(p);
        return true;
    }
    private static boolean same(ItemStack expected,ItemStack actual) {
        return empty(expected) ? empty(actual) : expected.equals(actual);
    }
    void check(Player p) {
        if (points>0 && p.calculateTotalExperiencePoints()!=oldPoints) throw new IllegalArgumentException("经验点已变化");
        if (cost>0 && (level!=p.getLevel() || progress!=p.getExp())) throw new IllegalArgumentException("经验已变化");
        before.forEach((slot,expected) -> {
            if (!same(expected,get(p,slot))) throw new IllegalArgumentException("输入物品已变化，请重新放入");
        });
    }
    private static String digest(ItemStack item) {
        if (empty(item)) return "-";
        try {
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(item.serializeAsBytes());
            return item.getType().name()+"x"+item.getAmount()+"@"+HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    String summary(Result result) {
        var edits=changes.get(result);
        var diff=new StringBuilder(detail+" money="+money+" "+(points>0?"points "+oldPoints+"->"+(oldPoints-points):
                "levels "+level+"->"+(level-cost)+" xp="+progress));
        before.forEach((slot,item)->diff.append(" | ").append(slot).append(" ").append(digest(item))
                .append("->").append(digest(edits.getOrDefault(slot,item))));
        return diff.toString();
    }

    /** After the first write, any failure is ambiguous. Never retry or overwrite the entire inventory. */
    void apply(Player p,Result result) {
        var edits=changes.get(result);
        if (points>0) {
            p.setExperienceLevelAndProgress(oldPoints-points);
            if (p.calculateTotalExperiencePoints()!=oldPoints-points) throw new IllegalStateException("经验点扣除结果异常");
        }
        if (cost>0) {
            p.giveExpLevels(-cost);
            if (p.getLevel()!=level-cost) throw new IllegalStateException("经验扣除结果异常");
        }
        for (var edit:new TreeMap<>(edits).descendingMap().entrySet()) {
            int slot=edit.getKey();
            if (!same(before.get(slot),get(p,slot))) throw new IllegalStateException("写入中背包变化");
            set(p,slot,copy(edit.getValue()));
        }
        before.forEach((slot,old)-> {
            if (!same(edits.getOrDefault(slot,old),get(p,slot)))
                throw new IllegalStateException("第 "+slot+" 格回读不符");
        });
    }
}
