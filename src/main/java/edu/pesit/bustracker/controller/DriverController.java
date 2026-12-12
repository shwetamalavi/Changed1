package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.DriverDao;
import edu.pesit.bustracker.dao.LocationDao;
import edu.pesit.bustracker.dao.RouteAssignmentDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.BusStop;
import edu.pesit.bustracker.model.Driver;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.Trip;
import edu.pesit.bustracker.service.DynamicRoutingService;
import edu.pesit.bustracker.service.LiveLocationStreamService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/driver")
public class DriverController {

    private final DriverDao driverDao;
    private final BusDao busDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final LocationDao locationDao;
    private final RouteAssignmentDao routeAssignmentDao;
    private final LiveLocationStreamService liveLocationStreamService;
    private final DynamicRoutingService dynamicRoutingService;

    public DriverController(DriverDao driverDao, BusDao busDao, RouteDao routeDao, TripDao tripDao,
            LocationDao locationDao, RouteAssignmentDao routeAssignmentDao,
            LiveLocationStreamService liveLocationStreamService,
            DynamicRoutingService dynamicRoutingService) {
        this.driverDao = driverDao;
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.locationDao = locationDao;
        this.routeAssignmentDao = routeAssignmentDao;
        this.liveLocationStreamService = liveLocationStreamService;
        this.dynamicRoutingService = dynamicRoutingService;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpServletRequest request, HttpServletResponse response,
            HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");

        if (role == null || !"driver".equalsIgnoreCase(role)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Driver credentials required.");
            return "redirect:/login";
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();
        Driver driver = driverDao.findByUserId(userId);
        if (driver == null) {
            redirectAttributes.addFlashAttribute("error", "Driver profile not found.");
            return "redirect:/logout";
        }

        Trip activeTrip = tripDao.findActiveTripByDriver(driver.getId());
        String sessionToken = ensureBroadcasterToken(request, response, session);
        boolean isBroadcasterOwner = activeTrip != null
                && sessionToken.equals(activeTrip.getBroadcasterSessionId());
        List<Bus> availableBuses = busDao.findAllBuses("active");
        List<Route> routes = routeDao.findAllRoutes();
        List<Trip> recentTrips = tripDao.findTripHistoryByDriver(driver.getId(), 5);

        List<BusStop> assignedRouteStops = (driver.getAssignedRouteId() != null)
                ? routeDao.findStopsByRouteId(driver.getAssignedRouteId())
                : List.of();

        List<BusStop> activeTripStops = (activeTrip != null && activeTrip.getRouteId() != null)
                ? routeDao.findStopsByRouteId(activeTrip.getRouteId())
                : assignedRouteStops;

        model.addAttribute("driver", driver);
        model.addAttribute("active_trip", activeTrip);
        model.addAttribute("is_broadcaster_owner", isBroadcasterOwner);
        model.addAttribute("broadcaster_session_id", sessionToken);
        model.addAttribute("assigned_route_stops", assignedRouteStops);
        model.addAttribute("active_trip_stops", activeTripStops);
        model.addAttribute("buses", availableBuses);
        model.addAttribute("routes", routes);
        model.addAttribute("recent_trips", recentTrips);
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "driver_dashboard";
    }

    private Driver resolveAuthenticatedDriver(HttpSession session) {
        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");
        if (role == null || !"driver".equalsIgnoreCase(role) || userId == null) {
            return null;
        }
        Driver driver = driverDao.findByUserId(userId);
        if (driver != null) {
            session.setAttribute("driver_id", driver.getId());
        }
        return driver;
    }

    public static String ensureBroadcasterToken(HttpServletRequest request, HttpServletResponse response, HttpSession session) {
        if (request != null && request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if ("TRANSITX_DEVICE_ID".equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    session.setAttribute("broadcaster_token", c.getValue());
                    return c.getValue();
                }
            }
        }
        Object existing = session.getAttribute("broadcaster_token");
        String token = (existing != null && !existing.toString().isBlank())
                ? existing.toString()
                : java.util.UUID.randomUUID().toString();
        session.setAttribute("broadcaster_token", token);
        if (response != null) {
            Cookie cookie = new Cookie("TRANSITX_DEVICE_ID", token);
            cookie.setPath("/");
            cookie.setMaxAge(30 * 24 * 60 * 60);
            response.addCookie(cookie);
        }
        return token;
    }

    @PostMapping("/start-trip")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> startTrip(@RequestBody Map<String, Object> payload,
            HttpServletRequest request, HttpServletResponse response, HttpSession session) {
        Map<String, Object> resp = new HashMap<>();
        Driver driver = resolveAuthenticatedDriver(session);
        if (driver == null) {
            resp.put("success", false);
            resp.put("error", "Unauthorized. Authenticated driver login required.");
            return ResponseEntity.status(401).body(resp);
        }

        Integer busId = payload.get("bus_id") != null ? Integer.valueOf(payload.get("bus_id").toString()) : null;
        Integer routeId = payload.get("route_id") != null ? Integer.valueOf(payload.get("route_id").toString()) : null;
        String notes = payload.get("notes") != null ? payload.get("notes").toString() : "";

        if (busId == null || routeId == null) {
            resp.put("success", false);
            resp.put("error", "Please select both a bus and a route.");
            return ResponseEntity.badRequest().body(resp);
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();
        Driver refreshedDriver = driverDao.findById(driver.getId());
        if (refreshedDriver != null) driver = refreshedDriver;

        try {
            Bus bus = busDao.findById(busId);
            Route route = routeDao.findById(routeId);
            if (bus == null || route == null) {
                resp.put("success", false);
                resp.put("error", "Selected bus or route does not exist.");
                return ResponseEntity.badRequest().body(resp);
            }
            if (!RouteAssignmentDao.isBusAvailableForAssignment(bus.getStatus())) {
                resp.put("success", false);
                resp.put("error", "Cannot start trip: Bus " + bus.getBusNumber() + " is marked " + bus.getStatus() + ".");
                return ResponseEntity.status(403).body(resp);
            }
            if (!RouteAssignmentDao.isDriverAvailableForAssignment(driver.getStatus())) {
                resp.put("success", false);
                resp.put("error", "Cannot start trip: Your driver status is '" + driver.getStatus() + "'.");
                return ResponseEntity.status(403).body(resp);
            }
                return ResponseEntity.badRequest().body(resp);
            }
            if (driver.getAssignedBusId() == null || driver.getAssignedRouteId() == null) {
                resp.put("success", false);
                resp.put("error", "Not Assigned: Transport Admin has not assigned a bus and route to your driver account.");
                return ResponseEntity.status(403).body(resp);
            }
            if (!driver.getAssignedBusId().equals(busId)) {
                resp.put("success", false);
                resp.put("error", "Forbidden: You are only allowed to operate your Admin-assigned bus (#" + driver.getAssignedBusId() + ").");
                return ResponseEntity.status(403).body(resp);
            }
            if (!driver.getAssignedRouteId().equals(routeId)
                    || (route.getAssignedDriverId() != null && !route.getAssignedDriverId().equals(driver.getId()))) {
                resp.put("success", false);
                resp.put("error", "Forbidden: Drivers cannot choose a different route. Only your Admin-assigned route is allowed.");
                return ResponseEntity.status(403).body(resp);
            }

            String sessionToken = ensureBroadcasterToken(request, response, session);
            Trip trip;
            synchronized (("driver-start-" + driver.getId()).intern()) {
                trip = tripDao.startTrip(driver.getId(), busId, routeId, notes, sessionToken);
            }
            try {
                dynamicRoutingService.ensureOriginalRouteGeometry(route);
            } catch (Exception ignored) {}
            resp.put("success", true);
            resp.put("message", "Trip started successfully. This device is the authorized GPS broadcaster.");
            resp.put("trip", trip);
            resp.put("is_broadcaster_owner", true);
            resp.put("broadcaster_session_id", sessionToken);
            return ResponseEntity.ok(resp);
        } catch (IllegalStateException conflictEx) {
            resp.put("success", false);
            resp.put("conflict", true);
            resp.put("error", conflictEx.getMessage().replaceFirst("^CONFLICT:\\s*", ""));
            Trip existingTrip = tripDao.findActiveTripByDriver(driver.getId());
            if (existingTrip != null) {
                resp.put("active_trip_id", existingTrip.getId());
            }
            return ResponseEntity.status(409).body(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @PostMapping("/stop-trip")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> stopTrip(@RequestBody Map<String, Object> payload, HttpSession session) {
        Map<String, Object> resp = new HashMap<>();
        Driver driver = resolveAuthenticatedDriver(session);
        if (driver == null) {
            resp.put("success", false);
            resp.put("error", "Unauthorized.");
            return ResponseEntity.status(401).body(resp);
        }

        Integer tripId = payload.get("trip_id") != null ? Integer.valueOf(payload.get("trip_id").toString()) : null;
        if (tripId == null) {
            resp.put("success", false);
            resp.put("error", "Trip ID is required.");
            return ResponseEntity.badRequest().body(resp);
        }

        Trip trip = tripDao.findById(tripId);
        if (trip == null || !trip.getDriverId().equals(driver.getId())) {
            resp.put("success", false);
            resp.put("error", "Forbidden: You can only stop your own active trip.");
            return ResponseEntity.status(403).body(resp);
        }

        try {
            tripDao.endTrip(tripId);
            Trip endedTrip = tripDao.findById(tripId);
            Map<String, Object> endEvent = new HashMap<>();
            endEvent.put("trip_id", trip.getId());
            endEvent.put("bus_id", trip.getBusId());
            endEvent.put("trip_ended", true);
            endEvent.put("status", "completed");
            if (endedTrip != null) {
                endEvent.put("bus_number", endedTrip.getBusNumber());
                endEvent.put("bus_name", endedTrip.getBusName());
                endEvent.put("driver_name", endedTrip.getDriverName());
                endEvent.put("driver_phone", endedTrip.getDriverPhone());
                endEvent.put("route_name", endedTrip.getRouteName());
                endEvent.put("source", endedTrip.getSource());
                endEvent.put("destination", endedTrip.getDestination());
                endEvent.put("start_time", endedTrip.getStartTime() != null ? endedTrip.getStartTime().toString() : null);
                endEvent.put("end_time", endedTrip.getEndTime() != null ? endedTrip.getEndTime().toString() : null);
                endEvent.put("notes", endedTrip.getNotes());
            }
            endEvent.put("timestamp", java.time.Instant.now().toString());
            liveLocationStreamService.broadcastLocation(endEvent);
            resp.put("success", true);
            resp.put("message", "Trip ended successfully. GPS ownership cleared and bus is now idle.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @PostMapping("/update-location")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateLocation(@RequestBody Map<String, Object> payload,
            HttpServletRequest request, HttpServletResponse response, HttpSession session) {
        Map<String, Object> resp = new HashMap<>();
        Driver driver = resolveAuthenticatedDriver(session);
        if (driver == null) {
            resp.put("success", false);
            resp.put("error", "Unauthorized. Authenticated driver session required.");
            return ResponseEntity.status(401).body(resp);
        }

        try {
            Object rawTripId = payload.get("trip_id") != null ? payload.get("trip_id") : payload.get("tripId");
            Object rawBusId = payload.get("bus_id") != null ? payload.get("bus_id") : payload.get("busId");

            if (rawTripId == null || rawBusId == null) {
                resp.put("success", false);
                resp.put("error", "Missing trip_id or bus_id in telemetry payload.");
                return ResponseEntity.badRequest().body(resp);
            }

            int tripId = Integer.parseInt(rawTripId.toString());
            int busId = Integer.parseInt(rawBusId.toString());

            // Verify DB records directly for requested trip & logged-in driver's active trip
            Trip requestedTrip = tripDao.findById(tripId);
            Trip activeTrip = tripDao.findActiveTripByDriver(driver.getId());

            if (requestedTrip == null || !requestedTrip.getDriverId().equals(driver.getId())) {
                resp.put("success", false);
                resp.put("error", "Forbidden: You are not the assigned driver for trip #" + tripId + ".");
                return ResponseEntity.status(403).body(resp);
            }

            if (!"active".equalsIgnoreCase(requestedTrip.getStatus()) || activeTrip == null) {
                resp.put("success", false);
                resp.put("trip_ended", true);
                if (activeTrip != null && activeTrip.getBusId().equals(busId)) {
                    resp.put("active_trip_id", activeTrip.getId());
                }
                resp.put("error", "Trip #" + tripId + " has ended. GPS broadcasting stopped.");
                return ResponseEntity.status(409).body(resp);
            }

            if (!activeTrip.getId().equals(tripId) || !activeTrip.getBusId().equals(busId)
                    || (driver.getAssignedBusId() != null && !driver.getAssignedBusId().equals(busId))) {
                resp.put("success", false);
                resp.put("error", "Forbidden: Authenticated driver #" + driver.getId()
                        + " is only authorized for active trip #" + activeTrip.getId()
                        + " on bus #" + activeTrip.getBusId() + ".");
                return ResponseEntity.status(403).body(resp);
            }

            String sessionToken = ensureBroadcasterToken(request, response, session);
            if (activeTrip.getBroadcasterSessionId() != null
                    && !activeTrip.getBroadcasterSessionId().equals(sessionToken)) {
                resp.put("success", false);
                resp.put("mirror_only", true);
                resp.put("error", "Forbidden: Another device holds active GPS broadcaster ownership for trip #"
                        + tripId + ". This device cannot overwrite live bus coordinates.");
                return ResponseEntity.status(403).body(resp);
            }

            if (payload.get("latitude") == null || payload.get("longitude") == null) {
                resp.put("success", false);
                resp.put("error", "Missing latitude or longitude.");
                return ResponseEntity.badRequest().body(resp);
            }

            BigDecimal lat = new BigDecimal(payload.get("latitude").toString());
            BigDecimal lon = new BigDecimal(payload.get("longitude").toString());
            BigDecimal accuracy = payload.get("accuracy") != null ? new BigDecimal(payload.get("accuracy").toString()) : null;
            BigDecimal speed = payload.get("speed") != null ? new BigDecimal(payload.get("speed").toString())
                    : BigDecimal.ZERO;
            BigDecimal heading = payload.get("heading") != null ? new BigDecimal(payload.get("heading").toString())
                    : BigDecimal.ZERO;

            // Validate coordinate range and reject invalid (0,0) / negative accuracy / stale fixes (> 30 sec old)
            if (lat.doubleValue() < -90.0 || lat.doubleValue() > 90.0 || lon.doubleValue() < -180.0
                    || lon.doubleValue() > 180.0 || (lat.doubleValue() == 0.0 && lon.doubleValue() == 0.0)) {
                resp.put("success", false);
                resp.put("error", "Invalid GPS coordinates received.");
                return ResponseEntity.badRequest().body(resp);
            }
            if (accuracy != null && accuracy.doubleValue() < 0) {
                resp.put("success", false);
                resp.put("error", "Invalid GPS accuracy value.");
                return ResponseEntity.badRequest().body(resp);
            }
            // Prevent coarse indoor/network fixes from replacing a trustworthy live bus position.
            if (accuracy != null && accuracy.doubleValue() > 150.0) {
                resp.put("success", false);
                resp.put("error", "GPS accuracy is too low (" + accuracy + "m). Move outdoors and wait for a better GPS fix.");
                resp.put("gps_accuracy_rejected", true);
                return ResponseEntity.status(422).body(resp);
            }
            long fixMs = System.currentTimeMillis();
            if (payload.get("client_timestamp_ms") != null) {
                fixMs = Long.parseLong(payload.get("client_timestamp_ms").toString());
                if (fixMs - System.currentTimeMillis() > 30_000L) {
                    resp.put("success", false);
                    resp.put("error", "GPS fix timestamp is in the future. Check the phone date/time settings.");
                    return ResponseEntity.badRequest().body(resp);
                }
                if (System.currentTimeMillis() - fixMs > 30_000L) {
                    resp.put("success", false);
                    resp.put("error", "Rejected stale GPS coordinate older than 30 seconds.");
                    return ResponseEntity.badRequest().body(resp);
                }
            }

            locationDao.recordLocation(tripId, busId, lat, lon, accuracy, speed, heading, fixMs);

            // Automatic consecutive GPS deviation check & active rerouting (never blocks/fails GPS saving)
            Trip updatedTrip = activeTrip;
            try {
                Double accVal = accuracy != null ? accuracy.doubleValue() : null;
                updatedTrip = dynamicRoutingService.processLiveGpsUpdate(activeTrip, lat.doubleValue(), lon.doubleValue(), accVal);
            } catch (Exception routingEx) {
                System.err.println("[DynamicRouting notice]: " + routingEx.getMessage());
            }

            Map<String, Object> liveEvent = new HashMap<>();
            liveEvent.put("trip_id", activeTrip.getId());
            liveEvent.put("bus_id", activeTrip.getBusId());
            liveEvent.put("bus_number", activeTrip.getBusNumber());
            liveEvent.put("bus_name", activeTrip.getBusName());
            liveEvent.put("route_id", activeTrip.getRouteId());
            liveEvent.put("route_name", activeTrip.getRouteName());
            liveEvent.put("driver_id", driver.getId());
            liveEvent.put("driver_name", activeTrip.getDriverName());
            liveEvent.put("driver_phone", activeTrip.getDriverPhone());
            liveEvent.put("latitude", lat);
            liveEvent.put("longitude", lon);
            liveEvent.put("accuracy", accuracy);
            liveEvent.put("speed", speed);
            liveEvent.put("heading", heading);
            liveEvent.put("time_ago", "just now");
            liveEvent.put("is_stale", false);
            String devStatus = updatedTrip != null && updatedTrip.getRouteDeviationStatus() != null
                    ? updatedTrip.getRouteDeviationStatus() : "ON_ROUTE";
            Integer nextReqStopId = updatedTrip != null ? updatedTrip.getNextRequiredStopId() : null;
            String nextReqStopName = null;
            if (nextReqStopId != null) {
                try {
                    BusStop ns = routeDao.findStopById(nextReqStopId);
                    if (ns != null) nextReqStopName = ns.getStopName();
                } catch (Exception ignored) {}
            }
            liveEvent.put("route_version", updatedTrip != null ? updatedTrip.getRouteVersion() : 1);
            liveEvent.put("route_deviation_status", devStatus);
            liveEvent.put("is_rerouted", "REROUTED".equalsIgnoreCase(devStatus));
            liveEvent.put("routing_unavailable", "ROUTING_UNAVAILABLE".equalsIgnoreCase(devStatus));
            liveEvent.put("next_required_stop_id", nextReqStopId);
            liveEvent.put("next_stop_id", nextReqStopId);
            liveEvent.put("next_stop_name", nextReqStopName);
            liveEvent.put("reroute_reason", updatedTrip != null ? updatedTrip.getRerouteReason() : null);
            liveEvent.put("timestamp", java.time.Instant.ofEpochMilli(fixMs).toString());
            liveEvent.put("updated_at_ms", fixMs);
            liveEvent.put("updatedAtMs", fixMs);
            liveLocationStreamService.broadcastLocation(liveEvent);

            resp.put("success", true);
            resp.put("updated_at_ms", fixMs);
            resp.put("message", "Location broadcast recorded.");
            resp.put("route_version", liveEvent.get("route_version"));
            resp.put("route_deviation_status", liveEvent.get("route_deviation_status"));
            resp.put("reroute_reason", liveEvent.get("reroute_reason"));
            resp.put("timestamp", liveEvent.get("timestamp"));
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", "Invalid telemetry data: " + e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }
}
