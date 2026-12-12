package edu.pesit.bustracker.service;

import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.BusStop;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.Trip;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Service
public class DynamicRoutingService {

    public static final int CONSECUTIVE_OFF_ROUTE_REQUIRED = 3;
    public static final int CONSECUTIVE_ON_ROUTE_RESTORE = 2;
    public static final double MAX_ACCURACY_FOR_DEVIATION_METERS = 300.0;

    private final RoutingService routingService;
    private final HaversineService haversineService;
    private final RouteDao routeDao;
    private final TripDao tripDao;

    public DynamicRoutingService(RoutingService routingService, HaversineService haversineService,
                                 RouteDao routeDao, TripDao tripDao) {
        this.routingService = routingService;
        this.haversineService = haversineService;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
    }

    /**
     * Lazily caches the original master road geometry from ordered predefined stops
     * without ever altering stops or overwriting an already-cached master path.
     */
    public Route ensureOriginalRouteGeometry(Route route) {
        if (route == null || route.getId() == null) return route;
        if (route.getOriginalRouteGeometry() != null && !route.getOriginalRouteGeometry().isBlank()) {
            return route;
        }
        List<BusStop> stops = route.getStops() != null && !route.getStops().isEmpty()
                ? route.getStops()
                : routeDao.findStopsByRouteId(route.getId());
        if (stops == null || stops.size() < 2) return route;

        RoutingService.RoadPathResult res = routingService.fetchRoadRouteForStops(stops);
        if (res.success && res.geometryJson != null) {
            route.setOriginalRouteGeometry(res.geometryJson);
            routeDao.updateOriginalRouteGeometry(route.getId(), res.geometryJson);
        }
        return route;
    }

    /**
     * Evaluates consecutive GPS updates against the predefined road path, ignoring noisy/poor-accuracy fixes
     * for deviation triggers while always keeping GPS updates alive.
     */
    public Trip processLiveGpsUpdate(Trip activeTrip, double busLat, double busLon, Double accuracyMeters) {
        if (activeTrip == null || activeTrip.getId() == null || activeTrip.getRouteId() == null) {
            return activeTrip;
        }

        tripDao.updateLastGpsUpdate(activeTrip.getId());

        Route route = ensureOriginalRouteGeometry(routeDao.findById(activeTrip.getRouteId()));
        if (route == null) return tripDao.findById(activeTrip.getId());

        List<BusStop> orderedStops = route.getStops() != null ? route.getStops() : List.of();
        if (orderedStops.isEmpty()) {
            return tripDao.findById(activeTrip.getId());
        }

        double accMeters = (accuracyMeters != null && accuracyMeters > 0) ? accuracyMeters : 30.0;
        double arrivalRadiusKm = Math.max(0.06, Math.min(0.15, (accMeters * 1.2) / 1000.0));

        // 1. Determine next required stop in strict original predefined order
        int nextStopIdx = resolveNextRequiredStopIndex(activeTrip, orderedStops, busLat, busLon, arrivalRadiusKm);
        BusStop nextStop = (nextStopIdx >= 0 && nextStopIdx < orderedStops.size()) ? orderedStops.get(nextStopIdx) : null;
        Integer nextStopId = nextStop != null ? nextStop.getId() : null;

        // 2. Skip false-positive deviation detection if GPS fix is too coarse (> 300m)
        if (accuracyMeters != null && accuracyMeters > MAX_ACCURACY_FOR_DEVIATION_METERS) {
            if (!java.util.Objects.equals(nextStopId, activeTrip.getNextRequiredStopId())) {
                tripDao.updateDynamicRouteState(
                        activeTrip.getId(),
                        activeTrip.getActiveRouteGeometry(),
                        activeTrip.getRouteVersion(),
                        activeTrip.getRouteDeviationStatus(),
                        activeTrip.getConsecutiveOffRoute(),
                        activeTrip.getConsecutiveOnRoute(),
                        nextStopId,
                        activeTrip.getRerouteReason(),
                        false
                );
            }
            return tripDao.findById(activeTrip.getId());
        }

        // 3. Compare actual GPS coordinates against original road path geometry (or stop segments)
        double distToOriginalKm = routingService.calculateMinDistanceToGeometryKm(
                busLat, busLon, route.getOriginalRouteGeometry(), orderedStops);
        double corridorKm = routingService.computeDeviationCorridorKm(accuracyMeters);

        int offCount = activeTrip.getConsecutiveOffRoute();
        int onCount = activeTrip.getConsecutiveOnRoute();
        int version = activeTrip.getRouteVersion();
        String status = activeTrip.getRouteDeviationStatus();
        String activeGeom = activeTrip.getActiveRouteGeometry();
        String reason = activeTrip.getRerouteReason();

        if (distToOriginalKm <= corridorKm) {
            // Bus is on the original planned road
            offCount = 0;
            onCount = onCount + 1;

            if (("REROUTED".equalsIgnoreCase(status) || "ROUTING_UNAVAILABLE".equalsIgnoreCase(status) || "DEVIATED".equalsIgnoreCase(status))
                    && onCount >= CONSECUTIVE_ON_ROUTE_RESTORE) {
                status = "ON_ROUTE";
                activeGeom = null;
                reason = "Returned to original predefined route";
                version = version + 1;
                tripDao.updateDynamicRouteState(activeTrip.getId(), null, version, status,
                        offCount, onCount, nextStopId, reason, false);
                tripDao.recordRouteChange(activeTrip.getId(), version, "RETURNED_TO_ORIGINAL_ROUTE", reason,
                        BigDecimal.valueOf(busLat), BigDecimal.valueOf(busLon), nextStopId, distToOriginalKm);
            } else {
                tripDao.updateDynamicRouteState(activeTrip.getId(), activeGeom, version, status,
                        offCount, onCount, nextStopId, reason, false);
            }
            return tripDao.findById(activeTrip.getId());
        }

        // Bus is outside planned corridor
        offCount = offCount + 1;
        onCount = 0;

        if (offCount < CONSECUTIVE_OFF_ROUTE_REQUIRED) {
            // Fewer than 3 consecutive off-route fixes -> avoid false reroute trigger
            tripDao.updateDynamicRouteState(activeTrip.getId(), activeGeom, version, status,
                    offCount, onCount, nextStopId, reason, false);
            return tripDao.findById(activeTrip.getId());
        }

        // Confirmed deviation (3+ consecutive readings outside road corridor)
        // Check if already REROUTED on a valid alternative road targeting the same next stop
        boolean alreadyOnValidAltPath = "REROUTED".equalsIgnoreCase(status)
                && activeGeom != null && !activeGeom.isBlank()
                && java.util.Objects.equals(nextStopId, activeTrip.getNextRequiredStopId())
                && routingService.calculateMinDistanceToGeometryKm(busLat, busLon, activeGeom, orderedStops) <= corridorKm;

        if (alreadyOnValidAltPath) {
            tripDao.updateDynamicRouteState(activeTrip.getId(), activeGeom, version, status,
                    offCount, onCount, nextStopId, reason, false);
            return tripDao.findById(activeTrip.getId());
        }

        // Build alternative road route: actual GPS -> nextRequiredStop -> remaining predefined stops in original order
        List<double[]> waypoints = new ArrayList<>();
        waypoints.add(new double[]{busLat, busLon});
        for (int i = nextStopIdx; i < orderedStops.size(); i++) {
            BusStop st = orderedStops.get(i);
            if (st.getLatitude() != null && st.getLongitude() != null) {
                waypoints.add(new double[]{st.getLatitude().doubleValue(), st.getLongitude().doubleValue()});
            }
        }

        RoutingService.RoadPathResult altRoute = routingService.fetchRoadRouteGeometry(waypoints);
        if (altRoute.success && altRoute.geometryJson != null) {
            version = version + 1;
            status = "REROUTED";
            activeGeom = altRoute.geometryJson;
            reason = String.format("Auto-rerouted (%.2f km off planned road) toward %s",
                    distToOriginalKm, nextStop != null ? nextStop.getStopName() : "destination");
            tripDao.updateDynamicRouteState(activeTrip.getId(), activeGeom, version, status,
                    offCount, onCount, nextStopId, reason, true);
            tripDao.recordRouteChange(activeTrip.getId(), version, "REROUTED", reason,
                    BigDecimal.valueOf(busLat), BigDecimal.valueOf(busLon), nextStopId, altRoute.totalDistanceKm);
        } else {
            // Routing service failed — NEVER stop GPS tracking; flag status cleanly
            status = "ROUTING_UNAVAILABLE";
            reason = "Alternative road calculation unavailable (" + altRoute.source + "); showing live bus GPS.";
            boolean logEvent = !"ROUTING_UNAVAILABLE".equalsIgnoreCase(activeTrip.getRouteDeviationStatus());
            tripDao.updateDynamicRouteState(activeTrip.getId(), activeGeom, version, status,
                    offCount, onCount, nextStopId, reason, false);
            if (logEvent) {
                tripDao.recordRouteChange(activeTrip.getId(), version, "ROUTING_UNAVAILABLE", reason,
                        BigDecimal.valueOf(busLat), BigDecimal.valueOf(busLon), nextStopId, null);
            }
        }

        return tripDao.findById(activeTrip.getId());
    }

    private int resolveNextRequiredStopIndex(Trip activeTrip, List<BusStop> stops,
                                             double busLat, double busLon, double arrivalRadiusKm) {
        if (stops == null || stops.isEmpty()) return -1;

        Integer trackedId = activeTrip.getNextRequiredStopId();
        if (trackedId != null) {
            for (int i = 0; i < stops.size(); i++) {
                BusStop s = stops.get(i);
                if (s.getId() != null && s.getId().equals(trackedId)) {
                    double d = haversineService.calculateDistance(busLat, busLon,
                            s.getLatitude().doubleValue(), s.getLongitude().doubleValue());
                    if (d <= arrivalRadiusKm && i < stops.size() - 1) {
                        return i + 1;
                    }
                    return i;
                }
            }
        }

        // First GPS fix on trip: use scheduled progress if on-route, or nearest upcoming stop by distance
        RoutingService.RouteAnalysis analysis = routingService.analyzeRouteProgress(busLat, busLon, 30.0, stops);
        if (!analysis.outsideRoute && analysis.nextStopIdx >= 0) {
            return analysis.nextStopIdx;
        }
        int bestIdx = 0;
        double minDist = Double.MAX_VALUE;
        for (int i = 0; i < stops.size(); i++) {
            BusStop s = stops.get(i);
            if (s.getLatitude() == null || s.getLongitude() == null) continue;
            double d = haversineService.calculateDistance(busLat, busLon,
                    s.getLatitude().doubleValue(), s.getLongitude().doubleValue());
            if (d < minDist) {
                minDist = d;
                bestIdx = i;
            }
        }
        return bestIdx;
    }
}
