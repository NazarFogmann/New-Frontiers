// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.planning.CityBlueprint;
import com.newfrontiers.planning.CityPlanService;
import com.newfrontiers.planning.PlannerConfig;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

/** Inspectable commands for the settlement generation-2 organic planner and lifecycle. */
public final class CityPlanCommands {
    private static final String PREFIX = "[New Frontiers] ";

    private CityPlanCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("cityplan")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("analyze")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ctx -> analyze(ctx, 48))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(8, 96))
                                        .executes(ctx -> analyze(ctx, IntegerArgumentType.getInteger(ctx, "radius"))))))
                .then(Commands.literal("generate")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ctx -> generate(ctx, null, null))
                                .then(Commands.argument("seed", LongArgumentType.longArg(1))
                                        .executes(ctx -> generate(ctx, LongArgumentType.getLong(ctx, "seed"), null)))))
                .then(Commands.literal("generatewith")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("seed", LongArgumentType.longArg(1))
                                        .then(Commands.argument("config_json", StringArgumentType.greedyString())
                                                .executes(ctx -> generate(ctx, LongArgumentType.getLong(ctx, "seed"),
                                                        StringArgumentType.getString(ctx, "config_json")))))))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ctx -> inspect(ctx, 0))
                                .then(Commands.argument("revision", IntegerArgumentType.integer(1))
                                        .executes(ctx -> inspect(ctx, IntegerArgumentType.getInteger(ctx, "revision"))))))
                .then(Commands.literal("show")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ctx -> show(ctx, 0))
                                .then(Commands.argument("revision", IntegerArgumentType.integer(1))
                                        .executes(ctx -> show(ctx, IntegerArgumentType.getInteger(ctx, "revision"))))))
                .then(Commands.literal("compare")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("from", IntegerArgumentType.integer(0))
                                        .then(Commands.argument("to", IntegerArgumentType.integer(0))
                                                .executes(CityPlanCommands::compare)))))
                .then(Commands.literal("validate")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ctx -> validate(ctx, 0))
                                .then(Commands.argument("revision", IntegerArgumentType.integer(1))
                                        .executes(ctx -> validate(ctx, IntegerArgumentType.getInteger(ctx, "revision"))))))
                .then(Commands.literal("export")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("path", StringArgumentType.greedyString())
                                        .executes(CityPlanCommands::export))))
                .then(Commands.literal("plots")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::plots)))
                .then(Commands.literal("roads")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::roads)))
                .then(Commands.literal("perimeter")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::perimeter)))
                .then(Commands.literal("terrain")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ctx -> terrain(ctx, 0))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(8, 96))
                                        .executes(ctx -> terrain(ctx, IntegerArgumentType.getInteger(ctx, "radius"))))))
                .then(Commands.literal("status")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::status)))
                .then(Commands.literal("prepare")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::prepare)))
                .then(Commands.literal("reconcile")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::reconcile)))
                .then(Commands.literal("planbarn")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(CityPlanCommands::planBarn)))
                .then(Commands.literal("buildplot")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("plot", StringArgumentType.word())
                                        .executes(CityPlanCommands::buildPlot))))
                .then(Commands.literal("previewat")
                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                        .executes(CityPlanCommands::previewAt))))
                .then(Commands.literal("config")
                        .then(Commands.literal("show").executes(CityPlanCommands::configShow)));
    }

    private static CityPlanService serviceOrFail(CommandSourceStack source) {
        Optional<CityPlanService> service = CityPlanService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Settlement generation-2 service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static int analyze(CommandContext<CommandSourceStack> context, int radius) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            var result = service.analyze(sid, radius);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan analyze settlement=" + sid
                    + " radius=" + result.radius() + " readOnly=true noWorldMutation=true"), false);
            source.sendSuccess(() -> Component.literal("  proposedAnchor=" + fmtPoint(result.proposedAnchor())
                    + " classes=" + result.summary().counts() + " maxSlope=" + result.summary().maxSlopePercent()
                    + "% elevation=" + result.summary().minY() + ".." + result.summary().maxY()
                    + " cost=" + String.format(java.util.Locale.ROOT, "%.1f", result.summary().totalCost())), false);
            source.sendSuccess(() -> Component.literal("  sampling=" + result.cacheStats() + " " + result.note()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan analyze failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int generate(CommandContext<CommandSourceStack> context, Long seed, String configJson) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            PlannerConfig config = configJson == null ? new PlannerConfig() : PlannerConfig.fromJson(configJson);
            if (seed != null) config.seed = seed;
            config.validate();
            var result = service.generate(sid, config, null);
            CityBlueprint bp = result.blueprint();
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan generate settlement=" + sid
                    + " revision=" + bp.revision() + " feasible=" + result.feasible()
                    + " status=" + bp.status() + " capacity=" + bp.capacity().achievedMain() + "+"
                    + bp.capacity().achievedProduction() + "/" + bp.capacity().mainBuildingPlots() + "+"
                    + bp.capacity().productionPlots() + " configFingerprint=" + bp.configFingerprint().substring(0, 12)
                    + " seed=" + bp.seed()), false);
            source.sendSuccess(() -> Component.literal("  anchor=" + fmtPoint(bp.anchor())
                    + " fixed=" + bp.capacity().barnAnchoredFixed()
                    + " envelopeArea=" + (bp.envelope() == null ? 0 : bp.envelope().area())
                    + " wallClearance=" + bp.config().wallClearance
                    + " roads=" + (bp.roads() == null ? 0 : bp.roads().cellCount())
                    + " wall=" + (bp.perimeter() == null ? 0 : bp.perimeter().wallLength())
                    + " siteOps=" + (bp.sitework() == null ? 0 : bp.sitework().operations().size())
                    + " planningOnly=true noWorldBlocksMutated=true noAutoBuild=true"), false);
            if (!result.feasible()) {
                source.sendSuccess(() -> Component.literal("  INFEASIBLE reason=" + bp.infeasibilityReason()), false);
            }
            for (var c : bp.candidateComparison()) {
                source.sendSuccess(() -> Component.literal("  candidate " + c.id() + " feasible=" + c.feasible()
                        + " plots=" + c.achievedMain() + "+" + c.achievedProduction()
                        + " score=" + String.format(java.util.Locale.ROOT, "%.1f", c.score())
                        + " reason=" + c.reason()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan generate failed: " + e.getMessage()));
            return 0;
        }
    }

    private static CityBlueprint revision(CityPlanService service, UUID sid, int revision) throws SettlementDataException {
        var archive = service.archive(sid);
        if (revision <= 0) {
            CityBlueprint bp = archive.currentBlueprint();
            if (bp == null) throw new SettlementDataException("no blueprint archive for settlement " + sid);
            return bp;
        }
        for (var entry : archive.revisions()) {
            if (entry.revision() == revision) return entry.blueprint();
        }
        throw new SettlementDataException("blueprint revision not found: " + revision + " (current=" + archive.currentRevision() + ")");
    }

    private static int inspect(CommandContext<CommandSourceStack> context, int revision) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            var archive = service.archive(sid);
            CityBlueprint bp = revision(service, sid, revision);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan inspect settlement=" + sid + " revision=" + bp.revision()
                    + " archivedRevisions=" + archive.revisions().size() + " schema=" + bp.schemaVersion()
                    + " planningVersion=" + bp.planningVersion() + " status=" + bp.status()), false);
            source.sendSuccess(() -> Component.literal("  anchor=" + fmtPoint(bp.anchor()) + " fixed="
                    + (bp.capacity() == null ? "?" : bp.capacity().barnAnchoredFixed())
                    + " capacity=" + (bp.capacity() == null ? "?" : bp.capacity().achievedMain() + "+"
                    + bp.capacity().achievedProduction() + "/" + bp.capacity().mainBuildingPlots() + "+"
                    + bp.capacity().productionPlots())
                    + " seed=" + bp.seed() + " configFingerprint=" + bp.configFingerprint()), false);
            if (bp.envelope() != null) {
                source.sendSuccess(() -> Component.literal("  envelope candidate=" + bp.envelope().candidateId()
                        + " bounds=" + bp.envelope().minX() + "," + bp.envelope().minZ() + ".."
                        + bp.envelope().maxX() + "," + bp.envelope().maxZ()
                        + " vertices=" + bp.envelope().polygon().size() + " area=" + bp.envelope().area()
                        + " compactness=" + String.format(java.util.Locale.ROOT, "%.3f", bp.envelope().compactness())
                        + " wallClearance=" + bp.envelope().wallClearance()), false);
            }
            if (bp.roads() != null) {
                source.sendSuccess(() -> Component.literal("  roads topology=" + bp.roads().topology()
                        + " segments=" + bp.roads().segments().size() + " cells=" + bp.roads().cellCount()
                        + " length=" + bp.roads().totalLength() + " maxSlope=" + bp.roads().maxSlopePercent()
                        + "% fill=" + bp.roads().shallowFillCells() + " bridge=" + bp.roads().bridgeCells()
                        + " connected=" + bp.roads().connected() + " reachesBarn=" + bp.roads().reachesBarn()
                        + " entrances=" + bp.roads().entrancesServed() + "/" + bp.roads().entrancesTotal()), false);
            }
            if (bp.perimeter() != null) {
                source.sendSuccess(() -> Component.literal("  perimeter geometry=" + bp.perimeter().geometry()
                        + " continuous=" + bp.perimeter().continuous() + " wallLength=" + bp.perimeter().wallLength()
                        + " wallBlocks=" + bp.perimeter().wallBlocks() + " foundations=" + bp.perimeter().foundationBlocks()
                        + " clearance=" + bp.perimeter().wallClearance()
                        + " minPlotDistance=" + bp.perimeter().minPlotWallDistance()
                        + " gates=" + bp.perimeter().gateCount() + " passages=" + bp.perimeter().passageCount()
                        + " naturalOpenings=" + bp.perimeter().naturalOpenings()
                        + " legacyCompatible=" + bp.perimeter().legacyCompatible()), false);
            }
            if (bp.validation() != null) {
                source.sendSuccess(() -> Component.literal("  validation valid=" + bp.validation().valid()
                        + " errors=" + bp.validation().errorCount() + " warnings=" + bp.validation().warningCount()
                        + " checks=" + bp.validation().checks()), false);
                if (!bp.validation().errors().isEmpty()) {
                    source.sendSuccess(() -> Component.literal("  errors=" + bp.validation().errors()), false);
                }
            }
            if (bp.metrics() != null) {
                source.sendSuccess(() -> Component.literal("  metrics area=" + bp.metrics().envelopeArea()
                        + " wall=" + bp.metrics().wallLength() + " roadCells=" + bp.metrics().roadCells()
                        + " terrainCost=" + String.format(java.util.Locale.ROOT, "%.1f", bp.metrics().terrainCost())
                        + " preparationCost=" + String.format(java.util.Locale.ROOT, "%.1f", bp.metrics().preparationCost())
                        + " score=" + String.format(java.util.Locale.ROOT, "%.1f", bp.metrics().score())), false);
            }
            if (bp.roadPalette() != null) {
                source.sendSuccess(() -> Component.literal("  roadPalette=" + bp.roadPalette().name()
                        + " source=" + bp.roadPalette().sourceDefinition() + " surface=" + bp.roadPalette().surface()
                        + " edge=" + bp.roadPalette().edgeBlend() + " curb=" + bp.roadPalette().curb()), false);
            }
            if (bp.wallPalette() != null) {
                source.sendSuccess(() -> Component.literal("  wallPalette=" + bp.wallPalette().name()
                        + " family=" + bp.wallPalette().family() + " wall=" + bp.wallPalette().wall()
                        + " foundation=" + bp.wallPalette().foundation() + " cap=" + bp.wallPalette().cap()
                        + " legacy=" + bp.wallPalette().legacyDefinitions()), false);
            }
            source.sendSuccess(() -> Component.literal("  lifecycle stage=" + archive.stage()
                    + " prepProject=" + archive.prepProjectId()
                    + " prepComplete=" + archive.preparationComplete()
                    + " appliedOnce=" + archive.preparationAppliedOnce()
                    + " reconciled=" + archive.reconciliationCount() + " error=" + archive.lastError()), false);
            source.sendSuccess(() -> Component.literal("  terrainSummary=" + (bp.terrainSummary() == null ? "none"
                    : bp.terrainSummary().counts())
                    + " candidateComparison=" + bp.candidateComparison().size()
                    + " diagnostics=" + bp.diagnostics()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan inspect failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int show(CommandContext<CommandSourceStack> context, int revision) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            CityBlueprint bp = revision(service, sid, revision);
            for (String line : CityPlanService.ascii(bp).split("\n")) {
                source.sendSuccess(() -> Component.literal(line), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan show failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int compare(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        int from = IntegerArgumentType.getInteger(context, "from");
        int to = IntegerArgumentType.getInteger(context, "to");
        try {
            Map<String, String> diff = service.compare(sid, from, to);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan compare settlement=" + sid
                    + " from=" + from + " to=" + to), false);
            for (var e : diff.entrySet()) {
                source.sendSuccess(() -> Component.literal("  " + e.getKey() + "=" + e.getValue()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan compare failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int validate(CommandContext<CommandSourceStack> context, int revision) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            CityBlueprint bp = revision(service, sid, revision);
            CityBlueprint.Validation validation = CityPlanService.revalidate(bp);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan validate settlement=" + sid
                    + " revision=" + bp.revision() + " valid=" + validation.valid()
                    + " errors=" + validation.errorCount() + " warnings=" + validation.warningCount()), false);
            for (var e : validation.checks().entrySet()) {
                source.sendSuccess(() -> Component.literal("  check " + e.getKey() + "=" + e.getValue()), false);
            }
            for (String err : validation.errors()) source.sendFailure(Component.literal("  error: " + err));
            for (String warn : validation.warnings()) source.sendSuccess(() -> Component.literal("  warning: " + warn), false);
            return validation.valid() ? 1 : 0;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan validate failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int export(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        String path = StringArgumentType.getString(context, "path");
        try {
            java.nio.file.Path out = service.export(sid, java.nio.file.Path.of(path));
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan export settlement=" + sid
                    + " written=" + out.toAbsolutePath()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan export failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int plots(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            CityBlueprint bp = revision(service, sid, 0);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan plots settlement=" + sid
                    + " revision=" + bp.revision() + " main=" + bp.plots().size()
                    + " production=" + bp.productionPlots().size()
                    + " barn=" + (bp.barn() == null ? "none" : bp.barn().buildingId())), false);
            for (var p : bp.plots()) printPlot(source, p);
            for (var p : bp.productionPlots()) printPlot(source, p);
            if (bp.barn() != null) printPlot(source, bp.barn());
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan plots failed: " + e.getMessage()));
            return 0;
        }
    }

    private static void printPlot(CommandSourceStack source, CityBlueprint.Plot p) {
        source.sendSuccess(() -> Component.literal("  plot " + p.id() + " kind=" + p.kind()
                + " building=" + p.buildingId() + " category=" + p.category()
                + " origin=" + fmtPoint(p.origin()) + " rotation=" + (p.rotation() * 90) + "deg"
                + " size=" + p.sizeX() + "x" + p.sizeY() + "x" + p.sizeZ()
                + " footprint=" + p.footprint().minX() + "," + p.footprint().minZ() + ".."
                + p.footprint().maxX() + "," + p.footprint().maxZ()
                + " entranceOffset=" + (p.entrance() == null ? "?" : fmtPoint(p.entrance().worldOffset()))
                + " front=" + (p.entrance() == null ? "?" : fmtPoint(p.entrance().frontCell()))
                + " facing=" + p.frontage()
                + " roadCell=" + (p.entrance() == null || p.entrance().roadCell() == null ? "none"
                        : fmtPoint(p.entrance().roadCell()))
                + " accessible=" + (p.entrance() != null && p.entrance().accessible())
                + " roadSegment=" + (p.entrance() == null ? "" : p.entrance().roadSegmentId())
                + " clearances=" + p.clearances() + " materials=" + p.materials()
                + " dependencies=" + p.dependencies() + " note=" + p.note()), false);
    }

    private static int roads(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            CityBlueprint bp = revision(service, sid, 0);
            if (bp.roads() == null) {
                source.sendFailure(Component.literal(PREFIX + "no road network in blueprint"));
                return 0;
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan roads settlement=" + sid
                    + " revision=" + bp.revision() + " topology=" + bp.roads().topology()
                    + " classes=" + bp.roads().classes() + " widths=" + bp.roads().widthByClass()
                    + " cells=" + bp.roads().cellCount() + " length=" + bp.roads().totalLength()
                    + " connected=" + bp.roads().connected() + " reachesBarn=" + bp.roads().reachesBarn()
                    + " entrances=" + bp.roads().entrancesServed() + "/" + bp.roads().entrancesTotal()
                    + " bridges=" + bp.roads().bridgeCells() + " fills=" + bp.roads().shallowFillCells()
                    + " maxSlope=" + bp.roads().maxSlopePercent() + "% gates=" + bp.roads().gates()), false);
            for (var seg : bp.roads().segments()) {
                source.sendSuccess(() -> Component.literal("  segment " + seg.id() + " class=" + seg.roadClass()
                        + " width=" + seg.width() + " palette=" + seg.palette()
                        + " points=" + seg.centerline().size() + " blockCells=" + seg.cells().size()
                        + " served=" + seg.entrancesServed() + " connectedToBarn=" + seg.connectedToBarn()
                        + " maxSlope=" + seg.maxSlopePercent() + "% fill=" + seg.fillCells()
                        + " bridge=" + seg.bridgeCells() + " slopesRejected=" + seg.slopeRejectedMoves()
                        + " reason=" + seg.reason()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan roads failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int perimeter(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            CityBlueprint bp = revision(service, sid, 0);
            if (bp.perimeter() == null) {
                source.sendFailure(Component.literal(PREFIX + "no perimeter in blueprint"));
                return 0;
            }
            var per = bp.perimeter();
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan perimeter settlement=" + sid
                    + " revision=" + bp.revision() + " geometry=" + per.geometry()
                    + " corners=" + per.cornerStyle() + " clearance=" + per.wallClearance()
                    + " minPlotDistance=" + per.minPlotWallDistance()
                    + " centerlineCells=" + per.centerline().size()
                    + " wallBlocks=" + per.wallBlocks() + " foundationBlocks=" + per.foundationBlocks()
                    + " continuous=" + per.continuous() + " legacyCompatible=" + per.legacyCompatible()
                    + " gates=" + per.gateCount() + " passages=" + per.passageCount()
                    + " natural=" + per.naturalOpenings()), false);
            for (var op : per.openings()) {
                source.sendSuccess(() -> Component.literal("  opening " + op.id() + " type=" + op.type()
                        + " gate=" + op.gate() + " at=" + op.x() + "," + op.z() + " width=" + op.width()
                        + " legacyDefinition=" + op.legacyDefinitionId() + " reason=" + op.reason()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan perimeter failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int terrain(CommandContext<CommandSourceStack> context, int radius) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            if (radius > 0) return analyze(context, radius);
            CityBlueprint bp = revision(service, sid, 0);
            if (bp.terrainSummary() == null) {
                source.sendFailure(Component.literal(PREFIX + "no terrain summary in blueprint"));
                return 0;
            }
            var ts = bp.terrainSummary();
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan terrain settlement=" + sid
                    + " revision=" + bp.revision() + " sampledCells=" + ts.sampledCells()
                    + " counts=" + ts.counts() + " maxSlope=" + ts.maxSlopePercent() + "% elevation="
                    + ts.minY() + ".." + ts.maxY()
                    + " totalCost=" + String.format(java.util.Locale.ROOT, "%.1f", ts.totalCost())
                    + " analysisMillis=" + ts.analysisMillis() + " costModel=" + ts.costModel()), false);
            source.sendSuccess(() -> Component.literal("  liveReadOnlyAnalysisHint=run 'cityplan analyze " + sid
                    + " <radius>'"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan terrain failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            var archive = service.reconcile(sid);
            CityBlueprint bp = archive.currentBlueprint();
            ConstructionService construction = ConstructionService.current().orElse(null);
            ConstructionProject project = null;
            if (construction != null && archive.prepProjectId() != null && !archive.prepProjectId().isBlank()) {
                try {
                    project = construction.project(UUID.fromString(archive.prepProjectId())).orElse(null);
                } catch (Exception ignored) {
                }
            }
            ConstructionProject prep = project;
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan status settlement=" + sid
                    + " archivePresent=" + (bp != null) + " currentRevision=" + archive.currentRevision()
                    + " stage=" + archive.stage() + " preparationComplete=" + archive.preparationComplete()
                    + " appliedOnce=" + archive.preparationAppliedOnce()
                    + " prepProject=" + archive.prepProjectId()
                    + " projectStatus=" + (prep == null ? "none" : prep.status())
                    + " progress=" + (prep == null ? 0 : prep.blockIndex()) + "/"
                    + (prep == null ? 0 : prep.adaptationOperations().size())
                    + " reconciled=" + archive.reconciliationCount()
                    + " lastError=" + archive.lastError()), false);
            if (bp != null) {
                source.sendSuccess(() -> Component.literal("  blueprint status=" + bp.status()
                        + " revision=" + bp.revision() + " valid=" + bp.validation().valid()
                        + " anchor=" + fmtPoint(bp.anchor()) + " capacity=" + bp.capacity().achievedMain()
                        + "+" + bp.capacity().achievedProduction() + "/" + bp.capacity().mainBuildingPlots()
                        + "+" + bp.capacity().productionPlots() + " seed=" + bp.seed()
                        + " configFingerprint=" + bp.configFingerprint()
                        + " infeasibility=" + bp.infeasibilityReason()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan status failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int prepare(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            var result = service.prepare(sid);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan prepare settlement=" + sid
                    + " project=" + result.projectId() + " stage=" + result.status()
                    + " idempotent=" + result.idempotent() + " " + result.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan prepare failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int reconcile(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            var archive = service.reconcile(sid);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan reconcile settlement=" + sid
                    + " stage=" + archive.stage() + " prepComplete=" + archive.preparationComplete()
                    + " prepProject=" + archive.prepProjectId()
                    + " reconciled=" + archive.reconciliationCount()
                    + " error=" + archive.lastError()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan reconcile failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planBarn(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        try {
            var result = service.planBarnProject(sid);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan planbarn settlement=" + sid
                    + " plot=barn building=" + result.buildingId() + " project=" + result.projectId()
                    + " " + result.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan planbarn failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int buildPlot(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID sid = UuidArgument.getUuid(context, "settlement");
        String plot = StringArgumentType.getString(context, "plot");
        try {
            var result = service.planPlotProject(sid, plot);
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan buildplot settlement=" + sid
                    + " plot=" + result.plotId() + " building=" + result.buildingId()
                    + " project=" + result.projectId() + " " + result.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan buildplot failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int previewAt(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CityPlanService service = serviceOrFail(source);
        if (service == null) return 0;
        int x = IntegerArgumentType.getInteger(context, "x");
        int z = IntegerArgumentType.getInteger(context, "z");
        try {
            int y = source.getLevel().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            var result = service.previewAt(source.getLevel(), new net.minecraft.core.BlockPos(x, y, z),
                    "newfrontiers:north_american", "newfrontiers:new_world_union", new PlannerConfig());
            CityBlueprint bp = result.blueprint();
            source.sendSuccess(() -> Component.literal(PREFIX + "cityplan previewat x=" + x + " z=" + z
                    + " readOnly=true noPersistence=true noWorldBlocksMutated=true feasible=" + result.feasible()
                    + " anchor=" + fmtPoint(result.anchor()) + " anchorsEvaluated=" + result.anchorsEvaluated()
                    + " message=" + result.message()), false);
            if (bp != null) {
                source.sendSuccess(() -> Component.literal("  capacity=" + bp.capacity().achievedMain() + "+"
                        + bp.capacity().achievedProduction() + "/" + bp.capacity().mainBuildingPlots() + "+"
                        + bp.capacity().productionPlots() + " status=" + bp.status()
                        + " envelopeArea=" + (bp.envelope() == null ? 0 : bp.envelope().area())
                        + " roads=" + (bp.roads() == null ? 0 : bp.roads().cellCount())
                        + " roadConnected=" + (bp.roads() != null && bp.roads().connected())
                        + " wall=" + (bp.perimeter() == null ? 0 : bp.perimeter().wallLength())
                        + " siteOps=" + (bp.sitework() == null ? 0 : bp.sitework().operations().size())
                        + " materials=" + (bp.sitework() == null ? 0
                                : bp.sitework().materialRequirements().values().stream().mapToInt(Integer::intValue).sum())
                        + " validation=" + bp.validation().valid() + " reason=" + bp.infeasibilityReason()), false);
            }
            return result.feasible() ? 1 : 0;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "cityplan previewat failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int configShow(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        PlannerConfig cfg = new PlannerConfig();
        source.sendSuccess(() -> Component.literal(PREFIX + "cityplan config defaults=" + cfg.toJsonString()), false);
        source.sendSuccess(() -> Component.literal("  fingerprint=" + cfg.fingerprint()
                + " capacity=" + cfg.mainBuildingPlots + "+" + cfg.productionPlots
                + " wallClearance=" + cfg.wallClearance + " (mandatory 10..20, default 15)"
                + " maxSlope=" + cfg.maxSlopePercent + "% (=45deg; 100%=1 block per horizontal step)"), false);
        return 1;
    }

    private static String fmtPoint(CityBlueprint.Point3 p) {
        return p == null ? "none" : p.x() + "," + p.y() + "," + p.z();
    }
}
