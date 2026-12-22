package cn.artefact.enchanted;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static cn.artefact.enchanted.SlotPolicy.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class SlotPolicyTest {
    private static SlotPolicy policy(Sample sample) {
        return new SlotPolicy(ConfigSet.gear().profile(EquipmentRules.id(sample)).limits(), Sample.LOCKED, (a,b) ->
                a.equals("sharpness") && b.equals("smite") ||
                a.equals("fortune") && b.equals("silk_touch"));
    }

    private static SlotReport report(Sample sample) {
        return new SlotReport(sample.source(),Sample.RULE,sample.base,sample.cap,0,sample.initial.size(),"test");
    }
    private static SlotPolicy.Change put(String key,int level) { return new SlotPolicy.Change(PUT,key,level); }
    private static SlotPolicy.Change remove(String key) { return new SlotPolicy.Change(REMOVE,key,0); }
    private static final SlotPolicy.Change EXPANSION = new SlotPolicy.Change(EXPAND,"",0);
    private static SlotPolicy.Result apply(Sample sample, SlotPolicy.Change change) {
        return policy(sample).predict(report(sample),sample.initial,change);
    }

    @Test void eachFixtureCanExpandExactlyOnce() {
        for (Sample sample : Sample.values()) {
            var start = report(sample);
            assertEquals(1, start.expandable());
            assertEquals(1, apply(sample, EXPANSION).extra());
            var end = new SlotReport(start.source(), start.rule(), start.base(), start.cap(),1,start.used(),"");
            assertThrows(IllegalArgumentException.class, () -> policy(sample).predict(end,sample.initial,EXPANSION));
        }
    }

    @Test void fullUpgradeIsNotNewKey() {
        var full = Sample.FULL;
        assertEquals(0,report(full).remaining());
        assertThrows(IllegalArgumentException.class, () -> apply(full,put("knockback",1)));
        var upgraded = apply(full,put("sharpness",4));
        assertEquals(Map.of("sharpness",4,"unbreaking",1),upgraded.levels());
        assertEquals(0,upgraded.extra());
        assertEquals(1,full.initial.get("sharpness"));
        assertThrows(IllegalArgumentException.class, () -> apply(full,put("sharpness",1)));
    }

    @Test void overageAllowsOnlyRecovery() {
        var over = Sample.OVER;
        assertEquals(0,report(over).remaining());
        assertThrows(IllegalArgumentException.class, () -> apply(over, put("protection",2)));
        assertThrows(IllegalArgumentException.class, () -> apply(over, put("respiration",1)));
        assertEquals(Map.of("unbreaking",1), apply(over,remove("protection")).levels());
        assertEquals(over.initial,apply(over,EXPANSION).levels());
        assertThrows(IllegalArgumentException.class, () -> apply(over,remove("respiration")));
    }

    @Test void curseCountsAndStaysLocked() {
        assertEquals(0,report(Sample.CURSE).remaining());
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.CURSE,remove("vanishing_curse")));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.CURSE,put("sharpness",1)));
        assertEquals(1,apply(Sample.CURSE,EXPANSION).levels().get("vanishing_curse"));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.SWORD,put("binding_curse",1)));
    }

    @Test void toolOnlyMendingAndClassCaps() {
        for (Sample sample : new Sample[]{Sample.SWORD,Sample.HELMET})
            assertThrows(IllegalArgumentException.class, () -> apply(sample,put("mending",1)));
        assertEquals(1,apply(Sample.PICKAXE,put("mending",1)).levels().get("mending"));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.PICKAXE,put("mending",2)));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.SWORD,put("sharpness",5)));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.HELMET,put("protection",4)));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.SWORD,put("protection",1)));
        assertThrows(IllegalArgumentException.class, () -> apply(Sample.PICKAXE,put("sharpness",1)));
    }

    @Test void checksBothConflictDirectionsAndPreservesInput() {
        var p = policy(Sample.PICKAXE);
        for (var key : new String[]{"fortune","silk_touch"}) {
            var held = new HashMap<>(Map.of(key,1));
            var s = new SlotReport("x","r",2,3,1,1,"");
            var other = key.equals("fortune") ? "silk_touch" : "fortune";
            assertThrows(IllegalArgumentException.class, () -> p.predict(s,held,put(other,1)));
            assertEquals(Map.of(key,1),held);
        }
    }

    @Test void rejectsUnusableEmptyCapacityEvenWhenRawPoolSizeIsLargeEnough() {
        var p = new SlotPolicy(Map.of("a",1,"b",1,"c",1),Set.of(),
                (a,b) -> a.equals("a") && b.equals("b"));
        assertThrows(IllegalArgumentException.class, () -> p.predict(report(Sample.SWORD),Map.of(),EXPANSION));
        var open = new SlotReport("x","r",1,2,0,0,"");
        assertEquals(1,p.predict(open,Map.of(),EXPANSION).extra());
    }

    @Test void rejectsStaleOrUnknown() {
        assertThrows(IllegalArgumentException.class, () ->
                policy(Sample.SWORD).predict(report(Sample.SWORD),Map.of("unbreaking",1),EXPANSION));
        var invalid = new SlotReport("?","?",-1,-1,-1,0,"");
        assertThrows(IllegalArgumentException.class, () ->
                policy(Sample.SWORD).predict(invalid,Map.of(),put("sharpness",1)));
    }

    @Test void addingAndRemovingKeysDoesNotSpendExtraCapacity() {
        var s = new SlotReport("test:sword","M1",2,3,1,2,"");
        var p = policy(Sample.SWORD);
        var result = p.predict(s, Sample.FULL.initial, put("looting",1));
        assertEquals(3,result.levels().size());
        assertEquals(1,result.extra());
        var full = new SlotReport(s.source(),s.rule(),2,3,1,3,"");
        var removed = p.predict(full,result.levels(),remove("looting"));
        assertEquals(Sample.FULL.initial,removed.levels());
        assertEquals(1,removed.extra());
    }
}
