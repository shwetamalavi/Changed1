package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/school-pu/driver")
public class SchoolPuDriverController {

    private final DriverDao driverDao;
    private final UserDao userDao;
    private final BusDao busDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final RouteAssignmentDao routeAssignmentDao;

    public SchoolPuDriverController(DriverDao driverDao, UserDao userDao, BusDao busDao,
                                    RouteDao routeDao, TripDao tripDao, RouteAssignmentDao routeAssignmentDao) {
        this.driverDao = driverDao;
        this.userDao = userDao;
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.routeAssignmentDao = routeAssignmentDao;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpServletRequest request, HttpServletResponse response,
                            HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");

        if (role == null || !"driver".equalsIgnoreCase(role)) {
            User demoDriver = userDao.findByUsername("schooldriver");
            if (demoDriver != null) {
                session.setAttribute("user_id", demoDriver.getId());
                session.setAttribute("username", demoDriver.getUsername());
                session.setAttribute("full_name", demoDriver.getFullName());
                session.setAttribute("role", "driver");
                Driver d = driverDao.findByUserId(demoDriver.getId());
                if (d != null) session.setAttribute("driver_id", d.getId());
                userId = demoDriver.getId();
                role = "driver";
            } else {
                redirectAttributes.addFlashAttribute("error", "Access denied: Driver credentials required.");
                return "redirect:/school-pu/login?role=driver";
            }
        }

        routeAssignmentDao.processExpiredTemporaryReplacements();

        Driver driver = driverDao.findByUserId(userId);
        if (driver == null) {
            redirectAttributes.addFlashAttribute("error", "Driver profile not found.");
            return "redirect:/logout";
        }

        Trip activeTrip = tripDao.findActiveTripByDriver(driver.getId());
        String sessionToken = DriverController.ensureBroadcasterToken(request, response, session);
        boolean isBroadcasterOwner = activeTrip != null
                && sessionToken.equals(activeTrip.getBroadcasterSessionId());

        List<Bus> buses = busDao.findBusesForSchoolAndPu("active");
        List<Route> routes = routeDao.findRoutesForSchoolAndPu();
        List<Trip> recentTrips = tripDao.findTripHistoryByDriver(driver.getId(), 5);

        List<BusStop> assignedRouteStops = (driver.getAssignedRouteId() != null)
                ? routeDao.findStopsByRouteId(driver.getAssignedRouteId())
                : List.of();

        List<BusStop> activeTripStops = (activeTrip != null && activeTrip.getRouteId() != null)
                ? routeDao.findStopsByRouteId(activeTrip.getRouteId())
                : assignedRouteStops;

        // Determine if active or assigned bus is School or PU
        String busCategoryLabel = "School / PU Bus";
        Integer checkBusId = activeTrip != null ? activeTrip.getBusId() : driver.getAssignedBusId();
        if (checkBusId != null) {
            Bus checkBus = busDao.findById(checkBusId);
            if (checkBus != null) {
                if ("school".equalsIgnoreCase(checkBus.getCategory())) {
                    busCategoryLabel = "School Bus";
                } else if ("pu".equalsIgnoreCase(checkBus.getCategory())) {
                    busCategoryLabel = "PU College Bus";
                }
            }
        }

        model.addAttribute("driver", driver);
        model.addAttribute("active_trip", activeTrip);
        model.addAttribute("is_broadcaster_owner", isBroadcasterOwner);
        model.addAttribute("broadcaster_session_id", sessionToken);
        model.addAttribute("assigned_route_stops", assignedRouteStops);
        model.addAttribute("active_trip_stops", activeTripStops);
        model.addAttribute("buses", buses);
        model.addAttribute("routes", routes);
        model.addAttribute("recent_trips", recentTrips);
        model.addAttribute("is_school_pu", true);
        model.addAttribute("bus_category_label", busCategoryLabel);
        model.addAttribute("app_title", "TRANSITX - School & PU Driver Console");

        return "driver_dashboard";
    }
}
