package edu.pesit.bustracker;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.UserDao;
import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.User;
import edu.pesit.bustracker.service.HaversineService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class BusTrackerApplicationTests {

    @Autowired
    private HaversineService haversineService;

    @Autowired
    private BusDao busDao;

    @Autowired
    private RouteDao routeDao;

    @Autowired
    private UserDao userDao;

    @Test
    void contextLoads() {
        assertNotNull(haversineService);
        assertNotNull(busDao);
        assertNotNull(routeDao);
        assertNotNull(userDao);
    }

    @Test
    void testHaversineDistanceAndEta() {
        // Shivamogga KSRTC Stand Coordinates to PESITM Campus Coordinates
        double ksrtcStandLat = 13.92899;
        double ksrtcStandLon = 75.56806;
        double pesitmLat = 13.96150;
        double pesitmLon = 75.50820;

        double distance = haversineService.calculateDistance(ksrtcStandLat, ksrtcStandLon, pesitmLat, pesitmLon);
        assertTrue(distance > 5.0 && distance < 15.0, "Calculated distance should be realistic (~7-10 km)");

        Map<String, Object> etaResult = haversineService.calculateEta(distance, 30.0);
        assertNotNull(etaResult.get("minutes"));
        assertTrue((int) etaResult.get("minutes") > 0);
    }

    @Test
    void testDatabaseFleetQueries() {
        List<Bus> buses = busDao.findAllBuses(null);
        assertNotNull(buses);
        assertFalse(buses.isEmpty(), "Fleet should contain seeded buses");

        List<Route> routes = routeDao.findAllRoutes();
        assertNotNull(routes);
        assertFalse(routes.isEmpty(), "Routes should be present");

        User admin = userDao.findByUsername("admin");
        assertNotNull(admin, "Admin account must exist");
        assertEquals("admin", admin.getRole());
    }
}
