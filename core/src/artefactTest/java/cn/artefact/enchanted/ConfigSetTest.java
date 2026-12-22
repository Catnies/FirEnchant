package cn.artefact.enchanted;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static cn.artefact.enchanted.SlotPolicy.Operation.*;
import static cn.artefact.enchanted.MagicBook.Category.MELEE;

class ConfigSetTest {
    @TempDir Path dir;
    @BeforeEach void copy() throws Exception {
        for (String file:ConfigSet.FILES)
            try (var in=getClass().getResourceAsStream("/"+file)) { Files.copy(in,dir.resolve(file)); }
    }
    @AfterEach void reset() { ConfigSet.publish(null); }
    void edit(String file,String from,String to) throws Exception {
        Path p=dir.resolve(file+".yml");
        String s=Files.readString(p);
        assertTrue(s.contains(from),from);
        Files.writeString(p,s.replace(from,to));
    }
    ConfigSet with(String settings) throws Exception {
        edit("equipment","'ae:sword': {inherit: sword}","'ae:sword': {inherit: sword, "+settings+"}");
        return ConfigSet.read(dir);
    }
    SlotPolicy policy(ConfigSet c,String id) {
        return c.equipment().policy(id,k->true,(a,b)->false);
    }
    SlotPolicy.Result apply(SlotPolicy p,Map<String,Integer> actual,SlotPolicy.Operation op,String key,int level) {
        return p.predict(new SlotReport("test","M1",2,3,0,actual.size(),""),actual,new SlotPolicy.Change(op,key,level));
    }
    @Test void sameMaterialDifferentIds() throws Exception {
        var c=with("deny: [sharpness], expandable: false");
        var sword=policy(c,"ae:sword");
        assertThrows(IllegalArgumentException.class,()->apply(sword,Map.of(),PUT,"sharpness",1));
        assertThrows(IllegalArgumentException.class,()->apply(sword,Map.of(),EXPAND,"",0));
        assertEquals(2,apply(policy(c,"ae:full"),Sample.FULL.initial,PUT,"sharpness",2).levels().get("sharpness"));
        assertThrows(IllegalArgumentException.class,()->policy(c,"ae:other"));
    }
    @Test void allowOnlyReplacesInheritedLimits() throws Exception {
        var p=policy(with("allow-only: {unbreaking: 1}"),"ae:sword");
        apply(p,Map.of(),PUT,"unbreaking",1);
        assertThrows(IllegalArgumentException.class,()->apply(p,Map.of(),PUT,"unbreaking",2));
        assertThrows(IllegalArgumentException.class,()->apply(p,Map.of(),PUT,"smite",1));
    }
    @Test void disabledKeepsOldGearAndChargesForLevelOne() throws Exception {
        var c=with("enchantable: false");
        var p=policy(c,"ae:sword");
        var old=Map.of("sharpness",1);
        assertThrows(IllegalArgumentException.class,()->apply(p,old,PUT,"sharpness",2));
        assertThrows(IllegalArgumentException.class,()->apply(p,old,EXPAND,"",0));
        assertThrows(IllegalArgumentException.class,()->p.checkInitial(old));
        assertTrue(apply(p,old,REMOVE,"sharpness",0).levels().isEmpty());
        var fee=c.workshop().removal(MELEE,old,old.keySet());
        assertEquals(100,fee.cost()); assertEquals(20,fee.xp());
        assertEquals(1,fee.returns(0,0,new Random()).getFirst().level());
        assertEquals(Map.of("sharpness",1),old);
    }
    @Test void legacyBlockedSpellMustBeRemovedBeforeNewPut() throws Exception {
        var p=policy(with("deny: [smite]"),"ae:sword");
        var old=Map.of("smite",3);
        assertThrows(IllegalArgumentException.class,()->apply(p,old,PUT,"unbreaking",1));
        apply(p,old,REMOVE,"smite",0);
    }
    @Test void specificFitAndPairOnly() throws Exception {
        var c=with("allow-incompatible: [smite], allow-pairs: [[smite, sharpness]]");
        var p=c.equipment().policy("ae:sword",k->!k.equals("smite")&&!k.equals("looting"),(a,b)->true);
        apply(p,Map.of("sharpness",1),PUT,"smite",2);
        apply(p,Map.of("smite",1),PUT,"sharpness",2);
        assertThrows(IllegalArgumentException.class,()->apply(p,Map.of(),PUT,"looting",1));
        assertThrows(IllegalArgumentException.class,()->apply(p,Map.of("unbreaking",1),PUT,"smite",1));
        assertThrows(IllegalArgumentException.class,()->apply(p,Map.of(),PUT,"smite",5));
        var other=c.equipment().policy("ae:full",k->false,(a,b)->true);
        assertThrows(IllegalArgumentException.class,()->apply(other,Map.of(),PUT,"smite",1));
    }
    @Test void classDefaultsAndCustomConflict() throws Exception {
        edit("equipment","book: melee","book: melee\n    allow-pairs: [[sharpness, smite]]\n    conflicts: [[sharpness, unbreaking]]");
        var c=with("allow-pairs: []");
        var gear=c.equipment();
        apply(gear.policy("ae:full",k->true,(a,b)->true),Map.of("smite",1),PUT,"sharpness",1);
        var sword=gear.policy("ae:sword",k->true,(a,b)->true);
        assertThrows(IllegalArgumentException.class,()->apply(sword,Map.of("smite",1),PUT,"sharpness",1));
        assertThrows(IllegalArgumentException.class,()->apply(policy(c,"ae:full"),Map.of("sharpness",1),PUT,"unbreaking",1));
    }
    @Test void lockedCannotBeReleased() throws Exception {
        edit("enchantments","locked: [vanishing_curse, binding_curse]","locked: [smite]");
        var c=with("allow-incompatible: [smite]");
        var p=policy(c,"ae:sword");
        for (String k:List.of("vanishing_curse","binding_curse","smite")) {
            assertFalse(c.equipment().canReturn(MELEE,k,1));
            assertThrows(IllegalArgumentException.class,()->apply(p,Map.of(k,1),REMOVE,k,0));
            assertThrows(IllegalArgumentException.class,()->apply(p,Map.of(),PUT,k,1));
        }
    }
    @Test void externalSourcesIndependent() throws Exception {
        edit("equipment","# 'ce:weapons:iron_dagger'","'ce:weapons:iron_dagger'");
        var e=ConfigSet.read(dir).equipment();
        assertFalse(e.profile("ni:iron_dagger").limits().containsKey("looting"));
        assertEquals(Map.of("unbreaking",2),e.profile("ce:weapons:iron_dagger").limits());
        assertFalse(EquipmentRules.supported("ce:iron_dagger"));
        assertThrows(IllegalArgumentException.class,()->e.profile("iron_dagger"));
    }
    @Test void badReloadRetainsAllAndValidateDoesNotPublish() throws Exception {
        var old=ConfigSet.read(dir);
        ConfigSet.publish(old);
        var next=with("enchantable: false");
        assertSame(old.equipment(),ConfigSet.gear());
        assertFalse(next.equipment().profile("ae:sword").enabled());
        edit("menus","slot: 40","slot: 49");
        assertThrows(IllegalArgumentException.class,()->ConfigSet.publish(ConfigSet.read(dir)));
        assertSame(old.equipment(),ConfigSet.gear());
        assertSame(old.appearance(),ConfigSet.style());
    }
    @Test void remapMenuAndChangeFeedbackAndMaterial() throws Exception {
        edit("menus","slot: 40","slot: 41");
        edit("messages","合书成功","合成完毕");
        edit("items","material: PRISMARINE_CRYSTALS","material: PAPER");
        ConfigSet.publish(ConfigSet.read(dir));
        var style=ConfigSet.style();
        for (var layout:List.of(style.table,style.desk)) {
            assertEquals(-1,layout.logical(40)); assertEquals(40,layout.logical(41));
        }
        assertEquals("合成完毕",MagicBook.Result.MERGE.label());
        assertTrue(style.accepts(BookCodec.Type.DUST,"PAPER"));
        assertTrue(style.accepts(BookCodec.Type.DUST,"PRISMARINE_CRYSTALS"));
        assertFalse(style.accepts(BookCodec.Type.DUST,"BOOK"));
    }
    @Test void oldThreeFileValuesStillLoad() throws Exception {
        edit("workshop","dust-max-uses: 5","");
        edit("books","draw-max-level: 2","");
        edit("books","  chestplate: {protection: 4, unbreaking: 3, thorns: 1}","");
        var c=ConfigSet.read(dir);
        assertEquals(5,c.workshop().maxDust());
        assertEquals(4,c.books().pools().size());
        assertTrue(c.books().pools().get(MELEE).stream().allMatch(e->e.max()<=2));
    }
    @Test void historicalSnapshotUnaffectedByNewLimits() throws Exception {
        edit("workshop","dust-max-uses: 5","dust-max-uses: 2");
        edit("enchantments","锋利, max: 4","锋利, max: 2");
        var c=ConfigSet.read(dir);
        ConfigSet.publish(c);
        var old=MagicBook.decodeStored("melee:sharpness:4:4000:4");
        assertThrows(IllegalArgumentException.class,()->c.equipment().checkBook(old));
        assertEquals(4,old.dustUsed());
        assertEquals(2,c.workshop().reduce(new MagicBook(MELEE,"sharpness",1,4000,0),9).dustUsed());
        assertFalse(c.books().valid(MELEE,List.of(new BookPolicy.Offer(old,c.books().prices().getFirst()))));
    }
    @Test void duplicateIdRejected() throws Exception {
        Files.writeString(dir.resolve("equipment.yml"),"\n  'ae:sword': {inherit: sword}\n",StandardOpenOption.APPEND);
        assertThrows(IllegalArgumentException.class,()->ConfigSet.read(dir));
    }
    @Test void contradictoryPairRejected() throws Exception {
        assertThrows(IllegalArgumentException.class,()->with("conflicts: [[smite, sharpness]], allow-pairs: [[sharpness, smite]]"));
    }
    @Test void missingCostParameterFailsValidation() throws Exception {
        edit("messages"," · 货币 {money}","");
        assertThrows(IllegalArgumentException.class,()->ConfigSet.read(dir));
    }
    @Test void unknownSpellRejected() {
        assertThrows(IllegalArgumentException.class,()->with("deny: [shaprness]"));
    }
}
