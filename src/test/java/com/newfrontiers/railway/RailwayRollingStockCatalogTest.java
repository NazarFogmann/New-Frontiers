// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RailwayRollingStockCatalogTest {

    @Test
    void bundledCatalogContainsVersionedDataSourceOfTruth() {
        RailwayRollingStockCatalog catalog = RailwayRollingStockCatalog.loadBundled();
        assertEquals(RailwayRollingStockCatalog.CURRENT_VERSION, catalog.version());
        assertEquals("newfrontiers:locomotive_only", catalog.defaultTrainPreset());
        assertTrue(catalog.optionalTrain("newfrontiers:standard_freight").isPresent());
        assertTrue(catalog.carriages().stream()
                .anyMatch(carriage -> carriage.id().equals("newfrontiers:boxcar")));
        assertTrue(catalog.carriages().stream()
                .anyMatch(carriage -> carriage.id().equals("newfrontiers:tanker")));
        assertTrue(catalog.carriages().stream()
                .filter(carriage -> carriage.kind() == RailwayCarriagePreset.Kind.LOCOMOTIVE)
                .allMatch(RailwayCarriagePreset::hasConductorBlock));
    }

    @Test
    void compositionLengthsMatchPlacedCarriageGeometry() {
        RailwayRollingStockCatalog catalog = RailwayRollingStockCatalog.defaults();
        assertEquals(7, catalog.totalPathLength(catalog.train("newfrontiers:locomotive_only")));
        assertEquals(15, catalog.totalPathLength(catalog.train("newfrontiers:light_freight")));
        assertEquals(23, catalog.totalPathLength(catalog.train("newfrontiers:standard_freight")));
    }

    @Test
    void presetStatesAreOrientedForAxisAndDirection() {
        assertEquals("create:controls[facing=east]",
                RailwayRollingStockService.orient("create:controls[facing=east]", true, 1));
        assertEquals("create:controls[facing=west]",
                RailwayRollingStockService.orient("create:controls[facing=east]", true, -1));
        assertEquals("create:controls[facing=west]",
                RailwayRollingStockService.orient("create:controls[facing=west]", true, 1));
        assertEquals("create:small_bogey[axis=z]",
                RailwayRollingStockService.orient("create:small_bogey[axis=x]", false, 1));
        assertEquals("create:controls[facing=south]",
                RailwayRollingStockService.orient("create:controls[facing=east]", false, 1));
        assertEquals("create:controls[facing=north]",
                RailwayRollingStockService.orient("create:controls[facing=west]", false, 1));
        assertEquals("create:controls[facing=north]",
                RailwayRollingStockService.orient("create:controls[facing=east]", false, -1));
    }

    @Test
    void malformedCatalogsFailClosed() {
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson(""));
        assertThrows(IllegalArgumentException.class,
                () -> RailwayRollingStockCatalog.fromJson("{\"version\":1}"));
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson("""
                {"version":1,"default_train":"newfrontiers:only","carriages":[
                  {"id":"newfrontiers:loco","version":1,"kind":"LOCOMOTIVE","length":6,
                   "requires_conductor":true,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]}
                ],"trains":[{"id":"newfrontiers:only","version":1,
                   "carriages":["newfrontiers:missing"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson("""
                {"version":1,"default_train":"newfrontiers:only","carriages":[
                  {"id":"newfrontiers:loco","version":1,"kind":"LOCOMOTIVE","length":6,
                   "requires_conductor":true,
                   "blocks":[{"forward":7,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]}
                ],"trains":[{"id":"newfrontiers:only","version":1,
                   "carriages":["newfrontiers:loco"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson("""
                {"version":1,"default_train":"newfrontiers:only","carriages":[
                  {"id":"newfrontiers:loco","version":1,"kind":"LOCOMOTIVE","length":6,
                   "requires_conductor":false,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]}
                ],"trains":[{"id":"newfrontiers:only","version":1,
                   "carriages":["newfrontiers:loco"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson("""
                {"version":1,"default_train":"newfrontiers:only","carriages":[
                  {"id":"newfrontiers:loco","version":1,"kind":"LOCOMOTIVE","length":6,
                   "requires_conductor":true,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]},
                  {"id":"newfrontiers:loco","version":1,"kind":"FREIGHT","length":6,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]}
                ],"trains":[{"id":"newfrontiers:only","version":1,
                   "carriages":["newfrontiers:loco"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson("""
                {"version":1,"default_train":"newfrontiers:only","carriages":[
                  {"id":"newfrontiers:loco","version":1,"kind":"LOCOMOTIVE","length":6,
                   "requires_conductor":true,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]},
                  {"id":"newfrontiers:wagon","version":1,"kind":"FREIGHT","length":6,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]}
                ],"trains":[{"id":"newfrontiers:only","version":1,
                   "carriages":["newfrontiers:wagon"]}]}
                """));
        assertThrows(IllegalArgumentException.class, () -> RailwayRollingStockCatalog.fromJson("""
                {"version":1,"default_train":"newfrontiers:only","carriages":[
                  {"id":"newfrontiers:loco","version":1,"kind":"LOCOMOTIVE","length":6,
                   "requires_conductor":true,
                   "blocks":[{"forward":0,"up":1,"state":"create:small_bogey[axis=x]"}],
                   "glue":[{"from_forward":0,"to_forward":5}]}
                ],"trains":[{"id":"newfrontiers:only","version":1,
                   "carriages":["newfrontiers:loco","newfrontiers:loco"]}]}
                """));
        RailwayTrainPreset preset = new RailwayTrainPreset("newfrontiers:test", 1,
                List.of("newfrontiers:loco"));
        assertEquals(1, preset.carriages().size());
    }
}
