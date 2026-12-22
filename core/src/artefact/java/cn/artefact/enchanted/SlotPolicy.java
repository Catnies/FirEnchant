package cn.artefact.enchanted;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/** Predict the complete result without touching an item, including for a full or overfull item. */
final class SlotPolicy {
    enum Operation { PUT, REMOVE, EXPAND }
    record Change(Operation operation, String key, int level) {}
    record Result(Map<String, Integer> levels, int extra) {
        Result { levels = Map.copyOf(levels); }
    }

    private final Map<String,Integer> limits;
    private final Set<String> locked;
    private final BiPredicate<String,String> conflicts;
    private final Map<String,Integer> removable;
    private final boolean expandable;

    SlotPolicy(Map<String,Integer> limits, Set<String> locked, BiPredicate<String,String> conflicts) {
        this(limits,locked,conflicts,limits,true);
    }
    SlotPolicy(Map<String,Integer> limits,Set<String> locked,BiPredicate<String,String> conflicts,
               Map<String,Integer> removable,boolean expandable) {
        this.removable=Map.copyOf(removable);
        this.expandable=expandable;
        this.limits = Map.copyOf(limits);
        this.locked = Set.copyOf(locked);
        this.conflicts = conflicts;
    }

    Result predict(SlotReport slots, Map<String,Integer> actual, Change change) {
        if (slots.base() < 0 || actual.size() != slots.used())
            throw new IllegalArgumentException("档案无效或占用变化，请重新检查");
        var after = new LinkedHashMap<>(actual);
        String key = change.key();
        int extra = slots.extra();
        switch (change.operation()) {
            case PUT -> {
                if (!limits.containsKey(key)) throw new IllegalArgumentException(ConfigSet.text("unsupported")+key);
                if (slots.used() > slots.capacity()) throw new IllegalArgumentException(ConfigSet.text("overfull"));
                if (locked.contains(key)) throw new IllegalArgumentException(ConfigSet.text("locked"));
                if (change.level() <= actual.getOrDefault(key, 0))
                    throw new IllegalArgumentException(ConfigSet.text("higher"));
                after.put(key, change.level());
                if (after.size() > slots.capacity()) throw new IllegalArgumentException(ConfigSet.text("full"));
                validate(after);
            }
            case REMOVE -> {
                if (locked.contains(key) || !removable.containsKey(key) ||
                        actual.getOrDefault(key,0)>removable.get(key))
                    throw new IllegalArgumentException(ConfigSet.text("cant-remove"));
                if (after.remove(key) == null) throw new IllegalArgumentException(ConfigSet.text("absent"));
            }
            case EXPAND -> {
                if (!expandable) throw new IllegalArgumentException(ConfigSet.text("cant-expand"));
                if (slots.expandable() == 0) throw new IllegalArgumentException(ConfigSet.text("at-cap"));
                // For normal gear prove that the next slot can actually be used.
                // An overfull Forge item may regain capacity without losing a legacy enchantment.
                if (slots.used()<=slots.capacity() || !ForgeSlots.SWORD.equals(slots.source())) validate(actual);
                if (slots.used() <= slots.capacity()) {
                    if (!canReach(actual.keySet(), slots.capacity() + 1))
                        throw new IllegalArgumentException(ConfigSet.text("unreachable"));
                }
                extra++;
            }
        }
        return new Result(after, extra);
    }

    private boolean incompatible(String a, String b) {
        return !a.equals(b) && (conflicts.test(a,b) || conflicts.test(b,a));
    }

    void checkInitial(Map<String,Integer> levels) {
        for (String key:levels.keySet())
            if (locked.contains(key) && !Sample.LOCKED.contains(key))
                throw new IllegalArgumentException("样品预置魔咒已锁定");
        validate(levels);
    }

    private void validate(Map<String,Integer> levels) {
        for (var entry : levels.entrySet()) {
            String key = entry.getKey();
            if (locked.contains(key)) continue;
            Integer limit = limits.get(key);
            if (limit == null) throw new IllegalArgumentException(ConfigSet.text("forbidden") + key);
            if (entry.getValue() < 1 || entry.getValue() > limit)
                throw new IllegalArgumentException(key + " 允许等级为 1 至 " + limit);
            for (String other : levels.keySet())
                if (incompatible(key, other)) throw new IllegalArgumentException(key + " 与 " + other + " 互斥");
        }
    }

    private boolean canReach(Set<String> current, int required) {
        var available = limits.keySet().stream().filter(k->!locked.contains(k))
                .filter(k -> !current.contains(k) && !locked.contains(k))
                .filter(k -> current.stream().noneMatch(other -> incompatible(k, other))).toList();
        return fits(available, required - current.size());
    }

    // Tiny, per-category pools only. Prune branches that cannot fill the remaining slots.
    private boolean fits(java.util.List<String> pool, int need) {
        if (need == 0) return true;
        for (int i = 0; i <= pool.size() - need; i++) {
            String first = pool.get(i);
            if (fits(pool.subList(i+1, pool.size()).stream().filter(k -> !incompatible(first,k)).toList(), need-1))
                return true;
        }
        return false;
    }
}
