package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.random.RandomGenerator;

record WorkshopRules(int money, int points, int low, int high, int step, int floor,int maxDust) {
    WorkshopRules(int money,int points,int low,int high,int step,int floor) {
        this(money,points,low,high,step,floor,5);
    }
    WorkshopRules {
        if (maxDust<0 || maxDust>255) throw new IllegalArgumentException("workshop.yml dust-max-uses 需为 0 至 255");
        if (money<1 || money>1000000 || points<1 || points>1000000 || low<0 || high>10000 || low>high
                || step<1 || step>10000 || floor<0 || floor>10000)
            throw new IllegalArgumentException("workshop.yml 费用需为 1 至 1000000，风险与降幅需在万分位范围内");
    }
    static WorkshopRules load(Path path) throws IOException {
        if (!(Settings.parse(path) instanceof Map<?,?> map)
                || !Set.of("money-per-level","points-per-level","removed-failure-bp","dust-reduce-bp","dust-floor-bp","dust-max-uses").containsAll(map.keySet())
                || !(map.get("removed-failure-bp") instanceof List<?> risk) || risk.size()!=2
                || !(risk.get(0) instanceof Integer a) || !(risk.get(1) instanceof Integer b)
                || !(map.get("money-per-level") instanceof Integer m) || !(map.get("points-per-level") instanceof Integer p)
                || !(map.get("dust-reduce-bp") instanceof Integer d) || !(map.get("dust-floor-bp") instanceof Integer f))
            throw new IllegalArgumentException("workshop.yml 缺少字段或不是整数");
        return new WorkshopRules(m,p,a,b,d,f,map.containsKey("dust-max-uses")?
                (map.get("dust-max-uses") instanceof Integer v?v:-1):5);
    }

    MagicBook reduce(MagicBook b,int wanted) {
        ConfigSet.gear().checkBook(b);
        int use=Math.min(wanted,Math.min(maxDust-b.dustUsed(),Math.ceilDiv(b.failureBp()-floor,step)));
        if (use<=0) throw new IllegalArgumentException(ConfigSet.text("dust-limit"));
        return new MagicBook(b.category(),b.key(),b.level(),Math.max(floor,b.failureBp()-use*step),b.dustUsed()+use);
    }
    static MagicBook merge(List<MagicBook> books) {
        if (books.size()!=3) throw new IllegalArgumentException(ConfigSet.text("merge-count"));
        MagicBook first=books.getFirst();
        int sum=0,used=0;
        for (var b:books) {
            ConfigSet.gear().checkBook(b);
            if (first.category()!=b.category() || !first.key().equals(b.key()) || first.level()!=b.level())
                throw new IllegalArgumentException(ConfigSet.text("merge-mismatch"));
            sum+=b.failureBp();
            used=Math.max(used,b.dustUsed());
        }
        if (first.level()>=ConfigSet.gear().max(first.category(),first.key())) throw new IllegalArgumentException(ConfigSet.text("merge-limit"));
        return new MagicBook(first.category(),first.key(),first.level()+1,(sum+1)/3,used);
    }
    static Map<Integer,Integer> countInputs(List<Integer> selected,Map<Integer,Integer> available) {
        var count=new TreeMap<Integer,Integer>();
        for (int slot:selected) if (count.merge(slot,1,Integer::sum)>available.getOrDefault(slot,0))
            throw new IllegalArgumentException(ConfigSet.text("insufficient-stack"));
        return count;
    }
    record Removal(Category category,Map<String,Integer> levels,int cost,int xp) {
        Removal { levels=Collections.unmodifiableMap(new TreeMap<>(levels)); }
        List<MagicBook> returns(int low,int high,RandomGenerator random) {
            return levels.entrySet().stream().map(e->new MagicBook(category,e.getKey(),Math.max(1,e.getValue()-1),
                    random.nextInt(low,high+1),0)).toList();
        }
    }
    static boolean removable(Category c,String key,int level) {
        return ConfigSet.gear().canReturn(c,key,level);
    }
    Removal removal(Category cat,Map<String,Integer> actual,Set<String> selected) {
        if (selected.isEmpty()) throw new IllegalArgumentException(ConfigSet.text("empty-selection"));
        var levels=new TreeMap<String,Integer>();
        int sum=0;
        for (var key:selected) {
            int n=actual.getOrDefault(key,0);
            if (!removable(cat,key,n)) throw new IllegalArgumentException(ConfigSet.text("invalid-return"));
            levels.put(key,n);
            sum+=n;
        }
        return new Removal(cat,levels,Math.multiplyExact(sum,money),Math.multiplyExact(sum,points));
    }
    static List<SlotPolicy.Change> upgrades(SlotPolicy policy,SlotReport slots,Map<String,Integer> levels) {
        var options=new ArrayList<SlotPolicy.Change>();
        new TreeMap<>(levels).forEach((key,n)->{
            var change=new SlotPolicy.Change(SlotPolicy.Operation.PUT,key,n+1);
            try { policy.predict(slots,levels,change); options.add(change); }
            catch (IllegalArgumentException ignored) { /* Exclude capped, locked or incompatible options. */ }
        });
        if (options.isEmpty()) throw new IllegalArgumentException(ConfigSet.text("no-upgrade"));
        return List.copyOf(options);
    }
}
