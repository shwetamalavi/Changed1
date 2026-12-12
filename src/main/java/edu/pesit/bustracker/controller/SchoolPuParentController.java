package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.HaversineService;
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
@RequestMapping("/school-pu/parent")
public class SchoolPuParentController {

    private final ParentDao parentDao;
    private final UserDao userDao;
    private final BusDao busDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final LocationDao locationDao;
    private final RouteAssignmentDao routeAssignmentDao;
    private final HaversineService haversineService;

    public SchoolPuParentController(ParentDao parentDao, UserDao userDao, BusDao busDao, RouteDao routeDao,
                                    TripDao tripDao, LocationDao locationDao,
                                    RouteAssignmentDao routeAssignmentDao, HaversineService haversineService) {
        this.parentDao = parentDao;
        this.userDao = userDao;
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.locationDao = locationDao;
        this.routeAssignmentDao = routeAssignmentDao;
        this.haversineService = haversineService;
    }

    @GetMapping("/dashboard")
    public String dashboard(@RequestParam(value = "child_id", required = false) Integer selectedMapId,
                            HttpSession session, Model model, RedirectAttributes redirectAttributes) {

        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");

        if (role == null || (!"parent".equalsIgnoreCase(role) && !"admin".equalsIgnoreCase(role))) {
            User demoParent = userDao.findByUsername("schoolparent");
            if (demoParent != null) {
                session.setAttribute("user_id", demoParent.getId());
                session.setAttribute("username", demoParent.getUsername());
                session.setAttribute("full_name", demoParent.getFullName());
                session.setAttribute("role", "parent");
                Parent p = parentDao.findByUserId(demoParent.getId());
                if (p != null) session.setAttribute("parent_id", p.getId());
                userId = demoParent.getId();
                role = "parent";
            } else {
                redirectAttributes.addFlashAttribute("error", "Access denied: Parent credentials required.");
                return "redirect:/login";
            }
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();

        Parent parent = parentDao.findByUserId(userId);
        if (parent == null) {
            redirectAttributes.addFlashAttribute("error", "Parent profile not found. Please contact administration.");
            return "redirect:/logout";
        }

        List<ParentStudentMap> children = parent.getChildren();
        ParentStudentMap activeChildMap = null;

        if (children != null && !children.isEmpty()) {
            if (selectedMapId != null) {
                activeChildMap = children.stream()
                        .filter(c -> c.getId().equals(selectedMapId))
                        .findFirst()
                        .orElse(children.get(0));
            } else {
                activeChildMap = children.get(0);
            }
        }

        // Gather live details for active child
        List<BusStop> routeStops = List.of();
        BusLocation latestLocation = null;
        Map<String, Object> etaInfo = new HashMap<>();
        boolean isTripLive = false;

        if (activeChildMap != null && activeChildMap.getAssignedBusId() != null) {
            if (activeChildMap.getAssignedRouteId() != null) {
                routeStops = routeDao.findStopsByRouteId(activeChildMap.getAssignedRouteId());
            }

            Bus assignedBus = busDao.findById(activeChildMap.getAssignedBusId());
            if (assignedBus != null && assignedBus.getActiveTripId() != null) {
                isTripLive = true;
                latestLocation = locationDao.findLatestLocationByBusId(assignedBus.getId());

                if (latestLocation != null && activeChildMap.getPickupStopId() != null) {
                    BusStop pickupStop = routeDao.findStopById(activeChildMap.getPickupStopId());
                    if (pickupStop != null) {
                        double distKm = haversineService.calculateDistance(
                                latestLocation.getLatitude().doubleValue(),
                                latestLocation.getLongitude().doubleValue(),
                                pickupStop.getLatitude().doubleValue(),
                                pickupStop.getLongitude().doubleValue()
                        );
                        etaInfo = haversineService.calculateEta(distKm,
                                latestLocation.getSpeed() != null ? latestLocation.getSpeed().doubleValue() : null);
                        etaInfo.put("distance_km", String.format("%.1f", distKm));
                        etaInfo.put("pickup_stop_name", pickupStop.getStopName());
                        etaInfo.put("is_near", distKm <= 1.0);
                    }
                }
            }
        }

        model.addAttribute("parent", parent);
        model.addAttribute("children", children);
        model.addAttribute("active_child", activeChildMap);
        model.addAttribute("route_stops", routeStops);
        model.addAttribute("latest_location", latestLocation);
        model.addAttribute("eta_info", etaInfo);
        model.addAttribute("is_trip_live", isTripLive);
        model.addAttribute("portal_title", "School & PU Parent Portal");

        return "school_pu_parent_dashboard";
    }

    /**
     * Strict Authorization Endpoint for live polling:
     * Validates that the requesting parent owns the child mapping.
     */
    @GetMapping("/api/track-child-bus")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> trackChildBus(@RequestParam("map_id") int mapId, HttpSession session) {
        Map<String, Object> resp = new HashMap<>();

        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");

        if (role == null || (!"parent".equalsIgnoreCase(role) && !"admin".equalsIgnoreCase(role))) {
            resp.put("success", false);
            resp.put("error", "Unauthorized access.");
            return ResponseEntity.status(401).body(resp);
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();

        Parent parent = parentDao.findByUserId(userId);
        if (parent == null) {
            resp.put("success", false);
            resp.put("error", "Parent record not found.");
            return ResponseEntity.status(403).body(resp);
        }

        // Strict Authorization: Verify this parent owns this mapId
        ParentStudentMap childMap = parentDao.findMapById(mapId);
        if (childMap == null || (!parent.getId().equals(childMap.getParentId()) && !"admin".equalsIgnoreCase(role))) {
            resp.put("success", false);
            resp.put("error", "Access denied: You are only authorized to track your own linked child.");
            return ResponseEntity.status(403).body(resp);
        }

        Integer busId = childMap.getAssignedBusId();
        if (busId == null) {
            resp.put("success", true);
            resp.put("has_bus", false);
            resp.put("message", "No bus currently assigned to this student.");
            return ResponseEntity.ok(resp);
        }

        Bus bus = busDao.findById(busId);
        if (bus == null || bus.getActiveTripId() == null) {
            resp.put("success", true);
            resp.put("has_bus", true);
            resp.put("is_active_trip", false);
            resp.put("bus_number", bus != null ? bus.getBusNumber() : childMap.getBusNumber());
            resp.put("bus_name", bus != null ? bus.getBusName() : childMap.getBusName());
            resp.put("route_name", childMap.getRouteName());
            resp.put("driver_name", childMap.getDriverName());
            resp.put("driver_phone", childMap.getDriverPhone());
            resp.put("message", "Bus " + (bus != null ? bus.getBusNumber() : "") + " is currently idle / not on active shift.");
            return ResponseEntity.ok(resp);
        }

        BusLocation loc = locationDao.findLatestLocationByBusId(busId);
        resp.put("success", true);
        resp.put("has_bus", true);
        resp.put("is_active_trip", true);
        resp.put("bus_number", bus.getBusNumber());
        resp.put("bus_name", bus.getBusName());
        resp.put("bus_category", bus.getCategory());
        resp.put("route_name", childMap.getRouteName());
        resp.put("driver_name", bus.getActiveDriverName() != null ? bus.getActiveDriverName() : childMap.getDriverName());
        resp.put("driver_phone", bus.getActiveDriverPhone() != null ? bus.getActiveDriverPhone() : childMap.getDriverPhone());

        if (loc != null) {
            resp.put("has_location", true);
            resp.put("latitude", loc.getLatitude());
            resp.put("longitude", loc.getLongitude());
            resp.put("speed", loc.getSpeed());
            resp.put("heading", loc.getHeading());
            resp.put("time_ago", loc.getTimeAgo());
            resp.put("is_stale", loc.getIsStale());

            if (childMap.getPickupStopId() != null) {
                BusStop pickupStop = routeDao.findStopById(childMap.getPickupStopId());
                if (pickupStop != null) {
                    double dist = haversineService.calculateDistance(
                            loc.getLatitude().doubleValue(), loc.getLongitude().doubleValue(),
                            pickupStop.getLatitude().doubleValue(), pickupStop.getLongitude().doubleValue()
                    );
                    Map<String, Object> eta = haversineService.calculateEta(dist, loc.getSpeed() != null ? loc.getSpeed().doubleValue() : null);
                    resp.put("pickup_distance_km", String.format("%.1f", dist));
                    resp.put("pickup_eta_text", eta.get("eta_text"));
                    resp.put("pickup_minutes", eta.get("minutes"));
                    resp.put("is_arriving", dist <= 1.0);
                    resp.put("pickup_stop_name", pickupStop.getStopName());
                }
            }
        } else {
            resp.put("has_location", false);
        }

        return ResponseEntity.ok(resp);
    }
}
