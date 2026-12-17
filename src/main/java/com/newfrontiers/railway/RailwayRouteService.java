// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Validates a real railway route, station/waypoint association, train availability and trade permission. */
public final class RailwayRouteService {
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;
    private final RailwayStationService stations;
    private final RailwayTrainService trains;

    public RailwayRouteService(NewFrontiersWorldData data, CreateRailwayAdapter adapter,
            RailwayStationService stations, RailwayTrainService trains) {
        this.data = Objects.requireNonNull(data, "data");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.trains = Objects.requireNonNull(trains, "trains");
    }

    public Assessment assess(UUID requestId) throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        Waypoint sourceWaypoint = data.waypoint(request.sourceWaypoint())
                .orElseThrow(() -> new SettlementDataException("request source waypoint is missing"));
        Waypoint destinationWaypoint = data.waypoint(request.destinationWaypoint())
                .orElseThrow(() -> new SettlementDataException("request destination waypoint is missing"));
        RailwayStation source = stations.byWaypoint(sourceWaypoint.id(), RailwayStationRole.SOURCE)
                .or(() -> stations.byWaypoint(sourceWaypoint.id(), null))
                .orElse(null);
        if (source == null) {
            return Assessment.invalid("no valid source railway station is associated with the source waypoint");
        }
        RailwayStation destination = stations.byWaypoint(destinationWaypoint.id(), RailwayStationRole.DESTINATION)
                .or(() -> stations.byWaypoint(destinationWaypoint.id(), null))
                .orElse(null);
        if (destination == null) {
            return Assessment.invalid("no valid destination railway station is associated with the destination waypoint");
        }
        Optional<CreateRailwayAdapter.StationSnapshot> sourceLive = adapter.station(source.createStationId());
        Optional<CreateRailwayAdapter.StationSnapshot> destinationLive = adapter.station(destination.createStationId());
        if (sourceLive.isEmpty() || destinationLive.isEmpty()) {
            return Assessment.invalid("a real Create station is missing or stale");
        }
        if (sourceLive.get().graphId() == null
                || !sourceLive.get().graphId().equals(destinationLive.get().graphId())) {
            return Assessment.invalid("Create stations are not on the same physical railway graph");
        }
        if (sourceLive.get().connectedPorts() == 0) {
            return Assessment.invalid("source station has no connected package port");
        }
        if (destinationLive.get().connectedPorts() == 0) {
            return Assessment.invalid("destination station has no connected package port");
        }
        if (!tradeAllowed(request, sourceWaypoint, destinationWaypoint)) {
            return Assessment.invalid("no active trade treaty permits this resource between the blocs");
        }
        List<RailwayTrain> candidates = candidateTrains(sourceLive.get().graphId());
        if (candidates.isEmpty()) {
            return Assessment.waiting(source, destination, "no available registered train on the railway graph");
        }
        Optional<RailwayTrain> atSource = candidates.stream()
                .filter(train -> adapter.trainAtStation(train.trainId(), source.createStationId()))
                .findFirst();
        if (atSource.isEmpty()) {
            return Assessment.waiting(source, destination,
                    "available registered train(s) are on the railway graph but none is present at the source station");
        }
        return Assessment.ready(source, destination, atSource.get().trainId(),
                "real stations, physical graph, trade permission and train are ready");
    }

    private List<RailwayTrain> candidateTrains(UUID graphId) {
        return data.railwayTrains().stream()
                .filter(train -> train.status() == RailwayTrainStatus.AVAILABLE)
                .filter(train -> !trains.hasActiveAssignment(train.trainId()))
                .filter(train -> adapter.train(train.trainId())
                        .map(snapshot -> graphId.equals(snapshot.graphId()) && snapshot.hasConductor())
                        .orElse(false))
                .sorted(Comparator.comparing(train -> train.trainId().toString()))
                .toList();
    }

    private boolean tradeAllowed(LogisticsRequest request, Waypoint source, Waypoint destination) {
        var sourceSettlement = data.get(source.settlementId()).orElse(null);
        var destinationSettlement = data.get(destination.settlementId()).orElse(null);
        if (sourceSettlement == null || destinationSettlement == null) {
            return false;
        }
        if (!data.isSettlementActive(sourceSettlement.id())
                || !data.isSettlementActive(destinationSettlement.id())
                || data.isEconomyQuarantined(sourceSettlement.id())
                || data.isEconomyQuarantined(destinationSettlement.id())) {
            return false;
        }
        var sourceBloc = parseBloc(sourceSettlement.blocId());
        var destinationBloc = parseBloc(destinationSettlement.blocId());
        if (sourceBloc == null || destinationBloc == null) {
            return false;
        }
        if (sourceBloc.equals(destinationBloc)) {
            return true;
        }
        if (com.newfrontiers.warfare.FactionDiplomacy.isHostile(data, sourceSettlement.blocId(),
                destinationSettlement.blocId())) {
            return false;
        }
        List<DiplomaticAgreement> treaties = data.agreements().stream()
                .filter(agreement -> agreement.type() == AgreementType.TRADE_TREATY)
                .filter(agreement -> agreement.status() == AgreementStatus.ACTIVE)
                .filter(agreement -> agreement.participants().size() == 2)
                .filter(agreement -> agreement.includes(sourceBloc) && agreement.includes(destinationBloc))
                .toList();
        return treaties.stream().anyMatch(treaty -> treaty.terms().allows(request.resource()));
    }

    private static net.minecraft.resources.ResourceLocation parseBloc(String blocId) {
        if (blocId == null || blocId.isBlank()) {
            return null;
        }
        return net.minecraft.resources.ResourceLocation.tryParse(blocId.trim());
    }

    public record Assessment(boolean feasible, boolean trainReady, UUID sourceStationId,
            UUID destinationStationId, UUID trainId, String reason) {
        public Assessment {
            reason = reason == null ? "" : reason;
        }

        public static Assessment ready(RailwayStation source, RailwayStation destination, UUID trainId,
                String reason) {
            return new Assessment(true, true, source.id(), destination.id(), trainId, reason);
        }

        public static Assessment waiting(RailwayStation source, RailwayStation destination, String reason) {
            return new Assessment(true, false, source.id(), destination.id(), null, reason);
        }

        public static Assessment invalid(String reason) {
            return new Assessment(false, false, null, null, null, reason);
        }
    }
}
