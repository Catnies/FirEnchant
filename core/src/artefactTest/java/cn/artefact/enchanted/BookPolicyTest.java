package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import cn.artefact.enchanted.MagicBook.Result;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BookPolicyTest {
    @TempDir Path dir;
    static String config() throws Exception {
        try (var in=BookPolicyTest.class.getResourceAsStream("/books.yml")) {
            return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    static BookPolicy load(Path dir) throws Exception {
        return BookPolicy.load(Files.writeString(dir.resolve("books.yml"),config()));
    }
    @Test void riskBoundaryAndExactFrequency() {
        for (int risk:new int[]{0,1,3200,6500,9999,10000}) {
            var b=new MagicBook(Category.MELEE,"sharpness",2,risk,0);
            int failed=0;
            for (int roll=0;roll<10000;roll++) {
                if (b.resolve(roll,false)==Result.FAILED) failed++;
                assertEquals(roll<risk?Result.PROTECTED:Result.SUCCESS,b.resolve(roll,true));
            }
            assertEquals(risk,failed);
            assertThrows(IllegalArgumentException.class,()->b.resolve(-1,false));
            assertThrows(IllegalArgumentException.class,()->b.resolve(10000,false));
        }
    }
    @Test void lossMatrix() {
        assertTrue(Result.SUCCESS.replaceGear && Result.SUCCESS.consumeBook);
        assertFalse(Result.SUCCESS.consumeRune || Result.SUCCESS.returnDust);
        assertTrue(Result.FAILED.consumeBook && Result.FAILED.returnDust);
        assertFalse(Result.FAILED.replaceGear || Result.FAILED.consumeRune);
        assertTrue(Result.PROTECTED.consumeRune);
        assertFalse(Result.PROTECTED.consumeBook || Result.PROTECTED.returnDust || Result.PROTECTED.replaceGear);
    }
    @Test void strictBookAndCategory() {
        var b=new MagicBook(Category.PICKAXE,"mending",1,3167,5);
        assertEquals("31.67%",b.risk());
        assertEquals(b,MagicBook.decode(b.encode()));
        assertThrows(IllegalArgumentException.class,()->b.inscription(Sample.Kind.SWORD));
        assertEquals("mending",b.inscription(Sample.Kind.PICKAXE).key());
        for (String s:List.of("melee:mending:1:0:0","helmet:mending:1:0:0","helmet:protection:4:0:0",
                "pickaxe:fortune:0:0:0","pickaxe:efficiency:5:-1:0","melee:looting:1:10001:1",
                "melee:smite:2:100:6","melee:smite:2:100:-1","melee:smite:2:100:0:extra","raw:smite:2:0:0"))
            assertThrows(IllegalArgumentException.class,()->MagicBook.decode(s),s);
    }
    @Test void drawsAreLegalDistinctAndReversible() throws Exception {
        var rules=load(dir);
        var rng=new Random(101);
        for (var cat:Category.values()) {
            var seen=new HashSet<String>();
            for (int i=0;i<500;i++) {
                var offers=rules.draw(cat,rng);
                assertTrue(rules.valid(cat,offers));
                assertEquals(3,offers.size());
                for (int j=0;j<3;j++) {
                    var o=offers.get(j);
                    assertEquals(j+1,o.price().cost());
                    assertEquals(o,BookPolicy.Offer.decode(o.encode()));
                    assertTrue(o.book().level()<=2);
                    seen.add(o.book().key());
                }
            }
            assertEquals(ConfigSet.gear().groups.get(cat.kind.name().toLowerCase(Locale.ROOT)).limits().keySet(),seen);
        }
    }
    @Test void exactWeightedIntervalsAndShortPool() throws Exception {
        String single=config().replaceFirst("melee: .*","melee: {sharpness: 3, smite: 1}");
        var rules=BookPolicy.load(Files.writeString(dir.resolve("short.yml"),single));
        for (int draw=0;draw<4;draw++) {
            int pick=draw;
            var rng=new Random(1) {
                @Override public int nextInt(int bound) { return bound==4?pick:0; }
            };
            var offers=rules.draw(Category.MELEE,rng);
            assertEquals(2,offers.size());
            assertEquals(draw==3?"smite":"sharpness",offers.getFirst().book().key());
            assertNotEquals(offers.getFirst().book().key(),offers.getLast().book().key());
        }
    }
    @Test void rejectsInvalidRules() throws Exception {
        var base=config();
        for (String invalid:List.of(base.replace("2500, 6500","7000, 6500"),base.replace("6500","10001"),
                base.replace("sharpness: 4","sharpness: 0"),base.replace("sharpness: 4","mending: 1"),
                base.replace("sharpness: 4","sharpness: 1, sharpness: 2"),base.replaceFirst("helmet: .*","helmet: {}"),
                base.replace("[1, 2, 3]","[2, 2, 3]"),base.replace("[0, 5, 15]","[0, 5, 16]"),
                base+"\nunknown: 1")) {
            Path bad=Files.writeString(dir.resolve("invalid.yml"),invalid);
            assertThrows(IllegalArgumentException.class,()->BookPolicy.load(bad));
        }
    }
    @Test void costsAreIndependentOfRequirements() throws Exception {
        var price=load(dir).prices().get(2);
        assertThrows(IllegalArgumentException.class,()->price.check(29,15));
        assertThrows(IllegalArgumentException.class,()->price.check(30,14));
        price.check(30,15);
        assertEquals(3,price.cost());
        int[] slots={0,1,0,5};
        assertEquals(Map.of(1,1,3,2),InventoryPlan.payment(slots,3));
        assertThrows(IllegalArgumentException.class,()->InventoryPlan.payment(slots,7));
        assertArrayEquals(new int[]{0,1,0,5},slots);
    }
}
