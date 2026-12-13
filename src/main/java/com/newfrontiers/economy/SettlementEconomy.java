package com.newfrontiers.economy;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Persistent economic account for one settlement: abstract stock plus production rules. */
public final class SettlementEconomy {
    private final UUID settlementId;
    private final StockLedger ledger;
    private final List<ProductionRule> rules;

    public SettlementEconomy(UUID settlementId, StockLedger ledger, List<ProductionRule> rules) {
        this.settlementId = Objects.requireNonNull(settlementId, "settlementId");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.rules = List.copyOf(rules == null ? List.of() : rules);
        Set<String> ids = new HashSet<>();
        for (ProductionRule rule : this.rules) {
            if (!settlementId.equals(rule.settlementId())) {
                throw new IllegalArgumentException("rule " + rule.id() + " belongs to another settlement");
            }
            if (!ids.add(rule.id())) {
                throw new IllegalArgumentException("duplicate production rule id: " + rule.id());
            }
        }
    }

    public static SettlementEconomy createDefault(UUID settlementId) {
        return new SettlementEconomy(settlementId, new StockLedger(), ProductionRule.defaultsFor(settlementId));
    }

    public UUID settlementId() {
        return settlementId;
    }

    public StockLedger ledger() {
        return ledger;
    }

    public List<ProductionRule> rules() {
        return rules;
    }

    public Optional<ProductionRule> rule(String ruleId) {
        return rules.stream().filter(rule -> rule.id().equals(ruleId)).findFirst();
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.put("stock", ledger.toTag());
        ListTag ruleList = new ListTag();
        for (ProductionRule rule : rules) {
            ruleList.add(rule.toTag());
        }
        tag.put("rules", ruleList);
        return tag;
    }

    public static SettlementEconomy fromTag(CompoundTag tag, UUID expectedSettlementId) throws EconomyDataException {
        if (tag == null) {
            throw new EconomyDataException("settlement economy is missing");
        }
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) {
            throw new EconomyDataException("settlement economy settlement id is missing");
        }
        UUID settlementId = tag.getUUID("settlementId");
        if (expectedSettlementId != null && !expectedSettlementId.equals(settlementId)) {
            throw new EconomyDataException("settlement economy id mismatch");
        }
        if (!tag.contains("stock", Tag.TAG_COMPOUND)) {
            throw new EconomyDataException("settlement economy stock is missing");
        }
        StockLedger ledger = StockLedger.fromTag(tag.getCompound("stock"));
        List<ProductionRule> rules = new java.util.ArrayList<>();
        if (tag.contains("rules", Tag.TAG_LIST)) {
            ListTag list = tag.getList("rules", Tag.TAG_COMPOUND);
            for (int index = 0; index < list.size(); index++) {
                rules.add(ProductionRule.fromTag(list.getCompound(index)));
            }
        }
        return new SettlementEconomy(settlementId, ledger, rules);
    }

    public SettlementEconomy withRules(List<ProductionRule> replacement) {
        return new SettlementEconomy(settlementId, ledger, replacement);
    }
}
