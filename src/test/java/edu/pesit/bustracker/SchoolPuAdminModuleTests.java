package edu.pesit.bustracker;

import edu.pesit.bustracker.controller.SchoolPuAdminController;
import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class SchoolPuAdminModuleTests {

    @Autowired private BusDao busDao;
    @Autowired private DriverDao driverDao;
    @Autowired private RouteDao routeDao;
    @Autowired private UserDao userDao;
    @Autowired private ParentDao parentDao;
    @Autowired private TripDao tripDao;
    @Autowired private RouteAssignmentDao routeAssignmentDao;
    @Autowired private SchoolPuAdminController schoolPuAdminController;
    @Autowired private JdbcTemplate jdbcTemplate;

    private MockHttpSession adminSession() {
        User admin = userDao.findByUsername("admin");
        assertNotNull(admin);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("user_id", admin.getId());
        session.setAttribute("username", admin.getUsername());
        session.setAttribute("full_name", admin.getFullName());
        session.setAttribute("role", "admin");
        return session;
    }

    @Test
    void schoolPuQueriesIsolateCollegeRecordsAndFixStudentFields() {
        List<Bus> spBuses = busDao.findBusesForSchoolAndPu(null);
        assertFalse(spBuses.isEmpty());
        assertTrue(spBuses.stream().allMatch(b -> RouteAssignmentDao.isSchoolOrPuCategory(b.getCategory())));

        List<Driver> spDrivers = driverDao.findDriversForSchoolAndPu();
        assertFalse(spDrivers.isEmpty());
        assertTrue(spDrivers.stream().allMatch(d -> RouteAssignmentDao.isSchoolOrPuCategory(d.getCategory())));

        List<Route> spRoutes = routeDao.findRoutesForSchoolAndPu();
        assertFalse(spRoutes.isEmpty());
        assertTrue(spRoutes.stream().allMatch(r -> RouteAssignmentDao.isSchoolOrPuCategory(r.getCategory())));

        List<Student> spStudents = userDao.findStudentsForSchoolAndPu();
        assertFalse(spStudents.isEmpty());
        assertTrue(spStudents.stream().allMatch(s -> RouteAssignmentDao.isSchoolOrPuCategory(s.getCategory())));
        assertTrue(spStudents.stream().anyMatch(s -> s.getGradeOrClass() != null));
    }

    @Test
    void collegeRouteRejectedBySchoolPuAssignment() {
        List<Route> allRoutes = routeDao.findAllRoutes();
        Route collegeRoute = allRoutes.stream()
                .filter(r -> "college".equalsIgnoreCase(r.getCategory()))
                .findFirst()
                .orElse(null);
        assertNotNull(collegeRoute);

        assertThrows(IllegalArgumentException.class, () ->
                routeAssignmentDao.applyRouteAssignment(
                        collegeRoute.getId(), null, null, "ASSIGN", "permanent",
                        "Invalid scope check", null, null, null, false, null, null, 1, "Admin"
                )
        );
    }

    @Test
    void liveOverviewRequiresAuthAndFiltersCategory() {
        ResponseEntity<Map<String, Object>> unauth = schoolPuAdminController.liveOverview("all", new MockHttpSession());
        assertEquals(401, unauth.getStatusCode().value());

        MockHttpSession session = adminSession();
        ResponseEntity<Map<String, Object>> schoolResp = schoolPuAdminController.liveOverview("school", session);
        assertEquals(200, schoolResp.getStatusCode().value());
        Map<String, Object> body = schoolResp.getBody();
        assertNotNull(body);
        assertEquals("school", body.get("category"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buses = (List<Map<String, Object>>) body.get("buses");
        assertTrue(buses.stream().allMatch(b -> "school".equalsIgnoreCase(String.valueOf(b.get("category")))));
    }

    @Test
    void temporaryReplacementAutoRevertsAndBreakdownClosesTripAndUpdatesParent() {
        // Create spare School bus + spare School driver cleanly inside rolled-back tx
        busDao.createBus("KA-14-SCH-TST", "Test Spare School Bus", 20, "active", "school");
        Integer spareBusId = jdbcTemplate.queryForObject(
                "SELECT id FROM buses WHERE bus_number = 'KA-14-SCH-TST'", Integer.class);
        assertNotNull(spareBusId);

        driverDao.createDriver("tstspdriver", "tstsp@transitx.local", "hash", "Spare School Driver",
                "DL-TST-999", "9998887776", 4, "available", "school");
        Integer spareDriverId = jdbcTemplate.queryForObject(
                "SELECT d.id FROM drivers d JOIN users u ON d.user_id = u.id WHERE u.username = 'tstspdriver'",
                Integer.class);
        assertNotNull(spareDriverId);

        Route route101 = routeDao.findById(101);
        assertNotNull(route101);
        Integer origBusId = route101.getAssignedBusId();
        Integer origDriverId = route101.getAssignedDriverId();

        // Start a real trip on original bus if idle so we can test Breakdown Mid-Trip
        Trip activeTrip = origBusId != null ? tripDao.findActiveTripByBus(origBusId) : null;
        if (activeTrip == null && origBusId != null && origDriverId != null) {
            activeTrip = tripDao.startTrip(origDriverId, origBusId, 101, "Test active run", "sess-test");
        }
        assertNotNull(activeTrip);
        int oldTripId = activeTrip.getId();

        // Replace bus + driver mid-trip temporarily (with past effective_to to verify auto-revert too, wait first test active parent sync!)
        RouteAssignmentDao.AssignmentResult res = routeAssignmentDao.applyRouteAssignment(
                101, spareBusId, spareDriverId, "BREAKDOWN_REPLACE", "temporary",
                "Engine overheat", "Mid-trip breakdown test",
                LocalDate.now().minusDays(1), LocalDate.now().plusDays(1),
                true, "in_repair", null, 1, "Test Admin"
        );
        assertTrue(res.success);

        // Old trip must be closed so old bus GPS is rejected
        Trip reloadedOldTrip = tripDao.findById(oldTripId);
        assertNotNull(reloadedOldTrip);
        assertEquals("completed", reloadedOldTrip.getStatus());

        // Broken bus must be marked in_repair
        Bus oldBus = busDao.findById(origBusId);
        assertEquals("in_repair", oldBus.getStatus());

        // Parent tracking child on route 101 must immediately see replacement bus & replacement driver
        Student tstStudent = userDao.registerSchoolPuStudent(
                "tstspstu", "tstspstu@transitx.local", "hash", "Test School Child",
                "SCH-TST-901", "School", "9998887700", "school", "6th", "A");
        Integer tstStuId = jdbcTemplate.queryForObject(
                "SELECT id FROM students WHERE roll_number = 'SCH-TST-901'", Integer.class);
        assertNotNull(tstStuId);
        userDao.updateStudentTransitAssignment(tstStuId, origBusId, 101, null, null, "07:45 AM", "04:00 PM");

        Parent tstParent = parentDao.createParent(
                "tstsppar", "tstsppar@transitx.local", "hash", "Test School Parent", "9888877766", "Shivamogga");
        parentDao.linkChildToParent(tstParent.getId(), tstStuId, "Parent", origBusId, 101, null, null, "07:45 AM", "04:00 PM");

        Parent reloadedParent = parentDao.findById(tstParent.getId());
        assertNotNull(reloadedParent);
        assertFalse(reloadedParent.getChildren().isEmpty());
        ParentStudentMap child = reloadedParent.getChildren().get(0);
        assertEquals("KA-14-SCH-TST", child.getBusNumber());
        assertEquals("Spare School Driver", child.getDriverName());
        assertEquals("9998887776", child.getDriverPhone());

        // Simulate date passing effective_to -> must auto-revert once broken bus is made available again
        busDao.updateBus(origBusId, oldBus.getBusNumber(), oldBus.getBusName(), oldBus.getCapacity(), "active", "school");
        jdbcTemplate.update("UPDATE route_assignments_history SET effective_to = ? WHERE route_id = 101 AND active_temporary = TRUE",
                java.sql.Date.valueOf(LocalDate.now().minusDays(1)));
        routeAssignmentDao.processExpiredTemporaryReplacements();

        Route afterExpiry = routeDao.findById(101);
        assertEquals(origBusId, afterExpiry.getAssignedBusId());
        assertEquals(origDriverId, afterExpiry.getAssignedDriverId());
    }
}
