package cn.artefact.enchanted;

import java.util.*;
import org.bukkit.event.inventory.InventoryAction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static cn.artefact.enchanted.BookCodec.Type.*;
import static cn.artefact.enchanted.MagicBook.Result.*;
import static cn.artefact.enchanted.InputSlots.*;

class InputSlotsTest {
    @Test void realInputsNeverOverlapControls() {
        var style=ConfigSet.style();
        for (boolean table:List.of(false,true)) {
            var layout=table?style.table:style.desk;
            for (int slot:cells(table)) {
                assertEquals(slot,layout.logical(layout.buttons().get(slot).slot()));
                assertFalse(Set.of(25,31,40,49).contains(slot));
            }
        }
        for (int retired:List.of(37,38,39)) assertEquals(-1,style.desk.logical(retired));
    }
    @Test void inscribeOnlyInRespectiveSlots() {
        assertTrue(accepts(false,null,19,null));
        assertTrue(accepts(false,null,21,WRITTEN));
        assertTrue(accepts(false,null,23,RUNE));
        assertFalse(accepts(false,null,19,WRITTEN));
        assertFalse(accepts(false,null,23,DUST));
        assertFalse(accepts(false,null,40,null));
    }
    @Test void switchPreservesOnlyCompatibleStacks() {
        assertTrue(accepts(false,REDUCE,21,WRITTEN));
        assertTrue(accepts(false,REDUCE,23,DUST));
        assertFalse(accepts(false,REDUCE,23,RUNE));
        assertFalse(accepts(false,REDUCE,19,null));
        assertTrue(accepts(false,EXTRACT,19,null));
        assertFalse(accepts(false,EXTRACT,23,DUST));
        assertTrue(accepts(false,MagicBook.Result.UPGRADE,23,BookCodec.Type.UPGRADE));
        assertFalse(accepts(false,MagicBook.Result.EXPAND,23,BookCodec.Type.UPGRADE));
        assertTrue(accepts(false,MagicBook.Result.EXPAND,23,BookCodec.Type.EXPAND));
    }
    @Test void tableCanReplaceTokenWithoutReopening() {
        for (var t:BookCodec.Type.values())
            assertEquals(Set.of(BLANK,BookCodec.Type.REVERSE,BookCodec.Type.REBIRTH).contains(t),
                    accepts(true,MagicBook.Result.REVERSE,13,t));
        assertFalse(accepts(true,null,4,BLANK));
        assertFalse(accepts(true,null,13,null));
    }
    @Test void mergeTakesThreeAcrossStacksAndReturnsExcess() {
        for (int slot:DESK) assertTrue(accepts(false,MERGE,slot,WRITTEN));
        for (int a=0;a<=8;a++) for (int b=0;b<=8;b++) for (int c=0;c<=8;c++) {
            int selected=0,remaining=0;
            for (int n:List.of(a,b,c)) {
                int use=mergeQuantity(selected,n);
                assertTrue(use>=0 && use<=n);
                selected+=use;
                remaining+=n-use;
            }
            assertEquals(Math.min(3,a+b+c),selected);
            assertEquals(a+b+c,remaining+selected);
        }
    }
    @Test void shiftConservesQuantityWithPartialRoom() {
        for (int n=1;n<=64;n++) for (int occupied=0;occupied<=64;occupied++) {
            int moved=transfer(n,occupied,64);
            assertTrue(moved>=0 && moved<=n);
            assertEquals(Math.min(64,occupied+n),occupied+moved);
        }
        assertEquals(0,transfer(1,1,1));
    }
    @Test void ordinaryClickExcludesCopiesAndCrossInventoryMoves() {
        assertTrue(Stations.ordinary(InventoryAction.PLACE_ONE));
        assertTrue(Stations.ordinary(InventoryAction.PICKUP_HALF));
        for (var action:List.of(InventoryAction.CLONE_STACK,InventoryAction.MOVE_TO_OTHER_INVENTORY,
                InventoryAction.COLLECT_TO_CURSOR,InventoryAction.HOTBAR_SWAP,InventoryAction.DROP_ALL_SLOT))
            assertFalse(Stations.ordinary(action));
    }
    @Test void onlyExactNiIdentityWithOptionalMatchingCe() {
        for (var ids:List.of(List.of(Gear.DAGGER),List.of(Gear.DAGGER,Gear.MODEL))) {
            assertTrue(Gear.pilot(new ExternalIds(ids,List.of()),"TRIDENT",1));
            assertFalse(Gear.pilot(new ExternalIds(ids,List.of("NeigeItems")),"TRIDENT",1));
            assertFalse(Gear.pilot(new ExternalIds(ids,List.of()),"IRON_SWORD",1));
            assertFalse(Gear.pilot(new ExternalIds(ids,List.of()),"TRIDENT",2));
        }
        for (var ids:List.of(List.of(Gear.MODEL),List.of("ni:dagger_iron"),List.of(Gear.DAGGER,"ce:weapons:other")))
            assertFalse(Gear.pilot(new ExternalIds(ids,List.of()),"TRIDENT",1));
    }
    @Test void pilotStartsAtOneCanExpandOnceAndPreservesOriginalLimits() {
        var config=ConfigSet.gear();
        assertTrue(config.daggerEnabled);
        var p=config.policy(Gear.DAGGER,"unbreaking"::equals,(a,b)->false);
        var gear=new SlotReport(Gear.DAGGER,Gear.RULE,config.base,config.cap,0,1,"");
        assertEquals(1,gear.capacity());
        var old=Map.of("sharpness",1);
        assertEquals(1,p.predict(gear,old,new SlotPolicy.Change(SlotPolicy.Operation.EXPAND,"",0)).extra());
        assertThrows(IllegalArgumentException.class,()->p.predict(gear,old,new SlotPolicy.Change(SlotPolicy.Operation.PUT,"smite",1)));
        assertEquals(2,p.predict(gear,old,new SlotPolicy.Change(SlotPolicy.Operation.PUT,"sharpness",2)).levels().get("sharpness"));
    }
}
