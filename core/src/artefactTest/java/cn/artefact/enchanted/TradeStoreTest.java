package cn.artefact.enchanted;

import cn.artefact.enchanted.MagicBook.Category;
import cn.artefact.enchanted.MagicBook.Result;
import cn.artefact.enchanted.TradeStore.*;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TradeStoreTest {
    @TempDir Path dir;
    final UUID alice=UUID.randomUUID(),bob=UUID.randomUUID();
    BookPolicy rules;
    SchemaStore db;
    TradeStore store;

    @BeforeEach void start() throws Exception {
        rules=BookPolicyTest.load(dir);
        open();
    }
    private void open() {
        db=new SchemaStore(dir);
        store=new TradeStore(db);
    }
    @AfterEach void end() { db.close(); }
    private Round load(UUID id, Category cat) { return store.load(id,cat,rules).join(); }
    private static Intent draw(Round r,int i) {
        return new Intent(UUID.randomUUID(),r.owner(),r.offers().get(i).book(),r,i,Result.DRAW,-1,"test draw");
    }
    private String query(String sql) {
        return db.run(c -> {
            try (var s=c.createStatement(); var rs=s.executeQuery(sql)) {
                assertTrue(rs.next());
                return rs.getString(1);
            }
        }).join();
    }
    @Test void restartAndIndependentRounds() {
        var a=load(alice,Category.MELEE);
        var b=load(bob,Category.MELEE);
        var h=load(alice,Category.HELMET);
        db.close(); open();
        assertEquals(a,load(alice,Category.MELEE));
        assertEquals(b,load(bob,Category.MELEE));
        assertEquals(h,load(alice,Category.HELMET));
        var op=draw(a,1);
        store.reserve(op).join(); store.finish(op,true,rules).join();
        assertEquals(2,load(alice,Category.MELEE).number());
        assertEquals(b,load(bob,Category.MELEE));
        assertEquals(h.offers(),load(alice,Category.HELMET).offers());
        assertTrue(load(alice,Category.HELMET).unclaimed());
        assertEquals(op.book().encode(),query("SELECT snapshot FROM ae_last_draw"));
        var second=draw(load(alice,Category.HELMET),0);
        store.reserve(second).join(); store.finish(second,true,rules).join();
        assertEquals(second.id().toString(),query("SELECT operation FROM ae_last_draw WHERE redeemed=0"));
        assertEquals("1",query("SELECT COUNT(*) FROM ae_last_draw"));
    }
    @Test void concurrentSelectionsAndReplayAreRejected() {
        var a=load(alice,Category.MELEE);
        var op=draw(a,0);
        var first=store.reserve(op);
        var doubleClick=store.reserve(draw(a,1));
        first.join();
        assertThrows(CompletionException.class,doubleClick::join);
        store.finish(op,true,rules).join();
        assertThrows(CompletionException.class,()->store.finish(op,true,rules).join());
        assertThrows(CompletionException.class,()->store.reserve(draw(a,0)).join());
        assertEquals("1",query("SELECT COUNT(*) FROM ae_trades WHERE stage='DONE'"));
        assertEquals(2,load(alice,Category.MELEE).number());
    }
    @Test void abortedDoesNotChargeOrAdvance() {
        var a=load(alice,Category.HELMET);
        var op=draw(a,2);
        store.reserve(op).join(); store.finish(op,false,rules).join();
        assertEquals(a,load(alice,Category.HELMET));
        assertEquals("ABORTED",query("SELECT stage FROM ae_trades"));
        assertEquals("0",query("SELECT COUNT(*) FROM ae_last_draw"));
        assertThrows(CompletionException.class,()->store.reserve(op).join());
    }
    @Test void uncertainDeliverySurvivesRestartAndBlocksOnlyOwner() {
        var op=draw(load(alice,Category.PICKAXE),0);
        store.reserve(op).join(); db.close(); open();
        assertThrows(CompletionException.class,()->load(alice,Category.MELEE));
        assertThrows(CompletionException.class,()->store.reserve(op).join());
        assertEquals(1,load(bob,Category.PICKAXE).number());
        assertEquals("PENDING",query("SELECT stage FROM ae_trades"));
        assertEquals("0",query("SELECT COUNT(*) FROM ae_last_draw"));
    }
    @Test void writeFailureRollsBackCompletionAndRound() {
        var op=draw(load(alice,Category.MELEE),0);
        store.reserve(op).join();
        db.run(c -> {
            try (var s=c.createStatement()) {
                s.execute("CREATE TRIGGER reject BEFORE INSERT ON ae_last_draw BEGIN SELECT RAISE(ABORT,'test'); END");
            }
            return null;
        }).join();
        assertThrows(CompletionException.class,()->store.finish(op,true,rules).join());
        assertEquals("PENDING",query("SELECT stage FROM ae_trades"));
        assertEquals("1",query("SELECT round_no FROM ae_rounds"));
        assertEquals("0",query("SELECT COUNT(*) FROM ae_last_draw"));
    }
    @Test void refreshesInvalidOffersOnce() throws Exception {
        var a=load(alice,Category.HELMET);
        rules=BookPolicy.load(Files.writeString(dir.resolve("books.yml"),BookPolicyTest.config().replace("2500, 6500","1, 1")));
        var b=load(alice,Category.HELMET);
        assertTrue(b.refreshed());
        assertEquals(a.number()+1,b.number());
        assertFalse(load(alice,Category.HELMET).refreshed());
        assertEquals(b.offers(),load(alice,Category.HELMET).offers());
        assertEquals("0",query("SELECT COUNT(*) FROM ae_trades"));
    }
    @Test void inscriptionsNeverReplaceDrawHistory() {
        var a=load(alice,Category.MELEE);
        var b=new MagicBook(Category.MELEE,"sharpness",2,3200,0);
        for (var outcome:new Result[]{Result.SUCCESS,Result.FAILED,Result.PROTECTED}) {
            int roll=outcome==Result.SUCCESS?3200:3199;
            var op=new Intent(UUID.randomUUID(),alice,b,null,-1,outcome,roll,"test");
            store.reserve(op).join();
            store.finish(op,true,rules).join();
            assertEquals(a,load(alice,Category.MELEE));
        }
        assertEquals("0",query("SELECT COUNT(*) FROM ae_last_draw"));
        assertEquals("3",query("SELECT COUNT(*) FROM ae_trades WHERE stage='DONE'"));
        assertThrows(IllegalArgumentException.class,()->new Intent(UUID.randomUUID(),alice,b,null,-1,Result.FAILED,3200,""));
    }
    @Test void upgradeFromM1PreservesIdentity() throws Exception {
        Path file=dir.resolve("v1.db");
        try (var conn=DriverManager.getConnection("jdbc:sqlite:"+file); var sql=conn.createStatement()) {
            sql.execute("CREATE TABLE ae_meta(id INTEGER PRIMARY KEY CHECK(id=1), owner TEXT NOT NULL)");
            sql.execute("INSERT INTO ae_meta VALUES(1,'artefactenchanted')");
            sql.execute("PRAGMA user_version=1");
            SchemaStore.initialize(file);
            try (var rs=sql.executeQuery("PRAGMA user_version")) { assertEquals(3,rs.getInt(1)); }
            try (var rs=sql.executeQuery("SELECT owner FROM ae_meta")) { assertEquals("artefactenchanted",rs.getString(1)); }
        }
    }
    private Intent claim(Last last) {
        return new Intent(UUID.randomUUID(),alice,last.book(),null,-1,Result.REVERSE,-1,"draw="+last.operation(),last.operation(),0);
    }
    private Intent extract() {
        return new Intent(UUID.randomUUID(),alice,null,null,-1,Result.EXTRACT,-1,"remove 2",null,500);
    }
    @Test void reverseOnlyOnceAfterRestartAndReduction() {
        var draw=draw(load(alice,Category.MELEE),0);
        store.reserve(draw).join(); store.finish(draw,true,rules).join();
        var orig=store.last(alice).join();
        var reduced=new WorkshopRules(100,20,2500,6500,500,1000).reduce(orig.book(),1);
        var edit=new Intent(UUID.randomUUID(),alice,reduced,null,-1,Result.REDUCE,-1,"reduce");
        store.reserve(edit).join(); store.finish(edit,true,rules).join();
        load(alice,Category.HELMET);
        db.close(); open();
        assertEquals(orig,store.last(alice).join());
        var reverse=claim(orig);
        store.reserve(reverse).join();
        assertThrows(CompletionException.class,()->store.reserve(claim(orig)).join());
        store.finish(reverse,true,rules).join();
        assertThrows(CompletionException.class,()->store.reserve(claim(orig)).join());
        assertThrows(CompletionException.class,()->store.last(alice).join());
        assertEquals("1",query("SELECT redeemed FROM ae_last_draw"));
    }
    @Test void cancelledClaimAndNewDraw() {
        var a=draw(load(alice,Category.PICKAXE),1);
        store.reserve(a).join(); store.finish(a,true,rules).join();
        var last=store.last(alice).join();
        var cancelled=claim(last);
        store.reserve(cancelled).join(); store.finish(cancelled,false,rules).join();
        assertEquals(last,store.last(alice).join());
        var b=draw(load(alice,Category.HELMET),0);
        store.reserve(b).join(); store.finish(b,true,rules).join();
        assertThrows(CompletionException.class,()->store.reserve(claim(last)).join());
        assertEquals(b.book(),store.last(alice).join().book());
    }
    @Test void rebirthOnlyOneCategoryNeverRestoresClaim() {
        var a=draw(load(alice,Category.PICKAXE),1);
        store.reserve(a).join(); store.finish(a,true,rules).join();
        var claim=claim(store.last(alice).join());
        store.reserve(claim).join(); store.finish(claim,true,rules).join();
        var r=load(alice,Category.MELEE);
        var op=new Intent(UUID.randomUUID(),alice,null,r,-1,Result.REBIRTH,-1,"refresh");
        store.reserve(op).join(); store.finish(op,true,rules).join();
        assertEquals(r.number()+1,load(alice,Category.MELEE).number());
        assertEquals(2,load(alice,Category.PICKAXE).number());
        assertThrows(CompletionException.class,()->store.last(alice).join());
        assertThrows(CompletionException.class,()->store.reserve(op).join());
    }
    @Test void paymentBeforeSuccessOnlyOnce() {
        var op=extract();store.reserve(op).join();
        assertThrows(CompletionException.class,()->store.finish(op,true,rules).join());
        store.phase(op,Phase.INTENT,Phase.PAID).join();
        assertThrows(CompletionException.class,()->store.phase(op,Phase.INTENT,Phase.PAID).join());
        store.finish(op,true,rules).join();
        assertEquals("500",query("SELECT amount FROM ae_payments"));
        assertThrows(CompletionException.class,()->store.phase(op,Phase.PAID,Phase.REFUNDING).join());
    }
    @Test void declinedDebitCannotDeliver() {
        var op=extract();store.reserve(op).join();
        store.phase(op,Phase.INTENT,Phase.DECLINED).join();
        assertThrows(CompletionException.class,()->store.finish(op,true,rules).join());
        store.finish(op,false,rules).join();
        assertEquals("ABORTED",query("SELECT stage FROM ae_trades"));
    }
    @Test void disconnectedRefundExactlyOnce() {
        var op=extract();store.reserve(op).join();
        store.phase(op,Phase.INTENT,Phase.PAID).join();
        store.phase(op,Phase.PAID,Phase.REFUNDING).join();
        assertThrows(CompletionException.class,()->store.phase(op,Phase.PAID,Phase.REFUNDING).join());
        store.phase(op,Phase.REFUNDING,Phase.REFUNDED).join();
        store.finish(op,false,rules).join();
        assertEquals("REFUNDED",query("SELECT phase FROM ae_payments"));
        assertEquals("ABORTED",query("SELECT stage FROM ae_trades"));
    }
    @Test void failedRefundRemainsFrozen() {
        var op=extract();store.reserve(op).join();
        store.phase(op,Phase.INTENT,Phase.PAID).join();
        store.phase(op,Phase.PAID,Phase.REFUNDING).join();
        store.phase(op,Phase.REFUNDING,Phase.REFUND_FAILED).join();
        db.close();open();
        assertThrows(CompletionException.class,()->store.finish(op,false,rules).join());
        assertThrows(CompletionException.class,()->store.reserve(extract()).join());
        assertEquals("PENDING",query("SELECT stage FROM ae_trades"));
    }
    @Test void unknownDebitIsNeverRetried() {
        var op=extract();store.reserve(op).join();
        store.phase(op,Phase.INTENT,Phase.UNKNOWN).join();
        db.close();open();
        assertThrows(CompletionException.class,()->store.finish(op,true,rules).join());
        assertThrows(CompletionException.class,()->store.finish(op,false,rules).join());
        assertThrows(CompletionException.class,()->store.reserve(extract()).join());
    }
}
