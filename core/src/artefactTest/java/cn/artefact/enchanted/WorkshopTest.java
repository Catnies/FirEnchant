package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WorkshopTest {
    private final WorkshopRules rules=new WorkshopRules(100,20,2500,6500,500,1000);
    private MagicBook sharp(int bp,int count) { return new MagicBook(Category.MELEE,"sharpness",1,bp,count); }
    @Test void reductionUsesOnlyEffectiveDust() {
        var b=sharp(3200,0);
        for (int expected:new int[]{2700,2200,1700,1200,1000}) {
            b=rules.reduce(b,1);
            assertEquals(expected,b.failureBp());
        }
        assertEquals(rules.reduce(sharp(3200,0),9),b);
        assertEquals(sharp(4000,5),rules.reduce(sharp(6500,0),5));
        assertEquals(sharp(1000,1),rules.reduce(sharp(1001,0),5));
        for (var x:List.of(sharp(4000,5),sharp(999,0),sharp(0,0),sharp(1000,1)))
            assertThrows(IllegalArgumentException.class,()->rules.reduce(x,1));
    }
    @Test void mergesAndCarriesMaxUse() {
        var a=sharp(1500,4);
        var merged=WorkshopRules.merge(List.of(a,sharp(3000,2),sharp(5000,0)));
        assertEquals(3167,merged.failureBp());
        assertEquals(4,merged.dustUsed());
        assertEquals(2,merged.level());
        assertEquals(2667,rules.reduce(merged,5).failureBp());
        assertEquals(1500,WorkshopRules.merge(List.of(a,a,sharp(1501,0))).failureBp());
    }
    @Test void mergeRejectsDifferentOrCappedBooks() {
        var a=sharp(2000,0);
        for (var x:List.of(new MagicBook(Category.MELEE,"smite",1,2000,0),
                new MagicBook(Category.MELEE,"sharpness",2,2000,0),new MagicBook(Category.HELMET,"protection",1,2000,0)))
            assertThrows(IllegalArgumentException.class,()->WorkshopRules.merge(List.of(a,a,x)));
        var b=new MagicBook(Category.MELEE,"sharpness",4,2000,0);
        assertThrows(IllegalArgumentException.class,()->WorkshopRules.merge(List.of(b,b,b)));
        var u=new MagicBook(Category.MELEE,"unbreaking",1,2000,0);
        var v=new MagicBook(Category.HELMET,"unbreaking",1,2000,0);
        assertThrows(IllegalArgumentException.class,()->WorkshopRules.merge(List.of(u,u,v)));
    }
    @Test void splitAndSingleStackConservation() {
        assertEquals(Map.of(1,3),WorkshopRules.countInputs(List.of(1,1,1),Map.of(1,3)));
        assertEquals(Map.of(1,2,4,1),WorkshopRules.countInputs(List.of(1,4,1),Map.of(1,2,4,1)));
        assertEquals(3,WorkshopRules.countInputs(List.of(1,2,3),Map.of(1,1,2,1,3,1)).size());
        assertThrows(IllegalArgumentException.class,()->WorkshopRules.countInputs(List.of(1,1,1),Map.of(1,1)));
    }
    @Test void chestplateFeeAndReturns() {
        var gear=Sample.CHESTPLATE;
        var fee=rules.removal(Category.of(gear.kind),gear.initial,gear.initial.keySet());
        assertEquals(500,fee.cost());
        assertEquals(100,fee.xp());
        var books=fee.returns(rules.low(),rules.high(),new Random(8));
        assertEquals(2,books.size());
        assertEquals(List.of(1,2),books.stream().map(MagicBook::level).toList());
        assertTrue(books.stream().allMatch(b->b.dustUsed()==0 && b.failureBp()>=2500 && b.failureBp()<=6500));
        assertNotEquals(books.get(0).failureBp(),books.get(1).failureBp());
    }
    @Test void firstLevelAndLocked() {
        var actual=Map.of("protection",1,"binding_curse",1,"missing",3);
        var fee=rules.removal(Category.HELMET,actual,Set.of("protection"));
        assertEquals(100,fee.cost()); assertEquals(20,fee.xp());
        assertEquals(1,fee.returns(1000,1000,new Random(4)).getFirst().level());
        for (var key:List.of("missing","binding_curse","unbreaking"))
            assertThrows(IllegalArgumentException.class,()->rules.removal(Category.HELMET,actual,Set.of(key)));
        assertThrows(IllegalArgumentException.class,()->rules.removal(Category.HELMET,actual,Set.of()));
    }
    @Test void upgradeFiltersOverageAndMax() {
        var p=new SlotPolicy(ConfigSet.gear().profile("ae:sword").limits(),Sample.LOCKED,(a,b)->false);
        var full=new SlotReport("sample","M1",2,3,0,2,"");
        var options=WorkshopRules.upgrades(p,full,Sample.FULL.initial);
        assertEquals(2,options.size());
        assertEquals(1,WorkshopRules.upgrades(p,full,Map.of("sharpness",4,"unbreaking",1)).size());
        assertThrows(IllegalArgumentException.class,()->WorkshopRules.upgrades(p,full,Map.of("sharpness",4,"unbreaking",3)));
        assertThrows(IllegalArgumentException.class,()->WorkshopRules.upgrades(p,
                new SlotReport("sample","M1",1,2,0,2,""),Sample.FULL.initial));
    }
    @Test void loadsStrictDefaultRules(@TempDir Path dir) throws Exception {
        var p=dir.resolve("workshop.yml");
        try (var in=getClass().getResourceAsStream("/workshop.yml")) { Files.copy(in,p); }
        assertEquals(rules,WorkshopRules.load(p));
        Files.writeString(p,Files.readString(p).replace("money-per-level: 100","money-per-level: -1"));
        assertThrows(IllegalArgumentException.class,()->WorkshopRules.load(p));
    }
}
