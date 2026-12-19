// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.politics.PoliticalRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side facade over the persistent settlement registry.
 *
 * <p>The service is created once when the server starts and cleared when it stops. All methods are
 * expected to be called on the server thread. It never loads a chunk and never exposes mutable
 * record objects.</p>
 */
public final class SettlementService {
    public static final SettlementStage INITIAL_STAGE = SettlementStage.CAMP;
    public static final int INITIAL_POPULATION = 1;

    private static final Logger LOGGER = LoggerFactory.getLogger(SettlementService.class);
    private static final Comparator<SettlementRecord> DISPLAY_ORDER =
            Comparator.comparing(SettlementRecord::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(record -> record.id().toString());

    private static SettlementService current;

    private final NewFrontiersWorldData data;

    private SettlementService(NewFrontiersWorldData data) {
        this.data = data;
    }

    /** Loads (or creates) the overworld registry and makes it the active service. */
    public static SettlementService load(MinecraftServer server) {
        NewFrontiersWorldData data = server.overworld()
                .getDataStorage()
                .computeIfAbsent(NewFrontiersWorldData.factory(), NewFrontiersWorldData.DATA_NAME);
        SettlementService service = new SettlementService(data);
        current = service;

        if (data.wasMigrated()) {
            backupMigratedFile(server, data);
        }

        if (data.isReadOnly()) {
            LOGGER.error(
                    "Settlement registry loaded READ-ONLY (schema {}): {}",
                    data.schemaVersion(),
                    data.loadError());
        } else {
            LOGGER.info(
                    "Registry ready: schema {}, {} settlement(s), {} NPC(s), {} economy account(s), {} quarantined",
                    data.schemaVersion(),
                    data.settlementCount(),
                    data.npcCount(),
                    data.economies().size(),
                    data.rejectedCount());
        }

        for (NewFrontiersWorldData.RejectedRecord rejected : data.rejectedRecords()) {
            LOGGER.warn("Quarantined world record: {}", rejected.reason());
        }
        return service;
    }

    private static void backupMigratedFile(MinecraftServer server, NewFrontiersWorldData data) {
        Path source = server.getWorldPath(LevelResource.ROOT)
                .resolve("data")
                .resolve(NewFrontiersWorldData.DATA_NAME + ".dat");
        if (!Files.exists(source)) {
            LOGGER.warn("Migration backup skipped: {} does not exist", source);
            return;
        }
        Path backup = source.resolveSibling(source.getFileName() + ".schema-" + data.migratedFromVersion()
                + ".bak-" + System.currentTimeMillis());
        try {
            Files.copy(source, backup);
            LOGGER.info("Migration backup written to {}", backup);
        } catch (IOException e) {
            data.blockWrites("migration backup failed: " + e.getMessage());
            LOGGER.error("Could not write migration backup; registry is now read-only", e);
        }
    }

    public NewFrontiersWorldData worldData() {
        return data;
    }

    public static Optional<SettlementService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    /**
     * Creates a settlement by deriving the political bloc from the validated culture profile.
     */
    public SettlementRecord create(
            String name,
            String cultureId,
            ResourceKey<Level> dimension,
            BlockPos center,
            long foundedTick) throws SettlementDataException {
        ResourceLocation rawCulture = ResourceLocation.tryParse(ContentIds.normalize(cultureId));
        if (rawCulture == null) {
            throw new SettlementDataException("invalid culture id: " + cultureId);
        }
        var profile = PoliticalRegistry.current().culture(rawCulture)
                .orElseThrow(() -> new SettlementDataException("unknown culture: " + cultureId));
        return create(name, profile.id().toString(), profile.blocId().toString(), dimension, center, foundedTick);
    }

    /**
     * Creates and persists a new settlement.
     *
     * @throws SettlementDataException if the registry is read-only, the identity is invalid, or the
     *         record cannot be accepted
     * @throws IllegalArgumentException if any field is invalid
     */
    public SettlementRecord create(
            String name,
            String cultureId,
            String factionId,
            ResourceKey<Level> dimension,
            BlockPos center,
            long foundedTick) throws SettlementDataException {
        ResourceLocation rawCulture = ResourceLocation.tryParse(ContentIds.normalize(cultureId));
        ResourceLocation rawBloc = ResourceLocation.tryParse(ContentIds.normalize(factionId));
        if (rawCulture == null || rawBloc == null) {
            throw new SettlementDataException("invalid culture or bloc id");
        }
        PoliticalRegistry.IdentityResult identity =
                PoliticalRegistry.current().validateIdentity(rawCulture, rawBloc);
        if (!identity.isValid()) {
            throw new SettlementDataException("invalid settlement identity: " + identity.status()
                    + (identity.message().isBlank() ? "" : " (" + identity.message() + ")"));
        }

        UUID id;
        do {
            id = UUID.randomUUID();
        } while (data.get(id).isPresent());

        SettlementRecord record = new SettlementRecord(
                id,
                name,
                cultureId,
                factionId,
                dimension,
                center,
                INITIAL_STAGE,
                INITIAL_POPULATION,
                foundedTick);
        data.add(record);
        // Explicitly persist the initial treasury for genuinely new settlements; later loads must
        // never mint a default for a corrupt or quarantined account.
        data.ensureEconomy(id);
        // Durable founder identity makes persisted population authoritative from creation onward.
        com.newfrontiers.npc.NpcRecord founder = new com.newfrontiers.npc.NpcRecord(
                UUID.nameUUIDFromBytes(("newfrontiers:founder:" + id).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                id, "Founder", cultureId, factionId, "", dimension, center, null,
                com.newfrontiers.npc.NpcNeeds.initial(), com.newfrontiers.npc.NpcLifeState.ALIVE, null,
                foundedTick);
        data.addNpc(founder);
        SettlementPopulationService.syncPopulation(data, id, foundedTick);
        return record;
    }

    /**
     * Changes a settlement culture and derives its bloc. The caller must ensure NPC identity
     * consistency; Phase 3 command code rejects conversion when resident NPCs would become
     * contradictory. The persistent UUID and all other fields are preserved.
     */
    public SettlementRecord setCulture(UUID settlementId, String newCulture)
            throws SettlementDataException {
        SettlementRecord record = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        ResourceLocation rawCulture = ResourceLocation.tryParse(ContentIds.normalize(newCulture));
        if (rawCulture == null) {
            throw new SettlementDataException("invalid culture id: " + newCulture);
        }
        var profile = PoliticalRegistry.current().culture(rawCulture)
                .orElseThrow(() -> new SettlementDataException("unknown culture: " + newCulture));
        SettlementRecord updated = record.withIdentity(profile.id().toString(), profile.blocId().toString());
        if (updated.equals(record)) {
            return record;
        }
        data.update(updated);
        return updated;
    }

    public List<SettlementRecord> list() {
        return data.settlements().stream().sorted(DISPLAY_ORDER).toList();
    }

    public List<SettlementRecord> allIncludingDestroyed() {
        return data.allSettlementRecords().stream().sorted(DISPLAY_ORDER).toList();
    }

    public SettlementRecord setFaction(UUID settlementId, String newFactionId)
            throws SettlementDataException {
        SettlementRecord record = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.isSettlementLiquidating(settlementId) || data.isSettlementDestroyed(settlementId)) {
            throw new SettlementDataException("destroyed/liquidating settlement ownership cannot change");
        }
        String normalized;
        try {
            normalized = ContentIds.normalize(newFactionId);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid faction id: " + newFactionId, e);
        }
        ResourceLocation faction = ResourceLocation.tryParse(normalized);
        boolean unaffiliated = com.newfrontiers.cartography.MapSnapshotBuilder.UNAFFILIATED.equals(normalized)
                || "newfrontiers:neutral".equals(normalized);
        if (faction == null || (!unaffiliated && PoliticalRegistry.current().bloc(faction).isEmpty())) {
            throw new SettlementDataException("unknown faction: " + newFactionId);
        }
        if (record.factionId().equals(normalized)) return record;
        SettlementRecord updated;
        try {
            updated = new SettlementRecord(record.id(), record.name(), record.cultureId(), normalized,
                    record.dimension(), record.center(), record.stage(), record.population(), record.foundedTick());
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid settlement ownership update: " + e.getMessage(), e);
        }
        data.update(updated);
        return updated;
    }

    /**
     * Deterministic test-only fault injection point (package-private, never exposed to commands or
     * production configuration). Receives 0 after settlement ownership mutation and N after the Nth
     * resident update; throwing invokes the normal capture rollback path.
     */
    static volatile java.util.function.IntConsumer captureFaultInjector;

    /**
     * Explicit capture transition: ownership moves to another faction while the settlement, its
     * StockLedger, lifecycle and normal economic simulation remain intact. No liquidation record or
     * destruction payout is created.
     */
    public SettlementRecord capture(UUID settlementId, String capturingFactionId, long tick)
            throws SettlementDataException {
        SettlementRecord record = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.isSettlementLiquidating(settlementId) || data.isSettlementDestroyed(settlementId)) {
            throw new SettlementDataException("destroyed/liquidating settlement cannot be captured");
        }
        if (data.liquidationRecord(settlementId).isPresent()) {
            throw new SettlementDataException("settlement with liquidation record cannot be captured");
        }
        String normalized;
        try {
            normalized = ContentIds.normalize(capturingFactionId);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid capturing faction id: " + capturingFactionId, e);
        }
        ResourceLocation faction = ResourceLocation.tryParse(normalized);
        boolean unaffiliated = com.newfrontiers.cartography.MapSnapshotBuilder.UNAFFILIATED.equals(normalized)
                || "newfrontiers:neutral".equals(normalized);
        if (faction == null || (!unaffiliated && PoliticalRegistry.current().bloc(faction).isEmpty())) {
            throw new SettlementDataException("unknown capturing faction: " + capturingFactionId);
        }
        if (record.factionId().equals(normalized)) {
            throw new SettlementDataException("capturing faction must differ from current owner: " + normalized);
        }
        // Prepare all mutations before applying so validation failures never partially mutate state.
        SettlementRecord updated;
        try {
            updated = new SettlementRecord(record.id(), record.name(), record.cultureId(), normalized,
                    record.dimension(), record.center(), record.stage(), record.population(), record.foundedTick());
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid settlement ownership update: " + e.getMessage(), e);
        }
        java.util.List<NpcRecord> originalNpcs = new java.util.ArrayList<>();
        java.util.List<NpcRecord> updatedNpcs = new java.util.ArrayList<>();
        for (NpcRecord npc : data.npcsForSettlement(settlementId)) {
            if (!npc.isResident() || npc.factionId().equals(normalized)) continue;
            originalNpcs.add(npc);
            updatedNpcs.add(npc.withFaction(normalized));
        }
        String key = "settlement-capture:" + settlementId + ":" + record.factionId() + ":" + normalized;
        boolean receiptApplied = data.isOperationApplied(key);
        boolean settlementUpdated = false;
        int npcsUpdated = 0;
        try {
            data.update(updated);
            settlementUpdated = true;
            java.util.function.IntConsumer hook = captureFaultInjector;
            if (hook != null) hook.accept(0);
            for (NpcRecord npc : updatedNpcs) {
                data.updateNpc(npc);
                npcsUpdated++;
                if (hook != null) hook.accept(npcsUpdated);
            }
            if (!receiptApplied) {
                data.recordOperationApplied(key, "settlement-capture", Math.max(0L, tick));
            }
        } catch (SettlementDataException | RuntimeException failure) {
            // Atomic rollback: restore political affiliation and ownership to their pre-capture state.
            for (int i = npcsUpdated - 1; i >= 0; i--) {
                try {
                    data.updateNpc(originalNpcs.get(i));
                } catch (SettlementDataException | RuntimeException rollbackError) {
                    failure.addSuppressed(rollbackError);
                }
            }
            if (settlementUpdated) {
                try {
                    data.update(record);
                } catch (SettlementDataException | RuntimeException rollbackError) {
                    failure.addSuppressed(rollbackError);
                }
            }
            if (failure instanceof SettlementDataException sde) throw sde;
            throw new SettlementDataException("capture failed atomically: " + failure.getMessage(), failure);
        }
        return updated;
    }

    public SettlementRecord captureSettlement(UUID settlementId, String capturingFactionId, long tick)
            throws SettlementDataException {
        return capture(settlementId, capturingFactionId, tick);
    }

    public SettlementRecord rename(UUID settlementId, String newName) throws SettlementDataException {
        SettlementRecord record = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        SettlementRecord updated;
        try {
            updated = new SettlementRecord(record.id(), newName, record.cultureId(), record.factionId(),
                    record.dimension(), record.center(), record.stage(), record.population(), record.foundedTick());
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid settlement name: " + e.getMessage(), e);
        }
        if (updated.equals(record)) return record;
        data.update(updated);
        return updated;
    }

    /** Administrative stage change used by Phase 4 construction diagnostics. */
    public SettlementRecord setStage(UUID settlementId, SettlementStage stage)
            throws SettlementDataException {
        SettlementRecord record = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        SettlementRecord updated = record.withStage(stage);
        if (updated.equals(record)) {
            return record;
        }
        data.update(updated);
        return updated;
    }

    public Optional<SettlementRecord> get(UUID id) {
        return data.get(id);
    }

    public Optional<SettlementRecord> delete(UUID id) throws SettlementDataException {
        com.newfrontiers.military.MilitarySupportService support =
                com.newfrontiers.military.MilitarySupportService.current().orElse(null);
        if (support != null && support.data() == data) {
            support.prepareSettlementDeletion(id);
        }
        com.newfrontiers.warfare.FactionWarfareService warfare =
                com.newfrontiers.warfare.FactionWarfareService.current().orElse(null);
        if (warfare != null && warfare.data() == data) {
            warfare.prepareSettlementDeletion(id);
        }
        return data.remove(id);
    }

    public int count() {
        return data.settlementCount();
    }

    public int rejectedCount() {
        return data.rejectedCount();
    }

    public int schemaVersion() {
        return data.schemaVersion();
    }

    public boolean isWritable() {
        return !data.isReadOnly();
    }

    public String loadError() {
        return data.loadError();
    }
}
