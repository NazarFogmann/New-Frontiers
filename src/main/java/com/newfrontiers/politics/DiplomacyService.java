package com.newfrontiers.politics;

import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;

/**
 * Server-side diplomacy facade. Persistent world values take precedence over reloadable defaults.
 * Same-bloc pairs are implicitly allied at +100 and are not stored as self-pairs.
 */
public final class DiplomacyService {
    private static DiplomacyService current;

    private final SettlementService settlements;

    private DiplomacyService(SettlementService settlements) {
        this.settlements = settlements;
    }

    public static DiplomacyService load(SettlementService settlements) {
        DiplomacyService service = new DiplomacyService(settlements);
        current = service;
        return service;
    }

    public static Optional<DiplomacyService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public int relation(ResourceLocation blocA, ResourceLocation blocB) {
        if (blocA == null || blocB == null) {
            return 0;
        }
        if (blocA.equals(blocB)) {
            return 100;
        }
        return settlements.worldData()
                .storedRelation(DiplomacyKey.of(blocA, blocB))
                .orElseGet(() -> PoliticalRegistry.current().defaultRelation(blocA, blocB));
    }

    public boolean isStored(ResourceLocation blocA, ResourceLocation blocB) {
        return blocA != null && blocB != null && !blocA.equals(blocB)
                && settlements.worldData().storedRelation(DiplomacyKey.of(blocA, blocB)).isPresent();
    }

    public RelationChange set(ResourceLocation blocA, ResourceLocation blocB, int value)
            throws SettlementDataException {
        validatePair(blocA, blocB);
        if (value < -100 || value > 100) {
            throw new SettlementDataException("relation must be in [-100, 100]");
        }
        int old = relation(blocA, blocB);
        settlements.worldData().setRelation(DiplomacyKey.of(blocA, blocB), value);
        return new RelationChange(old, value, value - old);
    }

    public RelationChange adjust(ResourceLocation blocA, ResourceLocation blocB, int delta)
            throws SettlementDataException {
        validatePair(blocA, blocB);
        int old = relation(blocA, blocB);
        int updated = Math.max(-100, Math.min(100, old + delta));
        settlements.worldData().setRelation(DiplomacyKey.of(blocA, blocB), updated);
        return new RelationChange(old, updated, updated - old);
    }

    public List<RelationView> snapshot() {
        PoliticalRegistry registry = PoliticalRegistry.current();
        List<PoliticalBloc> blocs = registry.blocs();
        List<RelationView> result = new ArrayList<>();
        for (int i = 0; i < blocs.size(); i++) {
            for (int j = i + 1; j < blocs.size(); j++) {
                ResourceLocation a = blocs.get(i).id();
                ResourceLocation b = blocs.get(j).id();
                result.add(new RelationView(a, b, relation(a, b), isStored(a, b),
                        registry.defaultRelation(a, b)));
            }
        }
        result.sort(Comparator.comparing(view -> view.a().toString() + "|" + view.b().toString()));
        return result;
    }

    public void validatePair(ResourceLocation blocA, ResourceLocation blocB) throws SettlementDataException {
        if (blocA == null || blocB == null) {
            throw new SettlementDataException("both bloc ids are required");
        }
        if (blocA.equals(blocB)) {
            throw new SettlementDataException("same-bloc relations are implicit and cannot be stored");
        }
        if (PoliticalRegistry.current().bloc(blocA).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + blocA);
        }
        if (PoliticalRegistry.current().bloc(blocB).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + blocB);
        }
    }

    public record RelationChange(int oldValue, int newValue, int appliedDelta) {
    }

    public record RelationView(ResourceLocation a, ResourceLocation b, int value, boolean stored, int defaultValue) {
    }
}
