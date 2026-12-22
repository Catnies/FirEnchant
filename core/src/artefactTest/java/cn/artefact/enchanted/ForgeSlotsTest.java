package cn.artefact.enchanted;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static cn.artefact.enchanted.ForgeSlots.*;
import static cn.artefact.enchanted.SlotPolicy.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class ForgeSlotsTest {
    final Map<NamespacedKey,Object> map=new HashMap<>(Map.of(SCHEMA,1,RULE,"W1",BASE,3,CAP,4));
    final PersistentDataContainer p=(PersistentDataContainer)Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class},(proxy,method,args)->{
        if (method.getName().equals("getKeys")) return map.keySet();
        var key=(NamespacedKey)args[0];
        var value=map.get(key);
        return switch(method.getName()) {
            case "has" -> args.length==1?value!=null:((PersistentDataType<?,?>)args[1]).getPrimitiveType().isInstance(value);
            case "get" -> value;
            case "set" -> { assertEquals(EXTRA,key); map.put(key,args[2]); yield null; }
            default -> throw new AssertionError(method);
        };
    });
    ForgeSlots stamp() { return read(SWORD,p,0); }
    SlotPolicy policy() {
        return ConfigSet.gear().policy(SWORD,k->true,(a,b)->a.equals("sharpness") && b.equals("smite"));
    }
    void reject(Runnable r) { assertThrows(IllegalArgumentException.class,r::run); }
    @Test void sameIdDistinctCapacityWithoutWrites() {
        assertEquals(3,stamp().report().capacity());
        assertFalse(stamp().extraPresent());
        map.put(BASE,4); map.put(CAP,5);
        assertEquals(4,stamp().report().capacity());
        assertEquals(1,stamp().report().expandable());
        assertFalse(map.containsKey(EXTRA));
    }
    @Test void onlyExtraIsWritableAndNeverTwice() {
        var before=Map.copyOf(map);
        var source=stamp(); source.expand(p,1);
        assertEquals(1,map.get(EXTRA));
        assertEquals(4,stamp().report().capacity());
        reject(()->source.expand(p,1));
        reject(()->stamp().expand(p,2));
        map.remove(EXTRA);
        assertEquals(before,map);
    }
    @Test void staleSnapshotCannotExpand() {
        var before=stamp();
        map.put(RULE,"W2");
        assertEquals("W2",stamp().report().rule());
        reject(()->before.expand(p,1));
        assertFalse(map.containsKey(EXTRA));
    }
    @Test void missingAndPartialArchiveNeverFallback() {
        for (var k:List.of(SCHEMA,RULE,BASE,CAP)) {
            Object v=map.remove(k);
            reject(this::stamp);
            map.put(k,v);
        }
        map.clear(); reject(this::stamp);
        assertTrue(map.isEmpty());
    }
    @Test void rejectTypesBoundsAndOverflow() {
        for (var entry:Map.<NamespacedKey,List<?>>of(SCHEMA,List.of(2,"1"),RULE,List.of(1,"  "),
                BASE,List.of(0,-1,"3",5),CAP,List.of("4",2),EXTRA,List.of("1",-1,2,Integer.MAX_VALUE)).entrySet()) {
            var saved=Map.copyOf(map);
            for (var value:entry.getValue()) {
                map.put(entry.getKey(),value);
                reject(this::stamp);
            }
            map.clear(); map.putAll(saved);
        }
        map.put(BASE,Integer.MAX_VALUE); map.put(CAP,Integer.MAX_VALUE); map.put(EXTRA,1);
        reject(this::stamp);
    }
    @Test void fixedProfileOrMixedIdentityCannotOverrideForge() {
        for (String k:List.of("fixed_base","fixed_rule","fixed_source","fixed_cap","fixed_schema","test_sample","item_type")) {
            map.put(SlotReport.key(k),1);
            reject(this::stamp);
            map.remove(SlotReport.key(k));
        }
        map.put(EXTRA,0);
        assertTrue(stamp().extraPresent());
    }
    @Test void catalogCountsAndDistinctIds() {
        var rules=ConfigSet.gear();
        assertEquals(67,rules.forge.size());
        assertEquals(28,rules.forge.values().stream().filter(i->i.type().equals("weapon")).count());
        assertEquals(45,rules.forge.entrySet().stream().filter(e->!e.getKey().equals("ni:"+e.getValue().target())).count());
        assertEquals("solis_long_sword",rules.forge.get("ni:long_sword_solis").target());
        assertTrue(rules.forge.containsKey("ni:dagger_iron"));
        assertFalse(rules.forge.containsKey(Gear.DAGGER));
        assertEquals(List.of(SWORD),rules.forge.keySet().stream().filter(id->writable(rules,id)).toList());
    }
    @Test void identityChecksNiBeforeSkinOrMaterial() {
        var rules=ConfigSet.gear();
        assertEquals(SWORD,identity(rules,new ExternalIds(List.of(SWORD,SKIN),List.of()),"IRON_SWORD",1));
        for (var ids:List.of(List.of(SKIN),List.of(SWORD,Gear.MODEL),List.of(SWORD,Gear.DAGGER),List.of("ni:solis_long_sword")))
            reject(()->identity(rules,new ExternalIds(ids,List.of()),"IRON_SWORD",1));
        var ni=new ExternalIds(List.of(SWORD),List.of());
        reject(()->identity(rules,ni,"TRIDENT",1));
        reject(()->identity(rules,ni,"IRON_SWORD",2));
        reject(()->identity(rules,new ExternalIds(ni.ids(),List.of("CraftEngine")),"IRON_SWORD",1));
    }
    @Test void fifthSpellIsItemSpecificAndDoesNotBypassConflicts() {
        var gear=ConfigSet.gear();
        assertEquals(1,gear.profile(SWORD).limits().get("fire_aspect"));
        assertFalse(gear.profile("ae:sword").limits().containsKey("fire_aspect"));
        assertFalse(YamlNode.bundled("books.yml").child("pools").child("melee").has("fire_aspect"));
        var report=read(SWORD,p,1).report();
        reject(()->policy().predict(report,Map.of("sharpness",1),new SlotPolicy.Change(PUT,"smite",1)));
        reject(()->policy().predict(report,Map.of("sharpness",1),new SlotPolicy.Change(PUT,"fire_aspect",2)));
    }
    @Test void overfullCountsCursesAndAllowsRecovery() {
        var old=Map.of("sharpness",1,"unbreaking",1,"looting",1,"vanishing_curse",1);
        var report=read(SWORD,p,old.size()).report();
        assertEquals(0,report.remaining());
        reject(()->policy().predict(report,old,new SlotPolicy.Change(PUT,"sharpness",2)));
        reject(()->policy().predict(report,old,new SlotPolicy.Change(REMOVE,"vanishing_curse",0)));
        assertEquals(1,policy().predict(report,old,new SlotPolicy.Change(EXPAND,"",0)).extra());
        assertEquals(3,policy().predict(report,old,new SlotPolicy.Change(REMOVE,"sharpness",0)).levels().size());
    }
    @Test void fixtureLoadingRejectsBadContentAndPaths(@TempDir Path dir) throws Exception {
        var file=Files.createDirectories(dir.resolve("forge-samples")).resolve("S03.bin");
        Files.writeString(file,"bad sample");
        reject(()->ForgeSamples.bytes(dir,"s03"));
        reject(()->ForgeSamples.bytes(dir,"../s03"));
        reject(()->ForgeSamples.bytes(dir,"s04"));
    }
}
