package cn.artefact.enchanted;

import cn.artefact.enchanted.BookPolicy.Offer;
import cn.artefact.enchanted.MagicBook.Category;
import cn.artefact.enchanted.MagicBook.Result;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

final class TradeStore {
    private final SchemaStore storage;
    TradeStore(SchemaStore storage) { this.storage=storage; }

    static void migrate(Statement sql) throws SQLException {
        sql.executeUpdate("""
            CREATE TABLE ae_rounds(player TEXT, category TEXT, round_no INTEGER NOT NULL,
              rule INTEGER NOT NULL, offers TEXT NOT NULL, PRIMARY KEY(player,category))
            """);
        sql.executeUpdate("""
            CREATE TABLE ae_last_draw(player TEXT PRIMARY KEY, operation TEXT UNIQUE NOT NULL,
              snapshot TEXT NOT NULL, redeemed INTEGER NOT NULL CHECK(redeemed IN (0,1)))
            """);
        sql.executeUpdate("""
            CREATE TABLE ae_trades(operation TEXT PRIMARY KEY, player TEXT NOT NULL, snapshot TEXT NOT NULL,
              round_no INTEGER, choice INTEGER, outcome TEXT NOT NULL, roll INTEGER NOT NULL,
              changes TEXT NOT NULL, stage TEXT NOT NULL CHECK(stage IN ('PENDING','DONE','ABORTED')),
              created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)
            """);
        sql.executeUpdate("CREATE UNIQUE INDEX ae_in_flight ON ae_trades(player) WHERE stage='PENDING'");
        sql.execute("PRAGMA user_version=2");
    }
    static void migratePayments(Statement sql) throws SQLException {
        sql.executeUpdate("""
            CREATE TABLE ae_payments(operation TEXT PRIMARY KEY, amount INTEGER NOT NULL CHECK(amount>0),
             phase TEXT NOT NULL, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)
            """);
        sql.execute("PRAGMA user_version=3");
    }
    static void checkTables(Statement sql) throws SQLException {
        sql.executeQuery("SELECT operation,amount,phase,updated_at FROM ae_payments LIMIT 0").close();
        sql.executeQuery("SELECT player,category,round_no,rule,offers FROM ae_rounds LIMIT 0").close();
        sql.executeQuery("SELECT player,operation,snapshot,redeemed FROM ae_last_draw LIMIT 0").close();
        sql.executeQuery("SELECT operation,player,snapshot,round_no,choice,outcome,roll,changes,stage FROM ae_trades LIMIT 0").close();
    }

    record Round(UUID owner, Category category, int number, List<Offer> offers, boolean refreshed, boolean unclaimed) {
        Round { offers=List.copyOf(offers); }
        String encoded() { return offers.stream().map(Offer::encode).collect(Collectors.joining(";")); }
    }
    record Last(UUID operation, MagicBook book) {}
    CompletableFuture<Last> last(UUID player) {
        return storage.run(db->{
            checkPending(db,player);
            try(var q=query(db,"SELECT operation,snapshot FROM ae_last_draw WHERE player=? AND redeemed=0",player);
                var rs=q.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("没有可兑换的抽书记录");
                return new Last(UUID.fromString(rs.getString(1)),MagicBook.decodeStored(rs.getString(2)));
            }
        });
    }
    record Intent(UUID id, UUID player, MagicBook book, Round round, int choice, Result result, int roll, String changes,
                  UUID original, int amount) {
        Intent(UUID id,UUID player,MagicBook book,Round round,int choice,Result result,int roll,String changes) {
            this(id,player,book,round,choice,result,roll,changes,null,0);
        }
        String snapshot() { return book!=null?book.encode():result.name(); }
        Intent {
            if ((result==Result.REVERSE)!=(original!=null) || (result==Result.EXTRACT)!=(amount>0) || amount<0)
                throw new IllegalArgumentException("交易参数错误");
            if (result==Result.DRAW) {
                if (round==null || !round.owner.equals(player) || round.category!=book.category() || choice<0 ||
                        choice>=round.offers.size() || !round.offers.get(choice).book().equals(book) || roll!=-1)
                    throw new IllegalArgumentException("抽书报价不匹配");
            } else if (result==Result.SUCCESS || result==Result.PROTECTED || result==Result.FAILED) {
                if (round!=null || choice!=-1 || book.resolve(roll,result==Result.PROTECTED)!=result)
                    throw new IllegalArgumentException("铭刻结果不匹配");
            } else if ((result==Result.REBIRTH)!=(round!=null) || choice!=-1 || roll!=-1 ||
                    round!=null && (!round.owner.equals(player) || round.refreshed || round.offers.isEmpty()) ||
                    result==Result.REVERSE && book==null) throw new IllegalArgumentException("工位参数无效");
        }
    }
    private static PreparedStatement query(Connection db, String sql, Object... values) throws SQLException {
        var q = db.prepareStatement(sql);
        for (int i=0;i<values.length;i++) q.setObject(i+1,values[i] instanceof UUID ? values[i].toString() : values[i]);
        return q;
    }
    private static void update(Connection db,String sql,Object... values) throws SQLException {
        try (var q=query(db,sql,values)) {
            if (q.executeUpdate()!=1) throw new SQLException("操作或轮次发生变化");
        }
    }
    private static void checkPending(Connection db, UUID player) throws SQLException {
        try (var q=query(db,"SELECT operation FROM ae_trades WHERE player=? AND stage='PENDING'",player);
             var rs=q.executeQuery()) {
            if (rs.next()) throw new IllegalArgumentException("存在未核账操作 "+rs.getString(1)+"，请联系管理员");
        }
    }
    private static Round next(UUID owner, Category cat, int n, BookPolicy rules, boolean replaced, boolean unclaimed) {
        var offers=rules.draw(cat,ThreadLocalRandom.current());
        if (offers.isEmpty()) throw new IllegalArgumentException("暂无可选魔咒");
        return new Round(owner,cat,n,offers,replaced,unclaimed);
    }
    private static void advance(Connection db,Round original,Round next) throws SQLException {
        update(db,"""
            UPDATE ae_rounds SET round_no=?,offers=?,rule=1
            WHERE player=? AND category=? AND round_no=? AND offers=? AND rule=1
            """,next.number,next.encoded(),original.owner,original.category.id(),original.number,original.encoded());
    }
    CompletableFuture<Round> load(UUID player, Category cat, BookPolicy rules) {
        return storage.run(db -> {
            checkPending(db,player);
            boolean unclaimed;
            try (var q=query(db,"SELECT 1 FROM ae_last_draw WHERE player=? AND redeemed=0",player);
                 var rs=q.executeQuery()) { unclaimed=rs.next(); }
            Round old=null;
            try (var q=query(db,"SELECT round_no,rule,offers FROM ae_rounds WHERE player=? AND category=?",player,cat.id());
                 var rs=q.executeQuery()) {
                if (rs.next()) {
                    if (rs.getInt(2)!=1) throw new SQLException("未知候选格式");
                    var offers=Arrays.stream(rs.getString(3).split(";",-1)).map(Offer::decode).toList();
                    old=new Round(player,cat,rs.getInt(1),offers,false,unclaimed);
                    if (rules.valid(cat,offers)) return old;
                }
            }
            var result=next(player,cat,old==null ? 1 : old.number+1,rules,old!=null,unclaimed);
            if (old==null) update(db,"INSERT INTO ae_rounds VALUES(?,?,1,1,?)",player,cat.id(),result.encoded());
            else advance(db,old,result);
            return result;
        });
    }

    CompletableFuture<Void> reserve(Intent op) {
        return storage.run(db -> {
            checkPending(db,op.player);
            if (op.original!=null) {
                try (var q=query(db,"SELECT 1 FROM ae_last_draw WHERE player=? AND operation=? AND snapshot=? AND redeemed=0",
                        op.player,op.original,op.snapshot());var rs=q.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("记录已更换或已领取");
                }
            }
            if (op.round!=null) {
                try (var q=query(db,"SELECT 1 FROM ae_rounds WHERE player=? AND category=? AND round_no=? AND rule=1 AND offers=?",
                        op.player,op.round.category.id(),op.round.number,op.round.encoded()); var rs=q.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("候选已更新，请重新选择");
                }
            }
            update(db,"""
                INSERT INTO ae_trades(operation,player,snapshot,round_no,choice,outcome,roll,changes,stage)
                VALUES(?,?,?,?,?,?,?,?,'PENDING')
                """,op.id,op.player,op.snapshot(),op.round==null?null:op.round.number,
                    op.choice,op.result.name(),op.roll,op.changes);
            if (op.amount>0) update(db,"INSERT INTO ae_payments(operation,amount,phase) VALUES(?,?,'INTENT')",op.id,op.amount);
            return null;
        });
    }

    enum Phase { INTENT, PAID, DECLINED, UNKNOWN, REFUNDING, REFUNDED, REFUND_FAILED }
    CompletableFuture<Void> phase(Intent op,Phase from,Phase to) {
        boolean allowed=switch(from) {
            case INTENT -> to==Phase.PAID || to==Phase.DECLINED || to==Phase.UNKNOWN;
            case PAID -> to==Phase.REFUNDING;
            case REFUNDING -> to==Phase.REFUNDED || to==Phase.REFUND_FAILED || to==Phase.UNKNOWN;
            default -> false;
        };
        if (!allowed) throw new IllegalArgumentException("非法支付状态");
        return storage.run(db->{
            update(db,"""
                UPDATE ae_payments SET phase=?,updated_at=CURRENT_TIMESTAMP WHERE operation=? AND amount=? AND phase=?
                AND EXISTS(SELECT 1 FROM ae_trades WHERE operation=? AND player=? AND stage='PENDING')
                """,to.name(),op.id,op.amount,from.name(),op.id,op.player);
            return null;
        });
    }

    // No retries on unknown delivery. The partial unique index also holds across restarts.
    CompletableFuture<Void> finish(Intent op, boolean delivered, BookPolicy rules) {
        return storage.run(db -> {
            if (op.amount>0) {
                try (var q=query(db,"SELECT phase FROM ae_payments WHERE operation=? AND amount=?",op.id,op.amount);
                     var rs=q.executeQuery()) {
                    if (!rs.next() || !(delivered ? "PAID".equals(rs.getString(1)):
                            Set.of("DECLINED","REFUNDED").contains(rs.getString(1))))
                        throw new SQLException("支付尚未核实");
                }
            }
            update(db,"""
                UPDATE ae_trades SET stage=? WHERE operation=? AND player=? AND stage='PENDING'
                AND snapshot=? AND outcome=? AND roll=? AND choice=? AND round_no IS ? AND changes=?
                """,delivered?"DONE":"ABORTED",op.id,op.player,op.snapshot(),op.result.name(),
                    op.roll,op.choice,op.round==null?null:op.round.number,op.changes);
            if (delivered && op.original!=null)
                update(db,"UPDATE ae_last_draw SET redeemed=1 WHERE player=? AND operation=? AND snapshot=? AND redeemed=0",
                        op.player,op.original,op.snapshot());
            if (delivered && op.round!=null) {
                var r=op.round;
                advance(db,r,next(op.player,r.category,r.number+1,rules,false,true));
                if (op.result==Result.DRAW) update(db,"""
                    INSERT INTO ae_last_draw VALUES(?,?,?,0)
                    ON CONFLICT(player) DO UPDATE SET operation=excluded.operation,snapshot=excluded.snapshot,redeemed=0
                    """,op.player,op.id,op.book.encode());
            }
            return null;
        });
    }
}
