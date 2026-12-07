package dev.combatprototype.latency;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RelatedDamageLedgerTest {
    @Test void linkedLossIsConsumedExactlyOnceAfterOwnerCommits(){
        var ledger=new DamageLedger<String>(100,10);var parent=ledger.record(10,10,false,"punch");var child=ledger.record(11,5,false,"wall");
        assertFalse(ledger.consumeRelated(parent,child));assertTrue(ledger.commit(ledger.reserve(parent)));
        assertTrue(ledger.consumeRelated(parent,child));assertFalse(ledger.consumeRelated(parent,child));assertTrue(ledger.isCommitted(child));
    }
    @Test void forgedEqualEntriesAndOtherLedgersDoNotGrantRefunds(){
        var a=new DamageLedger<String>(100,10);var p=a.record(10,10,false,"p");var c=a.record(11,5,false,"c");a.commit(a.reserve(p));
        assertFalse(a.consumeRelated(new DamageLedger.Hit<>(p.id(),p.tick(),p.healthLoss(),p.fall(),p.context()),c));
        assertFalse(a.consumeRelated(p,new DamageLedger.Hit<>(c.id(),c.tick(),c.healthLoss(),c.fall(),c.context())));
        var b=new DamageLedger<String>(100,10);assertFalse(b.consumeRelated(p,c));assertFalse(a.consumeRelated(p,p));
    }
    @Test void pendingClaimAndExpiredOrClearedHistoryCannotBeConsumed(){
        var a=new DamageLedger<String>(10,10);var p=a.record(10,10,false,"p");var c=a.record(11,5,false,"c");a.commit(a.reserve(p));
        var pending=a.reserve(c);assertFalse(a.consumeRelated(p,c));a.abort(pending);a.prune(30);assertFalse(a.consumeRelated(p,c));
        a.clear();assertFalse(a.consumeRelated(p,c));assertFalse(a.consumeRelated(null,null));
    }
}
