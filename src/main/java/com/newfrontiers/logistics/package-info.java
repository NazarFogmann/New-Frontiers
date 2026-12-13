/**
 * Logistics domain: waypoint graph, roads, railways, stations, routes, cargo and delivery proof.
 *
 * <p>Planned contents (Phase 6+): waypoints, connections, routes, transport links, hubs and
 * stations, plus road-caravan simulation.</p>
 *
 * <p>Hard constraint: railway freight is executed only by real Create trains. This package may
 * represent railway infrastructure and contracts, but it must never claim that cargo moved without
 * a physical Create train carrying it. Road caravans may be abstract while distant.</p>
 */
package com.newfrontiers.logistics;
