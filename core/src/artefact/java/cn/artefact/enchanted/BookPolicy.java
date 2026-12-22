package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.random.RandomGenerator;

record BookPolicy(int low, int high, List<Price> prices, Map<Category,List<Entry>> pools) {
    record Entry(String key, int weight, int max) {}
    record Price(int levels, int shelves, int cost) {
        Price {
            if (cost < 1 || cost > 64 || levels < cost || levels > 1000 || shelves < 0 || shelves > 15)
                throw new IllegalArgumentException("books.yml 门槛必须覆盖费用，书架为 0 至 15，费用为 1 至 64");
        }
        void check(int level, int nearby) {
            if (level < levels) throw new IllegalArgumentException("需要等级 " + levels);
            if (nearby < shelves) throw new IllegalArgumentException("需要有效书架 " + shelves);
        }
    }
    record Offer(MagicBook book, Price price) {
        String encode() { return book.encode()+","+price.levels+","+price.shelves+","+price.cost; }
        static Offer decode(String value) {
            String[] fields = value.split(",",-1);
            if (fields.length != 4) throw new IllegalArgumentException("候选快照损坏");
            return new Offer(MagicBook.decodeStored(fields[0]),new Price(Integer.parseInt(fields[1]),
                    Integer.parseInt(fields[2]),Integer.parseInt(fields[3])));
        }
    }

    BookPolicy {
        if (low < 0 || high > 10000 || low > high) throw new IllegalArgumentException("books.yml failure-bp 区间错误");
        prices = List.copyOf(prices);
        var copy = new EnumMap<Category,List<Entry>>(Category.class);
        pools.forEach((k,v) -> copy.put(k,List.copyOf(v)));
        pools = Map.copyOf(copy);
    }

    private static int number(Object o, String key) {
        if (o instanceof Integer i) return i;
        throw new IllegalArgumentException("books.yml " + key + " 需要整数");
    }
    private static int[] array(Map<?,?> map, String key, int size) {
        if (!(map.get(key) instanceof List<?> list) || list.size()!=size)
            throw new IllegalArgumentException("books.yml " + key + " 需要 " + size + " 项");
        return list.stream().mapToInt(v -> number(v,key)).toArray();
    }
    static BookPolicy load(Path path) throws IOException {
        return load(path,ConfigSet.gear());
    }
    static BookPolicy load(Path path,EquipmentRules gear) throws IOException {
        if (!(Settings.parse(path) instanceof Map<?,?> map)
                || !Set.of("failure-bp","minimum-levels","bookshelves","costs","pools","draw-max-level").containsAll(map.keySet())
                || !(map.get("pools") instanceof Map<?,?> groups)
                || !Set.of("melee","helmet","pickaxe","chestplate").containsAll(groups.keySet()))
            throw new IllegalArgumentException("books.yml 缺少配置或分类错误");
        int maxLevel=map.containsKey("draw-max-level")?number(map.get("draw-max-level"),"draw-max-level"):2;
        if (maxLevel<1 || maxLevel>255) throw new IllegalArgumentException("books.yml draw-max-level 需为 1 至 255");
        int[] risk = array(map,"failure-bp",2), levels = array(map,"minimum-levels",3),
                shelves = array(map,"bookshelves",3), costs = array(map,"costs",3);
        var prices = new ArrayList<Price>();
        for (int i=0;i<3;i++) prices.add(new Price(levels[i],shelves[i],costs[i]));
        var pools = new EnumMap<Category,List<Entry>>(Category.class);
        for (var category : Category.values()) {
            String prefix = "books.yml pools."+category.id();
            // M2 books.yml keeps its three original pools.
            Object configured=category==Category.CHESTPLATE && !groups.containsKey(category.id())
                    ? YamlNode.bundled("books.yml").child("pools").map().get("chestplate") : groups.get(category.id());
            if (!(configured instanceof Map<?,?> group) || group.isEmpty())
                throw new IllegalArgumentException(prefix + " 为空或缺失");
            var entries = new ArrayList<Entry>();
            group.forEach((k,v) -> {
                int weight = number(v,prefix+"."+k);
                if (!(k instanceof String key) || gear.max(category,key)==0 || weight<1 || weight>1000000)
                    throw new IllegalArgumentException(prefix+"."+k+" 非法魔咒或权重");
                if (!gear.locked.contains(key)) entries.add(new Entry(key,weight,Math.min(maxLevel,gear.max(category,key))));
            });
            if (entries.isEmpty()) throw new IllegalArgumentException(prefix+" 没有可抽取的魔咒");
            pools.put(category,entries);
        }
        return new BookPolicy(risk[0],risk[1],prices,pools);
    }

    void checkRegistry() {
        pools.forEach((category, entries) -> {
            for (var e : entries) {
                var enchant = SampleItems.enchant(e.key);
                if (enchant.getMaxLevel()<e.max)
                    throw new IllegalArgumentException("books.yml pools."+category.id()+"."+e.key+" 注册表不适配");
            }
        });
    }

    List<Offer> draw(Category category, RandomGenerator rng) {
        var remaining = new ArrayList<>(pools.get(category));
        var result = new ArrayList<Offer>();
        for (Price price : prices) {
            if (remaining.isEmpty()) break;
            int r = rng.nextInt(remaining.stream().mapToInt(Entry::weight).sum());
            int i = 0;
            while ((r -= remaining.get(i).weight) >= 0) i++;
            Entry entry = remaining.remove(i);
            result.add(new Offer(new MagicBook(category,entry.key,rng.nextInt(1,entry.max+1),
                    rng.nextInt(low,high+1),0),price));
        }
        return List.copyOf(result);
    }

    // New weights alone never invalidate an existing offer.
    boolean valid(Category cat, List<Offer> offers) {
        if (offers.isEmpty() || offers.size()>3) return false;
        var seen = new HashSet<String>();
        for (int i=0;i<offers.size();i++) {
            var offer = offers.get(i);
            var b = offer.book;
            if (b.category()!=cat || !seen.add(b.key()) || b.failureBp()<low || b.failureBp()>high || b.dustUsed()!=0
                    || !offer.price.equals(prices.get(i)) || pools.get(cat).stream().noneMatch(
                    e -> e.key.equals(b.key()) && b.level()<=e.max)) return false;
        }
        return true;
    }
}
