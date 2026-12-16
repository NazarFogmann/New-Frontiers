// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

class CityBlueprintPersistenceTest {
    private static final UUID SID = UUID.fromString("00000000-0000-0000-0000-000000000921");

    private static NewFrontiersWorldData emptyWithSettlement() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(SID, "PersistTest", "newfrontiers:north_american",
                "newfrontiers:new_world_union", net.minecraft.world.level.Level.OVERWORLD,
                new BlockPos(10, 70, 20), SettlementStage.CAMP, 1, 1L));
        return data;
    }

    @Test
    void largeCompressedArchiveSurvivesSaveAndReloadBeyondNbtStringLimit() throws Exception {
        NewFrontiersWorldData data = emptyWithSettlement();
        String archiveJson = "{\"archiveSchemaVersion\":1,\"settlementId\":\"" + SID
                + "\",\"currentRevision\":1,\"stage\":\"PLANNED\",\"revisions\":[{\"revision\":1,"
                + "\"blueprint\":{\"padding\":\"" + "a".repeat(150_000) + "\"}}]}";
        assertTrue(archiveJson.length() > 65_535);
        data.putSettlementBlueprintArchive(SID, archiveJson);
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals(0, loaded.rejectedCount());
        assertEquals(archiveJson, loaded.settlementBlueprintArchive(SID).orElse(""));
        assertEquals(34, com.newfrontiers.construction.SettlementBuildingCap.limitFor(
                loadedWithGen2Capacity(), SID));
    }

    private static NewFrontiersWorldData loadedWithGen2Capacity() throws Exception {
        NewFrontiersWorldData data = emptyWithSettlement();
        data.putSettlementBlueprintArchive(SID, "{\"revisions\":[{\"blueprint\":{\"capacity\":{\"totalReserved\":34}}}]}");
        return data;
    }

    @Test
    void malformedArchiveRecordIsQuarantinedWithoutBreakingLoad() throws Exception {
        NewFrontiersWorldData data = emptyWithSettlement();
        data.putSettlementBlueprintArchive(SID, "{\"ok\":true}");
        CompoundTag saved = data.save(new CompoundTag(), null);
        ListTag list = (ListTag) saved.get("settlementBlueprints");
        CompoundTag entry = (CompoundTag) list.get(0);
        entry.putByteArray("jsonGzip", new byte[] {1, 2, 3, 4, 5});
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertTrue(loaded.rejectedCount() >= 1);
        assertTrue(loaded.settlementBlueprintArchive(SID).isEmpty());
        assertTrue(loaded.get(SID).isPresent());
    }
}
