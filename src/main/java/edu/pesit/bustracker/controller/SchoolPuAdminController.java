package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.AdminAuthService;
import edu.pesit.bustracker.service.HaversineService;
import edu.pesit.bustracker.service.PasswordService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;

@Controller
@RequestMapping("/school-pu/admin")
public class SchoolPuAdminController {

    private final BusDao busDao;
    private final DriverDao driverDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final UserDao userDao;
    private final ParentDao parentDao;
    private final RouteAssignmentDao routeAssignmentDao;
    private final LocationDao locationDao;
    private final HaversineService haversineService;
    private final PasswordService passwordService;
    private final AdminAuthService adminAuthService;

    public SchoolPuAdminController(BusDao busDao, DriverDao driverDao, RouteDao routeDao,
                                   TripDao tripDao, UserDao userDao, ParentDao parentDao,
                                   RouteAssignmentDao routeAssignmentDao, LocationDao locationDao,
                                   HaversineService haversineService,
                                   PasswordService passwordService, AdminAuthService adminAuthService) {
        this.busDao = busDao;
        this.driverDao = driverDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.userDao = userDao;
        this.parentDao = parentDao;
        this.routeAssignmentDao = routeAssignmentDao;
        this.locationDao = locationDao;
        this.haversineService = haversineService;
        this.passwordService = passwordService;
        this.adminAuthService = adminAuthService;
    }

    private boolean isAdmin(HttpSession session) {
        return adminAuthService.requireActiveAdmin(session) != null;
    }

    private String normalizeCategory(String category, String fallback) {
        if (category == null) return fallback;
        String c = category.trim().toLowerCase();
        if ("school".equals(c) || "pu".equals(c)) return c;
        return fallback;
    }

    private boolean isSchoolPuBus(Integer busId) {
        if (busId == null) return false;
        Bus b = busDao.findById(busId);
        return b != null && RouteAssignmentDao.isSchoolOrPuCategory(b.getCategory());
    }

    private boolean isSchoolPuDriver(Integer driverId) {
        if (driverId == null) return false;
        Driver d = driverDao.findById(driverId);
        return d != null && RouteAssignmentDao.isSchoolOrPuCategory(d.getCategory());
    }

    private boolean isSchoolPuStudent(Integer studentId) {
        if (studentId == null) return false;
        Student s = userDao.findStudentById(studentId);
        return s != null && RouteAssignmentDao.isSchoolOrPuCategory(s.getCategory());
    }

    private boolean isSchoolPuRoute(Integer routeId) {
        if (routeId == null) return false;
        Route r = routeDao.findById(routeId);
        return r != null && RouteAssignmentDao.isSchoolOrPuCategory(r.getCategory());
    }

    private boolean isSchoolPuStop(Integer stopId) {
        if (stopId == null) return false;
        BusStop st = routeDao.findStopById(stopId);
        return st != null && st.getRouteId() != null && isSchoolPuRoute(st.getRouteId());
    }

    @GetMapping("/dashboard")
    public String dashboard(@RequestParam(value = "tab", required = false, defaultValue = "live") String activeTab,
                            @RequestParam(value = "cat", required = false, defaultValue = "all") String activeCategory,
                            HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) {
            User adminUser = userDao.findByUsername("admin");
            if (adminUser != null) {
                session.setAttribute("user_id", adminUser.getId());
                session.setAttribute("username", adminUser.getUsername());
                session.setAttribute("full_name", adminUser.getFullName());
                session.setAttribute("role", "admin");
            } else {
                redirectAttributes.addFlashAttribute("error", "Access denied: Administrator privileges required.");
                return "redirect:/login";
            }
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();

        List<Bus> buses = busDao.findBusesForSchoolAndPu(null);
        List<Driver> drivers = driverDao.findDriversForSchoolAndPu();
        List<Student> students = userDao.findStudentsForSchoolAndPu();
        List<Parent> allParents = parentDao.findAllParents();
        List<Parent> parents = new ArrayList<>();
        for (Parent p : allParents) {
            List<ParentStudentMap> spChildren = new ArrayList<>();
            if (p.getChildren() != null) {
                for (ParentStudentMap m : p.getChildren()) {
                    if (RouteAssignmentDao.isSchoolOrPuCategory(m.getStudentCategory())) {
                        spChildren.add(m);
                    }
                }
            }
            p.setChildren(spChildren);
            parents.add(p);
        }

        List<Route> routes = routeDao.findRoutesForSchoolAndPu();
        List<Trip> activeTrips = tripDao.findActiveTripsForSchoolAndPu();
        List<Trip> tripHistory = tripDao.findTripHistoryForSchoolAndPu(80);
        List<Trip> todaysTrips = tripDao.findTodaysTripsForSchoolAndPu();

        int studentsAssigned = (int) students.stream()
                .filter(s -> s.getAssignedBusId() != null || s.getAssignedRouteId() != null)
                .count();
        int studentsWithoutBus = Math.max(0, students.size() - studentsAssigned);
        int childrenLinked = parentDao.countSchoolPuLinkedChildren();
        int parentsLinkedCount = parentDao.countSchoolPuParentsLinked();
        int childrenUnlinked = Math.max(0, students.size() - childrenLinked);
        int idleBuses = Math.max(0, buses.size() - activeTrips.size());

        Map<String, Object> stats = new HashMap<>();
        stats.put("total_buses", buses.size());
        stats.put("total_drivers", drivers.size());
        stats.put("total_students", students.size());
        stats.put("total_parents", parents.size());
        stats.put("total_routes", routes.size());
        stats.put("active_trips", activeTrips.size());
        stats.put("idle_buses", idleBuses);
        stats.put("students_assigned", studentsAssigned);
        stats.put("students_without_bus", studentsWithoutBus);
        stats.put("parents_linked", parentsLinkedCount);
        stats.put("children_unlinked", childrenUnlinked);

        model.addAttribute("stats", stats);
        model.addAttribute("buses", buses);
        model.addAttribute("drivers", drivers);
        model.addAttribute("students", students);
        model.addAttribute("parents", parents);
        model.addAttribute("routes", routes);
        model.addAttribute("active_trips", activeTrips);
        model.addAttribute("trip_history", tripHistory);
        model.addAttribute("todays_trips", todaysTrips);
        model.addAttribute("assignedStudentCounts", routeAssignmentDao.countAssignedStudentsByRoute());
        model.addAttribute("activeTemporaries", routeAssignmentDao.findActiveTemporaryByRoute());
        model.addAttribute("assignmentHistory", routeAssignmentDao.findSchoolPuAssignmentHistory(40));
        model.addAttribute("activeTab", activeTab);
        model.addAttribute("activeCategory", activeCategory);
        model.addAttribute("portal_title", "School & PU Admin");

        return "school_pu_admin_dashboard";
    }

    // --- BUS FLEET MANAGEMENT ---
    @PostMapping("/bus/add")
    public String addBus(@RequestParam("bus_number") String busNumber,
                         @RequestParam("bus_name") String busName,
                         @RequestParam(value = "capacity", defaultValue = "40") int capacity,
                         @RequestParam(value = "status", defaultValue = "active") String status,
                         @RequestParam(value = "category", defaultValue = "school") String category,
                         HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        String cat = normalizeCategory(category, "school");
        try {
            busDao.createBus(busNumber.trim(), busName.trim(), capacity, status.trim().toLowerCase(), cat);
            redirectAttributes.addFlashAttribute("success", "Bus " + busNumber + " added under " + cat.toUpperCase() + ".");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add bus: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/edit/{id}")
    public String editBus(@PathVariable("id") int id,
                          @RequestParam("bus_number") String busNumber,
                          @RequestParam("bus_name") String busName,
                          @RequestParam(value = "capacity", defaultValue = "40") int capacity,
                          @RequestParam(value = "status", defaultValue = "active") String status,
                          @RequestParam(value = "category", defaultValue = "school") String category,
                          HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuBus(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Bus belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=buses";
        }
        String cat = normalizeCategory(category, "school");
        String st = status != null ? status.trim().toLowerCase() : "active";
        try {
            if (!RouteAssignmentDao.isBusAvailableForAssignment(st) && tripDao.findActiveTripByBus(id) != null) {
                redirectAttributes.addFlashAttribute("error", "Cannot mark bus '" + st + "' while an active trip is running. Use Breakdown Replacement in Assignments or Live Map.");
                return "redirect:/school-pu/admin/dashboard?tab=buses";
            }
            busDao.updateBus(id, busNumber.trim(), busName.trim(), capacity, st, cat);
            redirectAttributes.addFlashAttribute("success", "Bus updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update bus: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/delete/{id}")
    public String deleteBus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuBus(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Bus belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=buses";
        }
        try {
            busDao.deleteBus(id);
            redirectAttributes.addFlashAttribute("success", "Bus removed from fleet.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Cannot delete bus with associated trip history: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=buses";
    }

    // --- DRIVER MANAGEMENT ---
    @PostMapping("/driver/add")
    public String addDriver(@RequestParam(value = "username", required = false) String username,
                            @RequestParam("full_name") String fullName,
                            @RequestParam("email") String email,
                            @RequestParam("phone") String phone,
                            @RequestParam("license_number") String licenseNumber,
                            @RequestParam(value = "experience_years", defaultValue = "0") int experienceYears,
                            @RequestParam(value = "category", defaultValue = "school") String category,
                            @RequestParam(value = "status", defaultValue = "available") String status,
                            @RequestParam(value = "password", defaultValue = "driver123") String password,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        String cat = normalizeCategory(category, "school");
        String st = "on_leave".equalsIgnoreCase(status) ? "on_leave" : "available";
        try {
            String normalizedPhone = DriverDao.normalizeIndianPhoneLast10(phone);
            if (normalizedPhone.length() != 10) {
                normalizedPhone = phone != null ? phone.trim() : "";
            }
            String internalUsername = (username != null && !username.isBlank())
                    ? username.trim()
                    : driverDao.generateUniqueDriverUsername(fullName, normalizedPhone);
            String hash = passwordService.hashPassword(password);
            driverDao.createDriver(internalUsername, email.trim(), hash, fullName.trim(),
                    licenseNumber.trim(), normalizedPhone, experienceYears, st, cat);
            redirectAttributes.addFlashAttribute("success", "Driver added successfully under " + cat.toUpperCase() + ".");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to register driver: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/edit/{id}")
    public String editDriver(@PathVariable("id") int id,
                             @RequestParam("full_name") String fullName,
                             @RequestParam("email") String email,
                             @RequestParam("phone") String phone,
                             @RequestParam("license_number") String licenseNumber,
                             @RequestParam(value = "experience_years", defaultValue = "0") int experienceYears,
                             @RequestParam(value = "category", defaultValue = "school") String category,
                             @RequestParam(value = "status", defaultValue = "available") String status,
                             HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuDriver(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Driver belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=drivers";
        }
        String cat = normalizeCategory(category, "school");
        String st = status != null ? status.trim().toLowerCase() : "available";
        try {
            if (!"on_trip".equals(st) && tripDao.findActiveTripByDriver(id) != null) {
                redirectAttributes.addFlashAttribute("error", "Cannot mark driver '" + st + "' while an active trip is running. Use Breakdown Replacement.");
                return "redirect:/school-pu/admin/dashboard?tab=drivers";
            }
            driverDao.updateDriver(id, fullName.trim(), email.trim(), licenseNumber.trim(), phone.trim(), experienceYears, st, cat);
            redirectAttributes.addFlashAttribute("success", "Driver updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update driver: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/delete/{id}")
    public String deleteDriver(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuDriver(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Driver belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=drivers";
        }
        try {
            if (tripDao.findActiveTripByDriver(id) != null) {
                redirectAttributes.addFlashAttribute("error", "Cannot delete a driver with an active trip.");
                return "redirect:/school-pu/admin/dashboard?tab=drivers";
            }
            driverDao.unassignDriver(id);
            driverDao.deleteDriver(id);
            redirectAttributes.addFlashAttribute("success", "Driver deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Cannot delete driver with trip history: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=drivers";
    }

    // --- STUDENT MANAGEMENT (School & PU) ---
    @PostMapping("/student/add")
    public String addStudent(@RequestParam("username") String username,
                             @RequestParam("full_name") String fullName,
                             @RequestParam("email") String email,
                             @RequestParam("roll_number") String rollNumber,
                             @RequestParam(value = "department", defaultValue = "General") String department,
                             @RequestParam(value = "phone", required = false) String phone,
                             @RequestParam(value = "category", defaultValue = "school") String category,
                             @RequestParam(value = "grade_or_class", required = false) String gradeOrClass,
                             @RequestParam(value = "section", required = false) String section,
                             @RequestParam(value = "assigned_route_id", required = false) Integer routeId,
                             @RequestParam(value = "assigned_bus_id", required = false) Integer busId,
                             @RequestParam(value = "pickup_stop_id", required = false) Integer pickupStopId,
                             @RequestParam(value = "drop_stop_id", required = false) Integer dropStopId,
                             @RequestParam(value = "pickup_time", required = false) String pickupTime,
                             @RequestParam(value = "drop_time", required = false) String dropTime,
                             @RequestParam(value = "password", defaultValue = "student123") String password,
                             HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        String cat = normalizeCategory(category, "school");
        try {
            String hash = passwordService.hashPassword(password);
            userDao.registerSchoolPuStudent(username.trim(), email.trim(), hash, fullName.trim(),
                    rollNumber.trim(), department.trim(), phone, cat, gradeOrClass, section);
            User createdUser = userDao.findByUsername(username.trim());
            Student createdStu = createdUser != null ? userDao.findStudentByUserId(createdUser.getId()) : null;
            if (createdStu != null && (routeId != null || busId != null || pickupStopId != null || dropStopId != null)) {
                Integer resolvedBusId = busId;
                if (routeId != null) {
                    if (!isSchoolPuRoute(routeId)) throw new IllegalArgumentException("Invalid School/PU route.");
                    Route rt = routeDao.findById(routeId);
                    if (resolvedBusId == null && rt != null) resolvedBusId = rt.getAssignedBusId();
                }
                if (resolvedBusId != null && !isSchoolPuBus(resolvedBusId)) {
                    throw new IllegalArgumentException("Invalid School/PU bus.");
                }
                userDao.updateStudentTransitAssignment(createdStu.getId(), resolvedBusId, routeId, pickupStopId, dropStopId,
                        pickupTime != null ? pickupTime.trim() : null, dropTime != null ? dropTime.trim() : null);
            }
            redirectAttributes.addFlashAttribute("success", "Student registered successfully under " + cat.toUpperCase() + ".");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to register student: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=students";
    }

    @PostMapping("/student/edit/{id}")
    public String editStudent(@PathVariable("id") int id,
                              @RequestParam("full_name") String fullName,
                              @RequestParam("email") String email,
                              @RequestParam("roll_number") String rollNumber,
                              @RequestParam(value = "department", defaultValue = "General") String department,
                              @RequestParam(value = "phone", required = false) String phone,
                              @RequestParam(value = "category", defaultValue = "school") String category,
                              @RequestParam(value = "grade_or_class", required = false) String gradeOrClass,
                              @RequestParam(value = "section", required = false) String section,
                              @RequestParam(value = "assigned_route_id", required = false) Integer routeId,
                              @RequestParam(value = "assigned_bus_id", required = false) Integer busId,
                              @RequestParam(value = "pickup_stop_id", required = false) Integer pickupStopId,
                              @RequestParam(value = "drop_stop_id", required = false) Integer dropStopId,
                              @RequestParam(value = "pickup_time", required = false) String pickupTime,
                              @RequestParam(value = "drop_time", required = false) String dropTime,
                              HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuStudent(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Student belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=students";
        }
        String cat = normalizeCategory(category, "school");
        try {
            Integer resolvedBusId = busId;
            if (routeId != null) {
                if (!isSchoolPuRoute(routeId)) throw new IllegalArgumentException("Invalid School/PU route.");
                Route rt = routeDao.findById(routeId);
                if (resolvedBusId == null && rt != null) resolvedBusId = rt.getAssignedBusId();
            }
            if (resolvedBusId != null && !isSchoolPuBus(resolvedBusId)) {
                throw new IllegalArgumentException("Invalid School/PU bus.");
            }
            userDao.updateSchoolPuStudent(id, fullName.trim(), email.trim(), rollNumber.trim(),
                    department.trim(), phone, cat, gradeOrClass, section);
            userDao.updateStudentTransitAssignment(id, resolvedBusId, routeId, pickupStopId, dropStopId,
                    pickupTime != null ? pickupTime.trim() : null, dropTime != null ? dropTime.trim() : null);
            redirectAttributes.addFlashAttribute("success", "Student details and transit assignment updated.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update student: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=students";
    }

    @PostMapping("/student/delete/{id}")
    public String deleteStudent(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuStudent(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Student belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=students";
        }
        try {
            userDao.deleteStudent(id);
            redirectAttributes.addFlashAttribute("success", "Student record removed.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete student: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=students";
    }

    // --- PARENT MANAGEMENT & CHILD LINKING ---
    @PostMapping("/parent/add")
    public String addParent(@RequestParam("username") String username,
                            @RequestParam("full_name") String fullName,
                            @RequestParam("email") String email,
                            @RequestParam("phone") String phone,
                            @RequestParam(value = "address", required = false) String address,
                            @RequestParam(value = "password", defaultValue = "parent123") String password,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String hash = passwordService.hashPassword(password);
            parentDao.createParent(username.trim(), email.trim(), hash, fullName.trim(), phone.trim(), address != null ? address.trim() : "");
            redirectAttributes.addFlashAttribute("success", "Parent account created successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to create parent: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    @PostMapping("/parent/edit/{id}")
    public String editParent(@PathVariable("id") int id,
                             @RequestParam("full_name") String fullName,
                             @RequestParam("email") String email,
                             @RequestParam("phone") String phone,
                             @RequestParam(value = "address", required = false) String address,
                             HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            parentDao.updateParent(id, fullName.trim(), email.trim(), phone.trim(), address != null ? address.trim() : "");
            redirectAttributes.addFlashAttribute("success", "Parent details updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update parent: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    @PostMapping("/parent/delete/{id}")
    public String deleteParent(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            parentDao.deleteParent(id);
            redirectAttributes.addFlashAttribute("success", "Parent account deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete parent: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    @PostMapping("/parent/link-child")
    public String linkChild(@RequestParam("parent_id") int parentId,
                            @RequestParam("student_id") int studentId,
                            @RequestParam(value = "relationship", defaultValue = "Parent") String relationship,
                            @RequestParam(value = "assigned_bus_id", required = false) Integer busId,
                            @RequestParam(value = "assigned_route_id", required = false) Integer routeId,
                            @RequestParam(value = "pickup_stop_id", required = false) Integer pickupStopId,
                            @RequestParam(value = "drop_stop_id", required = false) Integer dropStopId,
                            @RequestParam(value = "pickup_time", defaultValue = "07:45 AM") String pickupTime,
                            @RequestParam(value = "drop_time", defaultValue = "04:15 PM") String dropTime,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuStudent(studentId)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Cannot link non-School/PU student.");
            return "redirect:/school-pu/admin/dashboard?tab=parents";
        }
        try {
            Student st = userDao.findStudentById(studentId);
            Integer resolvedRouteId = routeId != null ? routeId : (st != null ? st.getAssignedRouteId() : null);
            Integer resolvedBusId = busId != null ? busId : (st != null ? st.getAssignedBusId() : null);
            if (resolvedRouteId != null) {
                if (!isSchoolPuRoute(resolvedRouteId)) throw new IllegalArgumentException("Invalid route category.");
                Route rt = routeDao.findById(resolvedRouteId);
                if (resolvedBusId == null && rt != null) resolvedBusId = rt.getAssignedBusId();
            }
            if (resolvedBusId != null && !isSchoolPuBus(resolvedBusId)) {
                throw new IllegalArgumentException("Invalid bus category.");
            }
            parentDao.linkChildToParent(parentId, studentId, relationship, resolvedBusId, resolvedRouteId,
                    pickupStopId, dropStopId, pickupTime, dropTime);
            redirectAttributes.addFlashAttribute("success", "Child linked to parent account successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to link child: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    @PostMapping("/parent/link-edit/{mapId}")
    public String editChildLink(@PathVariable("mapId") int mapId,
                                @RequestParam(value = "relationship", defaultValue = "Parent") String relationship,
                                @RequestParam(value = "assigned_bus_id", required = false) Integer busId,
                                @RequestParam(value = "assigned_route_id", required = false) Integer routeId,
                                @RequestParam(value = "pickup_stop_id", required = false) Integer pickupStopId,
                                @RequestParam(value = "drop_stop_id", required = false) Integer dropStopId,
                                @RequestParam(value = "pickup_time", required = false) String pickupTime,
                                @RequestParam(value = "drop_time", required = false) String dropTime,
                                HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        ParentStudentMap existing = parentDao.findMapById(mapId);
        if (existing == null || !RouteAssignmentDao.isSchoolOrPuCategory(existing.getStudentCategory())) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Invalid child link.");
            return "redirect:/school-pu/admin/dashboard?tab=parents";
        }
        try {
            Integer resolvedBusId = busId;
            if (routeId != null) {
                if (!isSchoolPuRoute(routeId)) throw new IllegalArgumentException("Invalid School/PU route.");
                Route rt = routeDao.findById(routeId);
                if (resolvedBusId == null && rt != null) resolvedBusId = rt.getAssignedBusId();
            }
            if (resolvedBusId != null && !isSchoolPuBus(resolvedBusId)) {
                throw new IllegalArgumentException("Invalid School/PU bus.");
            }
            parentDao.updateParentStudentMap(mapId, relationship, resolvedBusId, routeId, pickupStopId, dropStopId, pickupTime, dropTime);
            if (existing.getStudentId() != null) {
                userDao.updateStudentTransitAssignment(existing.getStudentId(), resolvedBusId, routeId, pickupStopId, dropStopId, pickupTime, dropTime);
            }
            redirectAttributes.addFlashAttribute("success", "Child link & schedule updated.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update link: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    @PostMapping("/parent/unlink-child/{mapId}")
    public String unlinkChild(@PathVariable("mapId") int mapId, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        ParentStudentMap existing = parentDao.findMapById(mapId);
        if (existing == null || !RouteAssignmentDao.isSchoolOrPuCategory(existing.getStudentCategory())) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Invalid child link.");
            return "redirect:/school-pu/admin/dashboard?tab=parents";
        }
        try {
            parentDao.deleteParentStudentMap(mapId);
            redirectAttributes.addFlashAttribute("success", "Child unlinked from parent account.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to unlink: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    // --- ROUTE & STOPS MANAGEMENT ---
    @PostMapping("/route/add")
    public String addRoute(@RequestParam("route_name") String routeName,
                           @RequestParam("source") String source,
                           @RequestParam("destination") String destination,
                           @RequestParam(value = "start_latitude", required = false) BigDecimal startLat,
                           @RequestParam(value = "start_longitude", required = false) BigDecimal startLon,
                           @RequestParam(value = "destination_latitude", required = false) BigDecimal destLat,
                           @RequestParam(value = "destination_longitude", required = false) BigDecimal destLon,
                           @RequestParam(value = "departure_time", defaultValue = "07:45 AM") String departureTime,
                           @RequestParam(value = "estimated_arrival_time", defaultValue = "08:45 AM") String estimatedArrivalTime,
                           @RequestParam(value = "description", required = false) String description,
                           @RequestParam(value = "total_distance_km", defaultValue = "10.0") BigDecimal distanceKm,
                           @RequestParam(value = "category", defaultValue = "school") String category,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        String cat = normalizeCategory(category, "school");
        try {
            routeDao.createRoute(routeName.trim(), source.trim(), destination.trim(),
                    departureTime, estimatedArrivalTime, "active", null, null, description, distanceKm, cat);
            Route created = routeDao.findRouteByEndpoints(source.trim(), destination.trim());
            if (created != null) {
                routeDao.updateRouteEndpointsCoordinates(created.getId(), startLat, startLon, destLat, destLon);
            }
            redirectAttributes.addFlashAttribute("success", "Route created under " + cat.toUpperCase() + ".");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to create route: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/edit/{id}")
    public String editRoute(@PathVariable("id") int id,
                            @RequestParam("route_name") String routeName,
                            @RequestParam("source") String source,
                            @RequestParam("destination") String destination,
                            @RequestParam(value = "start_latitude", required = false) BigDecimal startLat,
                            @RequestParam(value = "start_longitude", required = false) BigDecimal startLon,
                            @RequestParam(value = "destination_latitude", required = false) BigDecimal destLat,
                            @RequestParam(value = "destination_longitude", required = false) BigDecimal destLon,
                            @RequestParam(value = "departure_time", required = false) String departureTime,
                            @RequestParam(value = "estimated_arrival_time", required = false) String estimatedArrivalTime,
                            @RequestParam(value = "description", required = false) String description,
                            @RequestParam(value = "total_distance_km", defaultValue = "10.0") BigDecimal distanceKm,
                            @RequestParam(value = "category", defaultValue = "school") String category,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuRoute(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Route belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=routes";
        }
        String cat = normalizeCategory(category, "school");
        try {
            Route existing = routeDao.findById(id);
            String dep = (departureTime != null && !departureTime.isBlank()) ? departureTime.trim() : (existing != null ? existing.getDepartureTime() : "07:45 AM");
            String arr = (estimatedArrivalTime != null && !estimatedArrivalTime.isBlank()) ? estimatedArrivalTime.trim() : (existing != null ? existing.getEstimatedArrivalTime() : "08:45 AM");
            routeDao.updateRoute(id, routeName.trim(), source.trim(), destination.trim(),
                    dep, arr, existing != null ? existing.getStatus() : "active",
                    existing != null ? existing.getAssignedBusId() : null,
                    existing != null ? existing.getAssignedDriverId() : null,
                    description, distanceKm, cat);
            if (startLat != null || destLat != null) {
                routeDao.updateRouteEndpointsCoordinates(id, startLat, startLon, destLat, destLon);
            }
            redirectAttributes.addFlashAttribute("success", "Route updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update route: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/delete/{id}")
    public String deleteRoute(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuRoute(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Route belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=routes";
        }
        try {
            boolean hasActive = tripDao.findActiveTripsForSchoolAndPu().stream().anyMatch(t -> Integer.valueOf(id).equals(t.getRouteId()));
            if (hasActive) {
                redirectAttributes.addFlashAttribute("error", "Cannot delete a route with an active trip.");
                return "redirect:/school-pu/admin/dashboard?tab=routes";
            }
            routeDao.deleteRoute(id);
            redirectAttributes.addFlashAttribute("success", "Route deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Cannot delete route: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/add")
    public String addStop(@RequestParam("route_id") int routeId,
                          @RequestParam("stop_name") String stopName,
                          @RequestParam("latitude") BigDecimal latitude,
                          @RequestParam("longitude") BigDecimal longitude,
                          @RequestParam(value = "stop_order", required = false) Integer stopOrder,
                          @RequestParam(value = "scheduled_time", required = false) String scheduledTime,
                          HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuRoute(routeId)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Route belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=routes";
        }
        try {
            routeDao.createStop(routeId, stopName.trim(), latitude, longitude, stopOrder);
            if (scheduledTime != null && !scheduledTime.isBlank()) {
                List<BusStop> stops = routeDao.findStopsByRouteId(routeId);
                for (BusStop st : stops) {
                    if (st.getStopName().equalsIgnoreCase(stopName.trim())) {
                        routeDao.updateStopScheduledTime(st.getId(), scheduledTime.trim());
                        break;
                    }
                }
            }
            redirectAttributes.addFlashAttribute("success", "Stop added to route successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add stop: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/edit/{id}")
    public String editStop(@PathVariable("id") int id,
                           @RequestParam("stop_name") String stopName,
                           @RequestParam("latitude") BigDecimal latitude,
                           @RequestParam("longitude") BigDecimal longitude,
                           @RequestParam(value = "stop_order", defaultValue = "1") int stopOrder,
                           @RequestParam(value = "scheduled_time", required = false) String scheduledTime,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuStop(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Stop belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=routes";
        }
        try {
            routeDao.updateStop(id, stopName.trim(), latitude, longitude, stopOrder, scheduledTime);
            redirectAttributes.addFlashAttribute("success", "Stop updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update stop: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/delete/{id}")
    public String deleteStop(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuStop(id)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Stop belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=routes";
        }
        try {
            routeDao.deleteStop(id);
            redirectAttributes.addFlashAttribute("success", "Stop removed from route.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to remove stop: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    // --- ASSIGNMENTS, REPLACEMENTS & MID-TRIP BREAKDOWN ---
    @PostMapping("/assignment/apply")
    public String applyAssignment(@RequestParam("route_id") int routeId,
                                  @RequestParam(value = "bus_id", required = false) Integer busId,
                                  @RequestParam(value = "driver_id", required = false) Integer driverId,
                                  @RequestParam(value = "action_type", defaultValue = "ASSIGN") String actionType,
                                  @RequestParam(value = "assignment_mode", defaultValue = "permanent") String assignmentMode,
                                  @RequestParam(value = "reason", required = false) String reason,
                                  @RequestParam(value = "notes", required = false) String notes,
                                  @RequestParam(value = "effective_from", required = false) String effectiveFromStr,
                                  @RequestParam(value = "effective_to", required = false) String effectiveToStr,
                                  @RequestParam(value = "breakdown_mid_trip", defaultValue = "false") boolean breakdownMidTrip,
                                  @RequestParam(value = "old_bus_status_after", required = false) String oldBusStatusAfter,
                                  @RequestParam(value = "old_driver_status_after", required = false) String oldDriverStatusAfter,
                                  HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuRoute(routeId)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Route belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=assignments";
        }
        try {
            LocalDate effFrom = (effectiveFromStr != null && !effectiveFromStr.isBlank()) ? LocalDate.parse(effectiveFromStr.trim()) : null;
            LocalDate effTo = (effectiveToStr != null && !effectiveToStr.isBlank()) ? LocalDate.parse(effectiveToStr.trim()) : null;
            Integer adminUserId = (Integer) session.getAttribute("user_id");
            String adminName = session.getAttribute("full_name") != null
                    ? session.getAttribute("full_name").toString()
                    : (session.getAttribute("username") != null ? session.getAttribute("username").toString() : "Admin");

            RouteAssignmentDao.AssignmentResult result = routeAssignmentDao.applyRouteAssignment(
                    routeId, busId, driverId, actionType, assignmentMode, reason, notes,
                    effFrom, effTo, breakdownMidTrip, oldBusStatusAfter, oldDriverStatusAfter,
                    adminUserId, adminName
            );
            redirectAttributes.addFlashAttribute("success", result.message);
            if (result.capacityWarning != null) {
                redirectAttributes.addFlashAttribute("warning", result.capacityWarning);
            }
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=assignments";
    }

    @PostMapping("/assignment/revert/{routeId}")
    public String revertTemporaryAssignment(@PathVariable("routeId") int routeId,
                                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        if (!isSchoolPuRoute(routeId)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Route belongs outside School & PU scope.");
            return "redirect:/school-pu/admin/dashboard?tab=assignments";
        }
        try {
            Integer adminUserId = (Integer) session.getAttribute("user_id");
            String adminName = session.getAttribute("full_name") != null
                    ? session.getAttribute("full_name").toString()
                    : "Admin";
            routeAssignmentDao.revertTemporaryNow(routeId, adminUserId, adminName);
            redirectAttributes.addFlashAttribute("success", "Restored original route assignment.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=assignments";
    }

    private LocalDateTime parseScheduledTimeToday(String rawTime) {
        if (rawTime == null || rawTime.isBlank()) return null;
        String clean = rawTime.trim().toUpperCase(Locale.ENGLISH);
        String[] patterns = {"h:mm a", "hh:mm a", "H:mm", "HH:mm"};
        for (String p : patterns) {
            try {
                DateTimeFormatter fmt = new DateTimeFormatterBuilder()
                        .parseCaseInsensitive()
                        .appendPattern(p)
                        .toFormatter(Locale.ENGLISH);
                LocalTime lt = LocalTime.parse(clean, fmt);
                return LocalDate.now().atTime(lt);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private String formatAgeLabel(Long ageSeconds) {
        if (ageSeconds == null || ageSeconds < 0) return "--";
        if (ageSeconds < 60) return ageSeconds + " sec ago";
        long mins = ageSeconds / 60;
        if (mins < 60) return mins + " min ago";
        long hrs = mins / 60;
        return hrs + "h ago";
    }

    @GetMapping("/api/live-overview")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> liveOverview(
            @RequestParam(value = "cat", required = false, defaultValue = "all") String cat,
            HttpSession session) {
        if (!isAdmin(session)) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Unauthorized"));
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();

        String filterCat = (cat == null) ? "all" : cat.trim().toLowerCase();
        if (!"school".equals(filterCat) && !"pu".equals(filterCat)) {
            filterCat = "all";
        }

        List<Bus> allSpBuses = busDao.findBusesForSchoolAndPu(null);
        List<Route> allSpRoutes = routeDao.findRoutesForSchoolAndPu();
        List<Student> allSpStudents = userDao.findStudentsForSchoolAndPu();
        List<Parent> allParents = parentDao.findAllParents();
        List<Trip> activeTrips = tripDao.findActiveTripsForSchoolAndPu();
        List<Trip> todaysTrips = tripDao.findTodaysTripsForSchoolAndPu();
        Map<Integer, Integer> studentCountByRoute = routeAssignmentDao.countAssignedStudentsByRoute();

        final String selectedCat = filterCat;
        java.util.function.Predicate<String> matchesCat = c ->
                "all".equals(selectedCat) || (c != null && c.trim().equalsIgnoreCase(selectedCat));

        List<Bus> filteredBuses = allSpBuses.stream().filter(b -> matchesCat.test(b.getCategory())).toList();
        List<Route> filteredRoutes = allSpRoutes.stream().filter(r -> matchesCat.test(r.getCategory())).toList();
        List<Student> filteredStudents = allSpStudents.stream().filter(s -> matchesCat.test(s.getCategory())).toList();

        Map<Integer, Route> routeById = new HashMap<>();
        for (Route r : allSpRoutes) routeById.put(r.getId(), r);

        Map<Integer, Bus> busById = new HashMap<>();
        for (Bus b : allSpBuses) busById.put(b.getId(), b);

        Map<Integer, Trip> activeTripByBusId = new HashMap<>();
        Map<Integer, Trip> activeTripByRouteId = new HashMap<>();
        for (Trip t : activeTrips) {
            activeTripByBusId.put(t.getBusId(), t);
            activeTripByRouteId.put(t.getRouteId(), t);
        }

        int studentsAssigned = (int) filteredStudents.stream()
                .filter(s -> s.getAssignedBusId() != null || s.getAssignedRouteId() != null)
                .count();
        int studentsWithoutBus = Math.max(0, filteredStudents.size() - studentsAssigned);

        Set<Integer> linkedStudentIds = new HashSet<>();
        int parentsLinked = 0;
        for (Parent p : allParents) {
            boolean hasMatch = false;
            if (p.getChildren() != null) {
                for (ParentStudentMap m : p.getChildren()) {
                    if (RouteAssignmentDao.isSchoolOrPuCategory(m.getStudentCategory()) && matchesCat.test(m.getStudentCategory())) {
                        hasMatch = true;
                        if (m.getStudentId() != null) linkedStudentIds.add(m.getStudentId());
                    }
                }
            }
            if (hasMatch) parentsLinked++;
        }
        int childrenUnlinked = 0;
        for (Student s : filteredStudents) {
            if (!linkedStudentIds.contains(s.getId())) childrenUnlinked++;
        }

        List<Map<String, Object>> routePayloads = new ArrayList<>();
        for (Route r : filteredRoutes) {
            Map<String, Object> rp = new LinkedHashMap<>();
            rp.put("id", r.getId());
            rp.put("routeName", r.getRouteName());
            rp.put("category", r.getCategory());
            rp.put("source", r.getSource());
            rp.put("destination", r.getDestination());
            rp.put("assignedBusId", r.getAssignedBusId());
            rp.put("assignedDriverId", r.getAssignedDriverId());
            List<Map<String, Object>> stopsOut = new ArrayList<>();
            if (r.getStops() != null) {
                for (BusStop st : r.getStops()) {
                    if (st.getLatitude() == null || st.getLongitude() == null) continue;
                    Map<String, Object> sp = new LinkedHashMap<>();
                    sp.put("id", st.getId());
                    sp.put("stopName", st.getStopName());
                    sp.put("latitude", st.getLatitude().doubleValue());
                    sp.put("longitude", st.getLongitude().doubleValue());
                    sp.put("stopOrder", st.getStopOrder());
                    sp.put("scheduledTime", st.getScheduledTime());
                    stopsOut.add(sp);
                }
            }
            rp.put("stops", stopsOut);
            routePayloads.add(rp);
        }

        List<Map<String, Object>> busPayloads = new ArrayList<>();
        List<Map<String, Object>> alerts = new ArrayList<>();
        int activeTripCount = 0;
        int delayedCount = 0;
        int gpsLostCount = 0;

        long nowMs = System.currentTimeMillis();

        for (Bus b : filteredBuses) {
            Trip activeTrip = activeTripByBusId.get(b.getId());
            Integer routeId = activeTrip != null ? activeTrip.getRouteId() : b.getAssignedRouteId();
            Route route = routeId != null ? routeById.get(routeId) : null;

            String driverName = activeTrip != null ? activeTrip.getDriverName()
                    : (route != null ? route.getAssignedDriverName() : null);
            String driverPhone = activeTrip != null ? activeTrip.getDriverPhone()
                    : (route != null ? route.getAssignedDriverPhone() : null);
            Integer assignedStudents = routeId != null ? studentCountByRoute.getOrDefault(routeId, 0) : 0;

            boolean isOnTrip = activeTrip != null;
            if (isOnTrip) activeTripCount++;

            Double lat = null;
            Double lon = null;
            Double speed = null;
            Double heading = null;
            Long ageSeconds = null;
            boolean gpsLost = false;
            boolean delayed = false;
            Long delayMinutes = null;
            String nextStopName = "--";
            String etaText = "--";

            if (isOnTrip) {
                BusLocation loc = locationDao.findLatestLocationByTripId(activeTrip.getId(), b.getId());
                if (loc != null) {
                    if (loc.getLatitude() != null) lat = loc.getLatitude().doubleValue();
                    if (loc.getLongitude() != null) lon = loc.getLongitude().doubleValue();
                    if (loc.getSpeed() != null) speed = loc.getSpeed().doubleValue();
                    if (loc.getHeading() != null) heading = loc.getHeading().doubleValue();
                    if (loc.getFixTimestampMs() != null) {
                        ageSeconds = Math.max(0L, (nowMs - loc.getFixTimestampMs()) / 1000L);
                    } else if (loc.getTimestamp() != null) {
                        long tsMs = loc.getTimestamp().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                        ageSeconds = Math.max(0L, (nowMs - tsMs) / 1000L);
                    }
                } else if (activeTrip.getStartTime() != null) {
                    long startMs = activeTrip.getStartTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    ageSeconds = Math.max(0L, (nowMs - startMs) / 1000L);
                }

                gpsLost = (lat == null || lon == null || ageSeconds == null || ageSeconds >= 60L);
                if (gpsLost) {
                    gpsLostCount++;
                    String noGpsDuration = (ageSeconds != null && ageSeconds >= 60L)
                            ? (ageSeconds >= 120L ? (ageSeconds / 60L) + " min" : ageSeconds + " sec")
                            : "since trip start";
                    alerts.add(Map.of(
                            "severity", "danger",
                            "busId", b.getId(),
                            "busNumber", b.getBusNumber(),
                            "message", b.getBusNumber() + ": no GPS for " + noGpsDuration
                    ));
                }

                // Resolve Next Stop + real ETA + honest delay check (ONLY when stop schedule exists!)
                BusStop nextStop = null;
                if (route != null && route.getStops() != null && !route.getStops().isEmpty()) {
                    if (activeTrip.getNextRequiredStopId() != null) {
                        for (BusStop st : route.getStops()) {
                            if (activeTrip.getNextRequiredStopId().equals(st.getId())) {
                                nextStop = st;
                                break;
                            }
                        }
                    }
                    if (nextStop == null) {
                        nextStop = route.getStops().get(0);
                    }
                }

                if (nextStop != null) {
                    nextStopName = nextStop.getStopName();
                    Integer etaMins = null;
                    if (!gpsLost && lat != null && lon != null && nextStop.getLatitude() != null && nextStop.getLongitude() != null) {
                        double distKm = haversineService.calculateDistance(
                                lat, lon, nextStop.getLatitude().doubleValue(), nextStop.getLongitude().doubleValue());
                        double effSpeed = (speed != null && speed >= 5.0) ? speed : 22.0;
                        etaMins = (int) Math.max(1L, Math.round(((distKm * 1.2) / effSpeed) * 60.0));
                        etaText = etaMins + " min";
                    }

                    // Strict: Only mark delayed when real schedule data exists (>5 min behind scheduledTime)
                    LocalDateTime sched = parseScheduledTimeToday(nextStop.getScheduledTime());
                    if (sched != null) {
                        LocalDateTime projected = (etaMins != null)
                                ? LocalDateTime.now().plusMinutes(etaMins)
                                : LocalDateTime.now();
                        long diffMins = Duration.between(sched, projected).toMinutes();
                        if (diffMins > 5L) {
                            delayed = true;
                            delayMinutes = diffMins;
                            delayedCount++;
                            alerts.add(Map.of(
                                    "severity", "warning",
                                    "busId", b.getId(),
                                    "busNumber", b.getBusNumber(),
                                    "message", b.getBusNumber() + ": running " + diffMins + " min late"
                            ));
                        }
                    }
                }
            } else if ("in_repair".equalsIgnoreCase(b.getStatus()) || "maintenance".equalsIgnoreCase(b.getStatus())) {
                if (route != null) {
                    alerts.add(Map.of(
                            "severity", "warning",
                            "busId", b.getId(),
                            "busNumber", b.getBusNumber(),
                            "message", b.getBusNumber() + ": In repair on " + route.getRouteName()
                    ));
                }
            }

            String stateTag;
            if (isOnTrip) {
                if (gpsLost) stateTag = "gps_lost";
                else if (delayed) stateTag = "delayed";
                else stateTag = "on_route";
            } else {
                String bs = b.getStatus() != null ? b.getStatus().toLowerCase() : "active";
                if ("in_repair".equals(bs) || "maintenance".equals(bs)) stateTag = "in_repair";
                else if ("out_of_service".equals(bs) || "inactive".equals(bs)) stateTag = "out_of_service";
                else stateTag = "idle";
            }

            Map<String, Object> bp = new LinkedHashMap<>();
            bp.put("busId", b.getId());
            bp.put("busNumber", b.getBusNumber());
            bp.put("busName", b.getBusName());
            bp.put("category", b.getCategory());
            bp.put("routeId", routeId);
            bp.put("routeName", route != null ? route.getRouteName() : (b.getAssignedRouteName() != null ? b.getAssignedRouteName() : "--"));
            bp.put("driverName", driverName != null ? driverName : "--");
            bp.put("driverPhone", driverPhone != null ? driverPhone : "--");
            bp.put("tripId", activeTrip != null ? activeTrip.getId() : null);
            bp.put("onTrip", isOnTrip);
            bp.put("stateTag", stateTag);
            bp.put("lat", lat);
            bp.put("lon", lon);
            bp.put("speedKmh", speed != null ? Math.round(speed * 10.0) / 10.0 : null);
            bp.put("heading", heading != null ? heading : 0.0);
            bp.put("updatedSec", ageSeconds);
            bp.put("updatedLabel", isOnTrip ? formatAgeLabel(ageSeconds) : "--");
            bp.put("nextStopName", nextStopName);
            bp.put("etaText", etaText);
            bp.put("studentsAssigned", assignedStudents);
            bp.put("capacity", b.getCapacity());
            bp.put("delayed", delayed);
            bp.put("delayMinutes", delayMinutes);
            bp.put("gpsLost", gpsLost);
            busPayloads.add(bp);
        }

        // Build Today's Trips list (active + completed today + scheduled routes not started yet)
        List<Map<String, Object>> todayRows = new ArrayList<>();
        Set<Integer> coveredRouteIds = new HashSet<>();
        Map<Integer, Map<String, Object>> busPayloadById = new HashMap<>();
        for (Map<String, Object> bp : busPayloads) {
            busPayloadById.put((Integer) bp.get("busId"), bp);
        }

        for (Trip t : todaysTrips) {
            Route r = routeById.get(t.getRouteId());
            Bus b = busById.get(t.getBusId());
            String rCat = (r != null) ? r.getCategory() : (b != null ? b.getCategory() : "school");
            if (!matchesCat.test(rCat)) continue;

            coveredRouteIds.add(t.getRouteId());
            String statusLabel = "Completed";
            String statusTone = "grey";
            if ("active".equalsIgnoreCase(t.getStatus())) {
                Map<String, Object> bp = busPayloadById.get(t.getBusId());
                if (bp != null && Boolean.TRUE.equals(bp.get("gpsLost"))) {
                    statusLabel = "GPS lost";
                    statusTone = "red";
                } else if (bp != null && Boolean.TRUE.equals(bp.get("delayed"))) {
                    statusLabel = "Delayed";
                    statusTone = "amber";
                } else {
                    statusLabel = "On route";
                    statusTone = "green";
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("busId", t.getBusId());
            row.put("routeId", t.getRouteId());
            row.put("busNumber", t.getBusNumber());
            row.put("routeName", t.getRouteName());
            row.put("driverName", t.getDriverName());
            row.put("category", rCat);
            row.put("statusLabel", statusLabel);
            row.put("statusTone", statusTone);
            todayRows.add(row);
        }

        for (Route r : filteredRoutes) {
            if (coveredRouteIds.contains(r.getId())) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("busId", r.getAssignedBusId());
            row.put("routeId", r.getId());
            row.put("busNumber", r.getAssignedBusNumber() != null ? r.getAssignedBusNumber() : "--");
            row.put("routeName", r.getRouteName());
            row.put("driverName", r.getAssignedDriverName() != null ? r.getAssignedDriverName() : "--");
            row.put("category", r.getCategory());
            if (r.getAssignedBusId() == null) {
                row.put("statusLabel", "Unassigned");
                row.put("statusTone", "grey");
            } else {
                row.put("statusLabel", "Not started");
                row.put("statusTone", "grey");
            }
            todayRows.add(row);
        }

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("activeTrips", activeTripCount);
        kpis.put("totalBuses", filteredBuses.size());
        kpis.put("idleBuses", Math.max(0, filteredBuses.size() - activeTripCount));
        kpis.put("studentsAssigned", studentsAssigned);
        kpis.put("studentsWithoutBus", studentsWithoutBus);
        kpis.put("parentsLinked", parentsLinked);
        kpis.put("childrenUnlinked", childrenUnlinked);
        kpis.put("needsAttention", delayedCount + gpsLostCount);
        kpis.put("delayedCount", delayedCount);
        kpis.put("gpsLostCount", gpsLostCount);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("success", true);
        resp.put("category", filterCat);
        resp.put("kpis", kpis);
        resp.put("routes", routePayloads);
        resp.put("buses", busPayloads);
        resp.put("alerts", alerts);
        resp.put("todaysTrips", todayRows);
        resp.put("serverTimeMs", nowMs);
        return ResponseEntity.ok(resp);
    }
}
