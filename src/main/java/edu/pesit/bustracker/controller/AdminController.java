package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.AdminAuthService;
import edu.pesit.bustracker.service.CollegeStudentService;
import edu.pesit.bustracker.service.FeePaymentService;
import edu.pesit.bustracker.service.PasswordService;
import edu.pesit.bustracker.service.StudentSpreadsheetService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final BusDao busDao;
    private final DriverDao driverDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final UserDao userDao;
    private final PasswordService passwordService;
    private final CollegeStudentDao collegeStudentDao;
    private final CollegeStudentService collegeStudentService;
    private final StudentSpreadsheetService studentSpreadsheetService;
    private final FeePaymentService feePaymentService;
    private final AdminAuthService adminAuthService;

    public AdminController(BusDao busDao, DriverDao driverDao, RouteDao routeDao,
                           TripDao tripDao, UserDao userDao, PasswordService passwordService,
                           CollegeStudentDao collegeStudentDao,
                           CollegeStudentService collegeStudentService,
                           StudentSpreadsheetService studentSpreadsheetService,
                           FeePaymentService feePaymentService,
                           AdminAuthService adminAuthService) {
        this.busDao = busDao;
        this.driverDao = driverDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.userDao = userDao;
        this.passwordService = passwordService;
        this.collegeStudentDao = collegeStudentDao;
        this.collegeStudentService = collegeStudentService;
        this.studentSpreadsheetService = studentSpreadsheetService;
        this.feePaymentService = feePaymentService;
        this.adminAuthService = adminAuthService;
    }

    private boolean isAdmin(HttpSession session) {
        return adminAuthService.requireActiveAdmin(session) != null;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        AdminAccount currentAdmin = adminAuthService.requireActiveAdmin(session);
        if (currentAdmin == null) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Approved and active Administrator privileges required.");
            return "redirect:/login?role=admin";
        }
        boolean isSuperAdmin = adminAuthService.isSuperAdmin(currentAdmin);
        model.addAttribute("current_admin", currentAdmin);
        model.addAttribute("is_super_admin", isSuperAdmin);
        if (isSuperAdmin) {
            List<AdminAccount> allAdmins = adminAuthService.listAllAdmins();
            List<AdminAccount> pendingAdmins = adminAuthService.listPendingAdmins();
            long approvedActive = allAdmins.stream().filter(a -> "APPROVED".equalsIgnoreCase(a.getApprovalStatus()) && Boolean.TRUE.equals(a.getActiveStatus())).count();
            long rejectedCount = allAdmins.stream().filter(a -> "REJECTED".equalsIgnoreCase(a.getApprovalStatus())).count();
            long deactivatedCount = allAdmins.stream().filter(a -> "APPROVED".equalsIgnoreCase(a.getApprovalStatus()) && !Boolean.TRUE.equals(a.getActiveStatus())).count();
            model.addAttribute("all_admins", allAdmins);
            model.addAttribute("pending_admins", pendingAdmins);
            model.addAttribute("pending_admin_count", pendingAdmins.size());
            model.addAttribute("admin_mgmt_stats", Map.of(
                    "pending", pendingAdmins.size(),
                    "approved_active", approvedActive,
                    "rejected", rejectedCount,
                    "deactivated", deactivatedCount
            ));
        } else {
            model.addAttribute("pending_admin_count", 0);
        }

        // Gather fleet KPI statistics
        Map<String, Object> stats = new HashMap<>();
        stats.put("total_buses", busDao.countTotalBuses());
        stats.put("active_buses", busDao.countActiveBuses());
        stats.put("inactive_buses", busDao.countInactiveBuses());
        stats.put("total_drivers", driverDao.countTotalDrivers());
        stats.put("available_drivers", driverDao.countAvailableDrivers());
        stats.put("total_routes", routeDao.countRoutes());
        stats.put("active_trips", tripDao.countActiveTrips());
        stats.put("completed_trips", tripDao.countCompletedTrips());
        stats.put("total_trips", tripDao.countTotalTrips());
        stats.put("total_students", userDao.countStudents());

        List<Bus> buses = busDao.findAllBuses(null);
        List<Driver> drivers = driverDao.findAllDrivers();
        List<Route> routes = routeDao.findAllRoutes();
        List<Trip> activeTrips = tripDao.findAllActiveTrips();
        List<Trip> completedTrips = tripDao.findRecentCompletedTrips(30);
        List<Trip> tripHistory = tripDao.findTripHistory(50);
        List<Trip> allTrips = tripDao.findAllTripsForReport();
        List<Student> students = userDao.findAllStudents();

        model.addAttribute("stats", stats);
        model.addAttribute("buses", buses);
        model.addAttribute("drivers", drivers);
        model.addAttribute("routes", routes);
        model.addAttribute("active_trips", activeTrips);
        model.addAttribute("completed_trips", completedTrips);
        Map<Integer, List<BusStop>> activeTripStopsMap = new HashMap<>();
        Map<Integer, List<BusStop>> stopsByRouteId = new HashMap<>();
        for (Route r : routes) {
            stopsByRouteId.put(r.getId(), r.getStops() != null ? r.getStops() : List.of());
        }
        for (Trip t : activeTrips) {
            activeTripStopsMap.put(t.getId(), stopsByRouteId.getOrDefault(t.getRouteId(), List.of()));
        }
        model.addAttribute("active_trip_stops_map", activeTripStopsMap);
        model.addAttribute("trip_history", tripHistory);
        model.addAttribute("all_trips", allTrips);
        model.addAttribute("students", students);
        model.addAttribute("official_students", collegeStudentDao.findAll(null, null));
        model.addAttribute("college_student_stats", collegeStudentDao.getSummaryCounts());
        model.addAttribute("catalog_stops", routeDao.searchCatalogStops(""));
        model.addAttribute("fee_payments", feePaymentService.getAllRecentPayments());
        model.addAttribute("mail_config", feePaymentService.getMailConfigStatus());
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "admin_dashboard";
    }

    // Bus Fleet Management
    @PostMapping("/bus/add")
    public String addBus(@RequestParam("bus_number") String busNumber,
                         @RequestParam("bus_name") String busName,
                         @RequestParam(value = "capacity", defaultValue = "50") int capacity,
                         @RequestParam(value = "status", defaultValue = "active") String status,
                         HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            busDao.createBus(busNumber.trim(), busName.trim(), capacity, status);
            redirectAttributes.addFlashAttribute("success", "Bus added successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add bus: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/edit/{id}")
    public String editBus(@PathVariable("id") int id,
                          @RequestParam("bus_number") String busNumber,
                          @RequestParam("bus_name") String busName,
                          @RequestParam(value = "capacity", defaultValue = "50") int capacity,
                          @RequestParam(value = "status", defaultValue = "active") String status,
                          HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            busDao.updateBus(id, busNumber.trim(), busName.trim(), capacity, status);
            redirectAttributes.addFlashAttribute("success", "Bus updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/delete/{id}")
    public String deleteBus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            busDao.deleteBus(id);
            redirectAttributes.addFlashAttribute("success", "Bus removed from fleet.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Delete failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=buses";
    }

    // Driver Management
    @PostMapping("/driver/add")
    public String addDriver(@RequestParam(value = "username", required = false) String username,
                            @RequestParam("full_name") String fullName,
                            @RequestParam("email") String email,
                            @RequestParam(value = "password", defaultValue = "driver123") String password,
                            @RequestParam("license_number") String licenseNumber,
                            @RequestParam("phone") String phone,
                            @RequestParam(value = "experience_years", defaultValue = "0") int exp,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String normalizedPhone = edu.pesit.bustracker.dao.DriverDao.normalizeIndianPhoneLast10(phone);
            if (normalizedPhone.length() != 10) {
                normalizedPhone = phone != null ? phone.trim() : "";
            }
            String internalUsername = (username != null && !username.isBlank())
                    ? username.trim()
                    : driverDao.generateUniqueDriverUsername(fullName, normalizedPhone);
            String hash = passwordService.hashPassword(password);
            driverDao.createDriver(internalUsername, email.trim(), hash, fullName.trim(), licenseNumber.trim(), normalizedPhone, exp, "available");
            redirectAttributes.addFlashAttribute("success", "Driver added successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Driver creation failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/delete/{id}")
    public String deleteDriver(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            driverDao.deleteDriver(id);
            redirectAttributes.addFlashAttribute("success", "Driver removed successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Delete failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/unassign/{id}")
    public String unassignDriverRoute(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            driverDao.unassignDriver(id);
            redirectAttributes.addFlashAttribute("success", "Driver unassigned from route.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Unassign failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/assign-route")
    public String assignRouteToDriver(@RequestParam("driver_id") int driverId,
                                      @RequestParam(value = "bus_id", required = false) Integer busId,
                                      @RequestParam("starting_point") String startingPoint,
                                      @RequestParam("destination") String destination,
                                      @RequestParam(value = "start_lat", required = false) BigDecimal startLat,
                                      @RequestParam(value = "start_lon", required = false) BigDecimal startLon,
                                      @RequestParam(value = "dest_lat", required = false) BigDecimal destLat,
                                      @RequestParam(value = "dest_lon", required = false) BigDecimal destLon,
                                      @RequestParam(value = "matched_route_id", required = false) Integer matchedRouteId,
                                      @RequestParam(value = "is_full_forward", defaultValue = "false") boolean isFullForward,
                                      @RequestParam(value = "return_tab", defaultValue = "drivers") String returnTab,
                                      @RequestParam(value = "stop_names", required = false) List<String> stopNames,
                                      @RequestParam(value = "stop_lats", required = false) List<BigDecimal> stopLats,
                                      @RequestParam(value = "stop_lons", required = false) List<BigDecimal> stopLons,
                                      HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        String targetTab = "assign-driver".equals(returnTab) ? "assign-driver" : "drivers";
        try {
            String start = startingPoint != null ? startingPoint.trim() : "";
            String dest = destination != null ? destination.trim() : "";
            if (start.isBlank() || dest.isBlank()) {
                redirectAttributes.addFlashAttribute("error", "Starting location and destination are required.");
                return "redirect:/admin/dashboard?tab=" + targetTab;
            }
            boolean sameCoords = startLat != null && startLon != null && destLat != null && destLon != null
                    && Math.abs(startLat.doubleValue() - destLat.doubleValue()) < 0.00015
                    && Math.abs(startLon.doubleValue() - destLon.doubleValue()) < 0.00015;
            if (start.equalsIgnoreCase(dest) || sameCoords) {
                redirectAttributes.addFlashAttribute("error", "Start Location and Destination cannot be the same place.");
                return "redirect:/admin/dashboard?tab=" + targetTab;
            }

            // Re-resolve stored stops on backend if none were submitted
            List<Map<String, Object>> autoStops = List.of();
            if (stopNames == null || stopNames.isEmpty()) {
                Map<String, Object> resolved = routeDao.resolveStopsBetweenEndpoints(start, dest);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> sList = (List<Map<String, Object>>) resolved.get("stops");
                if (sList != null) autoStops = sList;
                if (matchedRouteId == null && resolved.get("matchedRouteId") instanceof Number n) {
                    matchedRouteId = n.intValue();
                }
                if (Boolean.TRUE.equals(resolved.get("isFullForwardRoute"))) {
                    isFullForward = true;
                }
            }

            int targetRouteId = -1;
            int loadedStopCount = 0;

            if (matchedRouteId != null && isFullForward) {
                Route existing = routeDao.findById(matchedRouteId);
                if (existing != null) {
                    targetRouteId = existing.getId();
                    Integer effectiveBusId = (busId != null && busId > 0) ? busId : existing.getAssignedBusId();
                    routeDao.updateRoute(
                        existing.getId(), existing.getRouteName(),
                        existing.getStartingPoint() != null ? existing.getStartingPoint() : existing.getSource(),
                        existing.getDestination(), existing.getDepartureTime(), existing.getEstimatedArrivalTime(),
                        "active", effectiveBusId, driverId, existing.getDescription(), existing.getTotalDistanceKm(),
                        existing.getCategory() != null ? existing.getCategory() : "college"
                    );
                    loadedStopCount = existing.getStops() != null ? existing.getStops().size() : 0;
                }
            }

            if (targetRouteId <= 0) {
                Route sameEndpoints = routeDao.findRouteByEndpoints(start, dest);
                if (sameEndpoints != null && (sameEndpoints.getAssignedDriverId() == null || sameEndpoints.getAssignedDriverId() == driverId)) {
                    targetRouteId = sameEndpoints.getId();
                    Integer effectiveBusId = (busId != null && busId > 0) ? busId : sameEndpoints.getAssignedBusId();
                    routeDao.updateRoute(
                        sameEndpoints.getId(), sameEndpoints.getRouteName(), start, dest,
                        sameEndpoints.getDepartureTime(), sameEndpoints.getEstimatedArrivalTime(),
                        "active", effectiveBusId, driverId, sameEndpoints.getDescription(),
                        sameEndpoints.getTotalDistanceKm(), sameEndpoints.getCategory() != null ? sameEndpoints.getCategory() : "college"
                    );
                    loadedStopCount = sameEndpoints.getStops() != null ? sameEndpoints.getStops().size() : 0;
                } else {
                    String routeName = routeDao.makeUniqueRouteName(start + " to " + dest);
                    targetRouteId = routeDao.createRoute(
                        routeName, start, dest, "08:00 AM", "09:00 AM", "active",
                        busId, driverId, "Auto-assigned corridor route", BigDecimal.ZERO, "college"
                    );
                    if (stopNames != null && !stopNames.isEmpty()) {
                        java.util.Set<String> seen = new java.util.HashSet<>();
                        int order = 1;
                        for (int i = 0; i < stopNames.size(); i++) {
                            String sn = stopNames.get(i);
                            if (sn != null && !sn.isBlank() && seen.add(sn.trim().toLowerCase())) {
                                BigDecimal lat = (stopLats != null && i < stopLats.size() && stopLats.get(i) != null) ? stopLats.get(i) : BigDecimal.ZERO;
                                BigDecimal lon = (stopLons != null && i < stopLons.size() && stopLons.get(i) != null) ? stopLons.get(i) : BigDecimal.ZERO;
                                routeDao.createStop(targetRouteId, sn.trim(), lat, lon, order++);
                                loadedStopCount++;
                            }
                        }
                    } else if (!autoStops.isEmpty()) {
                        int order = 1;
                        for (Map<String, Object> st : autoStops) {
                            routeDao.createStop(
                                targetRouteId,
                                String.valueOf(st.get("stopName")),
                                (BigDecimal) st.get("latitude"),
                                (BigDecimal) st.get("longitude"),
                                order++
                            );
                            loadedStopCount++;
                        }
                    } else if (startLat != null && startLon != null && destLat != null && destLon != null) {
                        routeDao.createStop(targetRouteId, start, startLat, startLon, 1);
                        routeDao.createStop(targetRouteId, dest, destLat, destLon, 2);
                        loadedStopCount = 2;
                    }
                }
            }

            if (targetRouteId > 0) {
                routeDao.updateRouteEndpointsCoordinates(targetRouteId, startLat, startLon, destLat, destLon);
            }

            redirectAttributes.addFlashAttribute("success",
                "Route (" + start + " -> " + dest + ") assigned to driver with " + loadedStopCount + " stops loaded automatically.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to assign route: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=" + targetTab;
    }

    @PostMapping("/driver/edit/{id}")
    public String editDriver(@PathVariable("id") int id,
                             @RequestParam("full_name") String fullName,
                             @RequestParam("email") String email,
                             @RequestParam("license_number") String licenseNumber,
                             @RequestParam("phone") String phone,
                             @RequestParam(value = "experience_years", defaultValue = "0") int exp,
                             @RequestParam(value = "status", defaultValue = "available") String status,
                             HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String normalizedPhone = edu.pesit.bustracker.dao.DriverDao.normalizeIndianPhoneLast10(phone);
            if (normalizedPhone.length() != 10) {
                normalizedPhone = phone != null ? phone.trim() : "";
            }
            driverDao.updateDriver(id, fullName.trim(), email.trim(), licenseNumber.trim(), normalizedPhone, exp, status.trim());
            redirectAttributes.addFlashAttribute("success", "Driver profile updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Driver update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/toggle-status/{id}")
    public String toggleDriverStatus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            driverDao.toggleDriverStatus(id);
            redirectAttributes.addFlashAttribute("success", "Driver status toggled successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update driver status: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    // Student Management
    @PostMapping("/student/edit/{id}")
    public String editStudent(@PathVariable("id") int id,
                              @RequestParam("full_name") String fullName,
                              @RequestParam("email") String email,
                              @RequestParam("roll_number") String rollNumber,
                              @RequestParam("department") String department,
                              @RequestParam("phone") String phone,
                              HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.updateStudent(id, fullName.trim(), email.trim(), rollNumber.trim(), department.trim(), phone.trim());
            redirectAttributes.addFlashAttribute("success", "Student record updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Student update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=students";
    }

    @PostMapping("/student/toggle-status/{id}")
    public String toggleStudentStatus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.toggleStudentStatus(id);
            redirectAttributes.addFlashAttribute("success", "Student account status updated.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to toggle student account: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=students";
    }

    @PostMapping("/student/delete/{id}")
    public String deleteStudent(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.deleteStudent(id);
            redirectAttributes.addFlashAttribute("success", "Student account deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete student: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=students";
    }

    // Routes & Stops Management
    @PostMapping("/route/add")
    public String addRoute(@RequestParam(value = "route_name", required = false) String routeName,
                           @RequestParam(value = "starting_point", required = false) String startingPoint,
                           @RequestParam(value = "source", required = false) String source,
                           @RequestParam(value = "destination", required = false) String destination,
                           @RequestParam(value = "auto_name", defaultValue = "false") boolean autoName,
                           @RequestParam(value = "departure_time", defaultValue = "08:00 AM") String departureTime,
                           @RequestParam(value = "estimated_arrival_time", defaultValue = "09:00 AM") String estimatedArrivalTime,
                           @RequestParam(value = "status", defaultValue = "active") String status,
                           @RequestParam(value = "assigned_bus_id", required = false) Integer assignedBusId,
                           @RequestParam(value = "assigned_driver_id", required = false) Integer assignedDriverId,
                           @RequestParam(value = "total_distance_km", defaultValue = "0.0") BigDecimal distanceKm,
                           @RequestParam(value = "description", required = false) String description,
                           @RequestParam(value = "stop_names", required = false) List<String> stopNames,
                           @RequestParam(value = "stop_lats", required = false) List<BigDecimal> stopLats,
                           @RequestParam(value = "stop_lons", required = false) List<BigDecimal> stopLons,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String start = (startingPoint != null && !startingPoint.isBlank()) ? startingPoint.trim() : (source != null ? source.trim() : "");
            String dest = (destination != null && !destination.isBlank()) ? destination.trim() : "";

            if (start.isBlank() && stopNames != null && !stopNames.isEmpty() && stopNames.get(0) != null) {
                start = stopNames.get(0).trim();
            }
            if (dest.isBlank() && stopNames != null && stopNames.size() >= 2 && stopNames.get(stopNames.size() - 1) != null) {
                dest = stopNames.get(stopNames.size() - 1).trim();
            }

            if (start.isBlank() || dest.isBlank()) {
                redirectAttributes.addFlashAttribute("error", "Please add at least 2 stops before saving.");
                return "redirect:/admin/dashboard?tab=routes";
            }

            String finalRouteName;
            if (routeName == null || routeName.isBlank()) {
                finalRouteName = routeDao.makeUniqueRouteName(start + " to " + dest);
            } else if (autoName) {
                finalRouteName = routeDao.makeUniqueRouteName(routeName.trim());
            } else {
                if (routeDao.routeNameExists(routeName)) {
                    redirectAttributes.addFlashAttribute("error", "A route named '" + routeName.trim() + "' already exists. Please use a unique Route Name.");
                    return "redirect:/admin/dashboard?tab=routes";
                }
                finalRouteName = routeName.trim();
            }

            if (departureTime == null || departureTime.isBlank()) departureTime = "08:00 AM";
            if (estimatedArrivalTime == null || estimatedArrivalTime.isBlank()) estimatedArrivalTime = "09:00 AM";
            if (status == null || status.isBlank()) status = "active";
            if (distanceKm == null) distanceKm = BigDecimal.ZERO;

            int newRouteId = routeDao.createRoute(finalRouteName, start, dest, departureTime.trim(), estimatedArrivalTime.trim(), status, assignedBusId, assignedDriverId, description, distanceKm, "college");
            
            // Add initial sequenced stops, deduplicating within the route and linking canonical catalog records
            if (stopNames != null && !stopNames.isEmpty()) {
                java.util.Set<String> seenStops = new java.util.HashSet<>();
                int order = 1;
                for (int i = 0; i < stopNames.size(); i++) {
                    String sName = stopNames.get(i);
                    if (sName != null && !sName.isBlank()) {
                        String clean = sName.trim();
                        if (!seenStops.add(clean.toLowerCase())) {
                            continue;
                        }
                        BigDecimal lat = (stopLats != null && i < stopLats.size() && stopLats.get(i) != null) ? stopLats.get(i) : BigDecimal.ZERO;
                        BigDecimal lon = (stopLons != null && i < stopLons.size() && stopLons.get(i) != null) ? stopLons.get(i) : BigDecimal.ZERO;
                        routeDao.createStop(newRouteId, clean, lat, lon, order++);
                    }
                }
            }

            redirectAttributes.addFlashAttribute("success", "Route '" + finalRouteName + "' and its stops saved successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Route creation failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/toggle-status/{id}")
    public String toggleRouteStatus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.toggleRouteStatus(id);
            redirectAttributes.addFlashAttribute("success", "Route status toggled.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update route status: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/delete/{id}")
    public String deleteRoute(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.deleteRoute(id);
            redirectAttributes.addFlashAttribute("success", "Route deleted successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Delete failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/edit/{id}")
    public String editRoute(@PathVariable("id") int id,
                            @RequestParam("route_name") String routeName,
                            @RequestParam(value = "starting_point", required = false) String startingPoint,
                            @RequestParam(value = "source", required = false) String source,
                            @RequestParam("destination") String destination,
                            @RequestParam(value = "departure_time", defaultValue = "08:00 AM") String departureTime,
                            @RequestParam(value = "estimated_arrival_time", defaultValue = "09:00 AM") String estimatedArrivalTime,
                            @RequestParam(value = "status", defaultValue = "active") String status,
                            @RequestParam(value = "assigned_bus_id", required = false) Integer assignedBusId,
                            @RequestParam(value = "assigned_driver_id", required = false) Integer assignedDriverId,
                            @RequestParam(value = "total_distance_km", defaultValue = "0.0") BigDecimal distanceKm,
                            @RequestParam(value = "description", required = false) String description,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String start = (startingPoint != null && !startingPoint.isBlank()) ? startingPoint.trim() : (source != null ? source.trim() : "");
            routeDao.updateRoute(id, routeName.trim(), start, destination.trim(), departureTime.trim(), estimatedArrivalTime.trim(), status, assignedBusId, assignedDriverId, description, distanceKm, "college");
            redirectAttributes.addFlashAttribute("success", "Route updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Route update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/add")
    public String addStop(@RequestParam("route_id") int routeId,
                          @RequestParam("stop_name") String stopName,
                          @RequestParam("latitude") BigDecimal latitude,
                          @RequestParam("longitude") BigDecimal longitude,
                          @RequestParam(value = "stop_order", required = false) Integer stopOrder,
                          HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.createStop(routeId, stopName.trim(), latitude, longitude, stopOrder);
            redirectAttributes.addFlashAttribute("success", "Stop added to route.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add stop: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/delete/{id}")
    public String deleteStop(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.deleteStop(id);
            redirectAttributes.addFlashAttribute("success", "Stop removed.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete stop: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/edit/{id}")
    public String editStop(@PathVariable("id") int id,
                           @RequestParam("stop_name") String stopName,
                           @RequestParam("latitude") BigDecimal latitude,
                           @RequestParam("longitude") BigDecimal longitude,
                           @RequestParam(value = "stop_order", required = false) Integer stopOrder,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.updateStop(id, stopName.trim(), latitude, longitude, stopOrder);
            redirectAttributes.addFlashAttribute("success", "Bus stop updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update stop: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/trip/end/{id}")
    public String forceEndTrip(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            tripDao.endTrip(id);
            redirectAttributes.addFlashAttribute("success", "Trip terminated by administrator.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to terminate trip: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=trips";
    }

    // Reports Export
    @GetMapping("/reports/export-csv")
    public void exportTripsCsv(HttpSession session, HttpServletResponse response) throws IOException {
        if (!isAdmin(session)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Unauthorized");
            return;
        }

        response.setContentType("text/csv");
        response.setHeader("Content-Disposition", "attachment; filename=\"pesitm_trips_report.csv\"");

        List<Trip> trips = tripDao.findAllTripsForReport();
        try (PrintWriter writer = response.getWriter()) {
            writer.println("Trip ID,Bus Number,Fleet Name,Driver Name,Driver Phone,Route Name,Source,Destination,Start Time,End Time,Status,Shift Notes");
            for (Trip t : trips) {
                writer.printf("\"#%d\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\"%n",
                        t.getId(),
                        escapeCsv(t.getBusNumber()),
                        escapeCsv(t.getBusName()),
                        escapeCsv(t.getDriverName()),
                        escapeCsv(t.getDriverPhone()),
                        escapeCsv(t.getRouteName()),
                        escapeCsv(t.getSource()),
                        escapeCsv(t.getDestination()),
                        t.getStartTime() != null ? t.getStartTime().toString() : "",
                        t.getEndTime() != null ? t.getEndTime().toString() : "In Progress",
                        escapeCsv(t.getStatus()),
                        escapeCsv(t.getNotes() != null ? t.getNotes() : "")
                );
            }
        }
    }

    private String escapeCsv(String val) {
        if (val == null) return "";
        return val.replace("\"", "\"\"");
    }

    // =========================================================================
    // College Student Management (Official Student Records, Excel/CSV & USN)
    // =========================================================================

    @PostMapping("/college-students/add")
    public String addOfficialCollegeStudent(
            @RequestParam("full_name") String fullName,
            @RequestParam(value = "usn", required = false) String usn,
            @RequestParam("department") String department,
            @RequestParam("year_of_study") String yearOfStudy,
            @RequestParam("email") String email,
            @RequestParam("phone") String phone,
            @RequestParam(value = "pickup_stop", required = false) String pickupStop,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";

        String validationErr = collegeStudentService.validateAdminStudentInput(
                fullName, usn, department, yearOfStudy, email, phone, null);
        if (validationErr != null) {
            redirectAttributes.addFlashAttribute("error", validationErr);
            return "redirect:/admin/dashboard?tab=college-students";
        }

        try {
            OfficialCollegeStudent created = collegeStudentDao.createOfficialStudent(
                    fullName, usn, department, yearOfStudy, email, phone, pickupStop, null);
            String msg = "Added official student: " + created.getFullName()
                    + " (Student ID: " + created.getStudentId()
                    + ", USN Status: " + created.getUsnVerificationStatus() + ")";
            redirectAttributes.addFlashAttribute("success", msg);
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Could not add student record: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=college-students";
    }

    @PostMapping("/college-students/edit/{id}")
    public String editOfficialCollegeStudent(
            @PathVariable("id") int id,
            @RequestParam("full_name") String fullName,
            @RequestParam(value = "usn", required = false) String usn,
            @RequestParam("department") String department,
            @RequestParam("year_of_study") String yearOfStudy,
            @RequestParam("email") String email,
            @RequestParam("phone") String phone,
            @RequestParam(value = "pickup_stop", required = false) String pickupStop,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";

        String validationErr = collegeStudentService.validateAdminStudentInput(
                fullName, usn, department, yearOfStudy, email, phone, id);
        if (validationErr != null) {
            redirectAttributes.addFlashAttribute("error", validationErr);
            return "redirect:/admin/dashboard?tab=college-students";
        }

        try {
            collegeStudentDao.updateOfficialStudent(id, fullName, usn, department, yearOfStudy, email, phone, pickupStop);
            redirectAttributes.addFlashAttribute("success", "Official student record updated.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update student: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=college-students";
    }

    @PostMapping("/college-students/delete/{id}")
    public String deleteOfficialCollegeStudent(@PathVariable("id") int id,
                                               HttpSession session,
                                               RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            collegeStudentDao.deleteOfficialStudent(id);
            redirectAttributes.addFlashAttribute("success", "Official student record deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete record: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=college-students";
    }

    @PostMapping("/college-students/approve-usn/{id}")
    public String approvePendingUsn(@PathVariable("id") int id,
                                    @RequestParam(value = "usn", required = false) String usnParam,
                                    HttpSession session,
                                    RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        OfficialCollegeStudent official = collegeStudentDao.findById(id);
        if (official == null) {
            redirectAttributes.addFlashAttribute("error", "Official student record not found.");
            return "redirect:/admin/dashboard?tab=college-students";
        }

        String candidateUsn = (usnParam != null && !usnParam.isBlank()) ? usnParam.trim().toUpperCase() : official.getPendingUsn();
        if (candidateUsn == null || candidateUsn.isBlank()) {
            redirectAttributes.addFlashAttribute("error", "No pending USN provided to verify.");
            return "redirect:/admin/dashboard?tab=college-students";
        }
        if (collegeStudentDao.existsUsnConflict(candidateUsn, id)) {
            redirectAttributes.addFlashAttribute("error", "Duplicate USN: " + candidateUsn + " belongs to another student.");
            return "redirect:/admin/dashboard?tab=college-students";
        }
        collegeStudentDao.verifyAndMarkUsnVerified(id, candidateUsn);
        redirectAttributes.addFlashAttribute("success", "USN " + candidateUsn + " verified and linked for " + official.getFullName() + ".");
        return "redirect:/admin/dashboard?tab=college-students";
    }

    @PostMapping("/college-students/regenerate-pin/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> regenerateStudentVerificationPin(@PathVariable("id") int id, HttpSession session) {
        if (!isAdmin(session)) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Unauthorized"));
        }
        String pin = collegeStudentDao.regenerateVerificationPin(id);
        return ResponseEntity.ok(Map.of("success", true, "verification_code", pin));
    }

    @GetMapping("/college-students/list")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listOfficialCollegeStudents(
            @RequestParam(value = "q", defaultValue = "") String query,
            @RequestParam(value = "status", defaultValue = "all") String status,
            HttpSession session) {
        if (!isAdmin(session)) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Unauthorized"));
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "students", collegeStudentDao.findAll(query, status),
                "stats", collegeStudentDao.getSummaryCounts()
        ));
    }

    @GetMapping("/college-students/template")
    public ResponseEntity<byte[]> downloadStudentTemplate(
            @RequestParam(value = "format", defaultValue = "xlsx") String format,
            HttpSession session) throws Exception {
        if (!isAdmin(session)) {
            return ResponseEntity.status(403).build();
        }
        if ("csv".equalsIgnoreCase(format)) {
            byte[] data = studentSpreadsheetService.generateCsvTemplate();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"college_students_template.csv\"")
                    .contentType(MediaType.parseMediaType("text/csv"))
                    .body(data);
        }
        byte[] data = studentSpreadsheetService.generateExcelTemplate();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"college_students_template.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(data);
    }

    @PostMapping("/college-students/preview")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> previewCollegeStudentUpload(
            @RequestParam("file") MultipartFile file,
            HttpSession session) {
        if (!isAdmin(session)) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Unauthorized"));
        }
        try {
            return ResponseEntity.ok(studentSpreadsheetService.parseAndValidateUpload(file));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @PostMapping("/college-students/import")
    @ResponseBody
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> importCollegeStudentRows(
            @RequestBody Map<String, Object> payload,
            HttpSession session) {
        if (!isAdmin(session)) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Unauthorized"));
        }
        Object rowsObj = payload.get("rows");
        List<Map<String, Object>> rows = (rowsObj instanceof List<?> l)
                ? (List<Map<String, Object>>) l
                : List.of();
        Map<String, Object> result = studentSpreadsheetService.importRows(rows);
        result.put("stats", collegeStudentDao.getSummaryCounts());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/fee-payments/mail-config")
    public String saveFeeMailConfig(@RequestParam(value = "smtp_host", defaultValue = "smtp.gmail.com") String smtpHost,
                                    @RequestParam(value = "smtp_port", defaultValue = "587") Integer smtpPort,
                                    @RequestParam("smtp_username") String smtpUsername,
                                    @RequestParam(value = "smtp_password", required = false) String smtpPassword,
                                    @RequestParam(value = "send_test", defaultValue = "false") boolean sendTest,
                                    @RequestParam(value = "test_recipient", required = false) String testRecipient,
                                    HttpSession session,
                                    RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        Map<String, Object> res = feePaymentService.saveAndVerifyMailConfig(
                smtpHost, smtpPort, smtpUsername, smtpPassword, sendTest, testRecipient);
        if (Boolean.TRUE.equals(res.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(res.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(res.get("error")));
        }
        return "redirect:/admin/dashboard?tab=fee-mail";
    }

    @PostMapping("/fee-payments/resend/{id}")
    public String resendFeePayment(@PathVariable("id") int id,
                                   HttpSession session,
                                   RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        Map<String, Object> res = feePaymentService.resendFeePaymentEmail(id);
        if (Boolean.TRUE.equals(res.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(res.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(res.get("error")));
        }
        return "redirect:/admin/dashboard?tab=fee-mail";
    }

    // ================================================================
    // Super Admin Exclusive Admin Management (Approve, Reject, Replace)
    // ================================================================
    @PostMapping("/management/approve/{id}")
    public String approveAdminAccount(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (adminAuthService.requireSuperAdmin(session) == null) {
            redirectAttributes.addFlashAttribute("error", "Forbidden (403): Only Super Admin can approve admin accounts.");
            return isAdmin(session) ? "redirect:/admin/dashboard" : "redirect:/login?role=admin";
        }
        Map<String, Object> res = adminAuthService.approveAdmin(session, id);
        if (Boolean.TRUE.equals(res.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(res.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(res.get("error")));
        }
        return "redirect:/admin/dashboard?tab=admin-management";
    }

    @PostMapping("/management/reject/{id}")
    public String rejectAdminAccount(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (adminAuthService.requireSuperAdmin(session) == null) {
            redirectAttributes.addFlashAttribute("error", "Forbidden (403): Only Super Admin can reject admin accounts.");
            return isAdmin(session) ? "redirect:/admin/dashboard" : "redirect:/login?role=admin";
        }
        Map<String, Object> res = adminAuthService.rejectAdmin(session, id);
        if (Boolean.TRUE.equals(res.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(res.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(res.get("error")));
        }
        return "redirect:/admin/dashboard?tab=admin-management";
    }

    @PostMapping("/management/deactivate/{id}")
    public String deactivateAdminAccount(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (adminAuthService.requireSuperAdmin(session) == null) {
            redirectAttributes.addFlashAttribute("error", "Forbidden (403): Only Super Admin can deactivate admin accounts.");
            return isAdmin(session) ? "redirect:/admin/dashboard" : "redirect:/login?role=admin";
        }
        Map<String, Object> res = adminAuthService.deactivateAdmin(session, id);
        if (Boolean.TRUE.equals(res.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(res.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(res.get("error")));
        }
        return "redirect:/admin/dashboard?tab=admin-management";
    }

    @PostMapping("/management/reactivate/{id}")
    public String reactivateAdminAccount(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (adminAuthService.requireSuperAdmin(session) == null) {
            redirectAttributes.addFlashAttribute("error", "Forbidden (403): Only Super Admin can reactivate admin accounts.");
            return isAdmin(session) ? "redirect:/admin/dashboard" : "redirect:/login?role=admin";
        }
        Map<String, Object> res = adminAuthService.reactivateAdmin(session, id);
        if (Boolean.TRUE.equals(res.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(res.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(res.get("error")));
        }
        return "redirect:/admin/dashboard?tab=admin-management";
    }

    @PostMapping("/trip/{tripId}/next-stop")
    public String adminOverrideTripNextStop(@PathVariable("tripId") int tripId,
                                            @RequestParam("stop_id") int stopId,
                                            HttpSession session,
                                            RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login?role=admin";
        Trip trip = tripDao.findById(tripId);
        BusStop stop = routeDao.findStopById(stopId);
        if (trip == null || stop == null || !"active".equalsIgnoreCase(trip.getStatus())) {
            redirectAttributes.addFlashAttribute("error", "Active trip or stop not found.");
            return "redirect:/admin/dashboard";
        }
        tripDao.adminOverrideNextStop(tripId, stopId);
        tripDao.recordRouteChange(tripId, trip.getRouteVersion(), "ADMIN_STOP_UPDATED",
                "Admin set next required stop to " + stop.getStopName(), null, null, stopId, null);
        redirectAttributes.addFlashAttribute("success",
                "Updated active trip #" + tripId + " next required stop to " + stop.getStopName() + ".");
        return "redirect:/admin/dashboard?tab=overview";
    }

    @GetMapping("/management/list")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listAdminAccountsApi(HttpSession session) {
        if (adminAuthService.requireSuperAdmin(session) == null) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Forbidden: Super Admin access required."));
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "admins", adminAuthService.listAllAdmins(),
                "pending", adminAuthService.listPendingAdmins()
        ));
    }
}
