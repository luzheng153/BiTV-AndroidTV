package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CardListDiffTest {

    private static CardItem video(String bvid, String title, String cover) {
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_VIDEO;
        c.bvid = bvid;
        c.title = title;
        c.cover = cover;
        return c;
    }

    @Test
    public void appendPageKeepsOldPrefixUntouched() {
        List<CardItem> oldItems = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2")));
        List<CardItem> newItems = Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2"),
                video("BV3", "C", "c3"), video("BV4", "D", "c4"));

        CardListDiff.Plan p = CardListDiff.plan(oldItems, newItems);

        assertFalse(p.fallbackReplace);
        assertEquals(2, p.keepCount);
        assertEquals(CardListDiff.CHANGE_NONE, p.changes[0]);
        assertEquals(CardListDiff.CHANGE_NONE, p.changes[1]);
    }

    @Test
    public void textOnlyChangeUsesPayloadAndCoverChangeFallsBackToFullBind() {
        List<CardItem> oldItems = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2")));
        CardItem sameCoverNewTitle = video("BV1", "A2", "c1");
        CardItem newCover = video("BV2", "B", "c2-new");
        List<CardItem> newItems = Arrays.asList(sameCoverNewTitle, newCover);

        CardListDiff.Plan p = CardListDiff.plan(oldItems, newItems);

        assertFalse(p.fallbackReplace);
        assertEquals(2, p.keepCount);
        assertEquals(CardListDiff.CHANGE_TEXT, p.changes[0]);
        assertEquals(CardListDiff.CHANGE_FULL, p.changes[1]);
    }

    @Test
    public void sameVisualFieldsOnlyReplacesModelWithoutRebind() {
        List<CardItem> oldItems = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1")));
        CardItem updated = video("BV1", "A", "c1");
        updated.progressMs = 12345;
        List<CardItem> newItems = Arrays.asList(updated);

        CardListDiff.Plan p = CardListDiff.plan(oldItems, newItems);

        assertFalse(p.fallbackReplace);
        assertEquals(1, p.keepCount);
        assertEquals(CardListDiff.CHANGE_NONE, p.changes[0]);
    }

    @Test
    public void shorterReplacementRemovesTailIncrementally() {
        List<CardItem> oldItems = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2"),
                video("BV3", "C", "c3")));
        List<CardItem> newItems = Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2"));

        CardListDiff.Plan p = CardListDiff.plan(oldItems, newItems);

        assertFalse(p.fallbackReplace);
        assertEquals(2, p.keepCount);
    }

    @Test
    public void reorderedOrDifferentPrefixFallsBackToFullReplace() {
        List<CardItem> oldItems = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2")));
        List<CardItem> reordered = Arrays.asList(
                video("BV2", "B", "c2"), video("BV1", "A", "c1"));
        List<CardItem> replaced = Arrays.asList(
                video("BV9", "X", "cx"));

        assertTrue(CardListDiff.plan(oldItems, reordered).fallbackReplace);
        assertTrue(CardListDiff.plan(oldItems, replaced).fallbackReplace);
    }

    @Test
    public void emptySideAndUnknownKeysAreSafe() {
        List<CardItem> oldItems = new ArrayList<>(Arrays.asList(video("BV1", "A", "c1")));
        CardItem noKey = new CardItem();
        noKey.type = CardItem.TYPE_TEXT;
        noKey.title = "text";

        assertFalse(CardListDiff.plan(new ArrayList<CardItem>(), oldItems).fallbackReplace);
        assertEquals(0, CardListDiff.plan(new ArrayList<CardItem>(), oldItems).keepCount);
        assertTrue(CardListDiff.plan(oldItems, Arrays.asList(noKey)).fallbackReplace);
    }

    @Test
    public void stableKeyCoversLivePgcFolderZoneUserAndDynamic() {
        CardItem live = new CardItem();
        live.type = CardItem.TYPE_LIVE;
        live.roomId = 88;
        assertEquals("l:88", CardListDiff.stableKey(live));

        CardItem pgc = new CardItem();
        pgc.epId = 77;
        assertEquals("e:77", CardListDiff.stableKey(pgc));

        CardItem folder = new CardItem();
        folder.type = CardItem.TYPE_FOLDER;
        folder.mediaId = 66;
        assertEquals("f:66", CardListDiff.stableKey(folder));

        CardItem zone = new CardItem();
        zone.type = CardItem.TYPE_ZONE;
        zone.zoneId = 5;
        assertEquals("z:5", CardListDiff.stableKey(zone));

        CardItem user = new CardItem();
        user.type = CardItem.TYPE_USER;
        user.mid = 44;
        assertEquals("u:44", CardListDiff.stableKey(user));

        CardItem dyn = new CardItem();
        dyn.type = CardItem.TYPE_TEXT;
        dyn.dynId = 33;
        assertEquals("d:33", CardListDiff.stableKey(dyn));
    }

    @Test
    public void relativeTimeTextChangeAcrossDayIsDetectedEvenWithSameTimestamp() {
        CardItem oldItem = video("BV1", "A", "c1");
        oldItem.pubAt = 1700000000L;
        oldItem.renderedTail = "今天 20:15";
        CardItem newItem = video("BV1", "A", "c1");
        newItem.pubAt = 1700000000L;

        CardListDiff.Plan p = CardListDiff.plan(
                new ArrayList<>(Arrays.asList(oldItem)),
                Arrays.asList(newItem),
                Arrays.asList("昨天 20:15"));

        assertFalse(p.fallbackReplace);
        assertEquals(CardListDiff.CHANGE_TEXT, p.changes[0]);
    }

    @Test
    public void sameObjectRestoredOnNextDayStillRefreshesRelativeText() {
        CardItem item = video("BV1", "A", "c1");
        item.watchAt = 1700000000L;
        item.renderedTail = "今天 20:15";

        assertEquals(CardListDiff.CHANGE_TEXT,
                CardListDiff.classify(item, item, "昨天 20:15"));
    }

    @Test
    public void applyMutatesDataAndBuildsInsertAndRemoveOps() {
        List<CardItem> data = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2")));
        List<CardItem> appended = Arrays.asList(
                video("BV1", "A2", "c1"), video("BV2", "B", "c2"),
                video("BV3", "C", "c3"));

        CardListDiff.ApplyResult added = CardListDiff.apply(data, appended, null);

        assertFalse(added.fallbackReplace);
        assertEquals(3, data.size());
        assertEquals("A2", data.get(0).title);
        assertEquals("BV3", data.get(2).bvid);
        assertEquals(2, added.ops.size());
        assertEquals(CardListDiff.OP_CHANGE_TEXT, added.ops.get(0).kind);
        assertEquals(0, added.ops.get(0).start);
        assertEquals(CardListDiff.OP_INSERT, added.ops.get(1).kind);
        assertEquals(2, added.ops.get(1).start);
        assertEquals(1, added.ops.get(1).count);

        List<CardItem> shortened = Arrays.asList(
                video("BV1", "A2", "c1"), video("BV2", "B", "c2"));
        CardListDiff.ApplyResult removed = CardListDiff.apply(data, shortened, null);

        assertFalse(removed.fallbackReplace);
        assertEquals(2, data.size());
        assertEquals(1, removed.ops.size());
        assertEquals(CardListDiff.OP_REMOVE, removed.ops.get(0).kind);
        assertEquals(2, removed.ops.get(0).start);
        assertEquals(1, removed.ops.get(0).count);
    }

    @Test
    public void applyFallbackLeavesDataForCallerClearAndAdd() {
        List<CardItem> data = new ArrayList<>(Arrays.asList(
                video("BV1", "A", "c1"), video("BV2", "B", "c2")));
        List<CardItem> reordered = Arrays.asList(
                video("BV2", "B", "c2"), video("BV1", "A", "c1"));

        CardListDiff.ApplyResult result = CardListDiff.apply(data, reordered, null);

        assertTrue(result.fallbackReplace);
        assertTrue(result.ops.isEmpty());
        assertEquals("BV1", data.get(0).bvid);
    }
}
