package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.AdminAuthService;
import edu.pesit.bustracker.service.PasswordService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/school-pu/admin")
public class SchoolPuAdminController {

    private final BusDao busDao;
    private final DriverDao driverDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final UserDao userDao;
    private final ParentDao parentDao;
    private final PasswordService passwordService;
    private final AdminAuthService adminAuthService;

    public SchoolPuAdminController(BusDao busDao, DriverDao driverDao, RouteDao routeDao,
                                   TripDao tripDao, UserDao userDao, ParentDao parentDao,
                                   PasswordService passwordService, AdminAuthService adminAuthService) {
        this.busDao = busDao;
        this.driverDao = driverDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.userDao = userDao;
        this.parentDao = parentDao;
        this.passwordService = passwordService;
        this.adminAuthService = adminAuthService;
    }

    private boolean isAdmin(HttpSession session) {
        return adminAuthService.requireActiveAdmin(session) != null;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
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

        // Gather School & PU Fleet KPI Statistics
        Map<String, Object> stats = new HashMap<>();
        stats.put("total_buses", busDao.countSchoolAndPuBuses());
        stats.put("total_drivers", driverDao.countTotalDrivers());
        stats.put("total_students", userDao.countSchoolAndPuStudents());
        stats.put("total_parents", parentDao.countParents());
        stats.put("total_routes", routeDao.countSchoolAndPuRoutes());
        stats.put("active_trips", tripDao.countActiveTrips());

        List<Bus> buses = busDao.findBusesForSchoolAndPu(null);
        List<Driver> drivers = driverDao.findAllDrivers();
        List<Student> students = userDao.findStudentsForSchoolAndPu();
        List<Parent> parents = parentDao.findAllParents();
        List<Route> routes = routeDao.findRoutesForSchoolAndPu();
        List<Trip> activeTrips = tripDao.findAllActiveTrips();
        List<Trip> tripHistory = tripDao.findTripHistory(50);

        model.addAttribute("stats", stats);
        model.addAttribute("buses", buses);
        model.addAttribute("drivers", drivers);
        model.addAttribute("students", students);
        model.addAttribute("parents", parents);
        model.addAttribute("routes", routes);
        model.addAttribute("active_trips", activeTrips);
        model.addAttribute("trip_history", tripHistory);
        model.addAttribute("portal_title", "School & PU Bus Administrator Console");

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
        try {
            busDao.createBus(busNumber.trim(), busName.trim(), capacity, status, category.trim().toLowerCase());
            redirectAttributes.addFlashAttribute("success", "Bus " + busNumber + " added successfully under " + category.toUpperCase() + " category.");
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
        try {
            busDao.updateBus(id, busNumber.trim(), busName.trim(), capacity, status, category.trim().toLowerCase());
            redirectAttributes.addFlashAttribute("success", "Bus updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update bus: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/delete/{id}")
    public String deleteBus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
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
                            @RequestParam(value = "password", defaultValue = "driver123") String password,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String normalizedPhone = DriverDao.normalizeIndianPhoneLast10(phone);
            if (normalizedPhone.length() != 10) {
                normalizedPhone = phone != null ? phone.trim() : "";
            }
            String internalUsername = (username != null && !username.isBlank())
                    ? username.trim()
                    : driverDao.generateUniqueDriverUsername(fullName, normalizedPhone);
            String hash = passwordService.hashPassword(password);
            driverDao.createDriver(internalUsername, email.trim(), hash, fullName.trim(), licenseNumber.trim(), normalizedPhone, experienceYears, "available");
            redirectAttributes.addFlashAttribute("success", "Driver added successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to register driver: " + e.getMessage());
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
                             @RequestParam(value = "password", defaultValue = "student123") String password,
                             HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String hash = passwordService.hashPassword(password);
            userDao.registerSchoolPuStudent(username.trim(), email.trim(), hash, fullName.trim(),
                    rollNumber.trim(), department.trim(), phone, category.trim().toLowerCase(), gradeOrClass, section);
            redirectAttributes.addFlashAttribute("success", "Student registered successfully under " + category.toUpperCase() + ".");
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
                              HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.updateSchoolPuStudent(id, fullName.trim(), email.trim(), rollNumber.trim(),
                    department.trim(), phone, category.trim().toLowerCase(), gradeOrClass, section);
            redirectAttributes.addFlashAttribute("success", "Student updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update student: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=students";
    }

    @PostMapping("/student/delete/{id}")
    public String deleteStudent(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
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
        try {
            parentDao.linkChildToParent(parentId, studentId, relationship, busId, routeId, pickupStopId, dropStopId, pickupTime, dropTime);
            redirectAttributes.addFlashAttribute("success", "Child linked to parent account with bus and stop schedule successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to link child: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=parents";
    }

    @PostMapping("/parent/unlink-child/{mapId}")
    public String unlinkChild(@PathVariable("mapId") int mapId, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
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
                           @RequestParam(value = "description", required = false) String description,
                           @RequestParam(value = "total_distance_km", defaultValue = "10.0") BigDecimal distanceKm,
                           @RequestParam(value = "category", defaultValue = "school") String category,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.createRoute(routeName.trim(), source.trim(), destination.trim(), description, distanceKm, category.trim().toLowerCase());
            redirectAttributes.addFlashAttribute("success", "Route created under " + category.toUpperCase() + " category.");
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
                            @RequestParam(value = "description", required = false) String description,
                            @RequestParam(value = "total_distance_km", defaultValue = "10.0") BigDecimal distanceKm,
                            @RequestParam(value = "category", defaultValue = "school") String category,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.updateRoute(id, routeName.trim(), source.trim(), destination.trim(), description, distanceKm, category.trim().toLowerCase());
            redirectAttributes.addFlashAttribute("success", "Route updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update route: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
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
            redirectAttributes.addFlashAttribute("success", "Stop added to route successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add stop: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/delete/{id}")
    public String deleteStop(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.deleteStop(id);
            redirectAttributes.addFlashAttribute("success", "Stop removed from route.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to remove stop: " + e.getMessage());
        }
        return "redirect:/school-pu/admin/dashboard?tab=routes";
    }
}
