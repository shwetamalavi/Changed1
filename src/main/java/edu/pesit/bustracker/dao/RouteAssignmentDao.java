package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.Driver;
import edu.pesit.bustracker.model.Route;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class RouteAssignmentDao {

    private final JdbcTemplate jdbcTemplate;
    private final RouteDao routeDao;
    private final BusDao busDao;
    private final DriverDao driverDao;
    private final TripDao tripDao;

    public RouteAssignmentDao(JdbcTemplate jdbcTemplate, RouteDao routeDao, BusDao busDao,
                              DriverDao driverDao, TripDao tripDao) {
        this.jdbcTemplate = jdbcTemplate;
        this.routeDao = routeDao;
        this.busDao = busDao;
        this.driverDao = driverDao;
        this.tripDao = tripDao;
    }

    public static boolean isSchoolOrPuCategory(String category) {
        return category != null && ("school".equalsIgnoreCase(category.trim()) || "pu".equalsIgnoreCase(category.trim()));
    }

    public static boolean isBusAvailableForAssignment(String status) {
        if (status == null) return false;
        String s = status.trim().toLowerCase();
        return "active".equals(s) || "available".equals(s);
    }

    public static boolean isDriverAvailableForAssignment(String status) {
        if (status == null) return false;
        return "available".equalsIgnoreCase(status.trim());
    }

    /**
     * Ends any temporary bus/driver replacement whose effective_to date has passed,
     * restoring the preserved original bus/driver onto the route without overwriting history.
     */
    @Transactional
    public void processExpiredTemporaryReplacements() {
        try {
            List<Map<String, Object>> expired = jdbcTemplate.queryForList("""
                SELECT * FROM route_assignments_history
                WHERE active_temporary = TRUE
                  AND effective_to IS NOT NULL
                  AND effective_to < CURDATE()
                ORDER BY id ASC
            """);

            for (Map<String, Object> row : expired) {
                Integer histId = row.get("id") instanceof Number ? ((Number) row.get("id")).intValue() : null;
                Integer routeId = row.get("route_id") instanceof Number ? ((Number) row.get("route_id")).intValue() : null;
                Integer origBusId = row.get("original_bus_id") instanceof Number ? ((Number) row.get("original_bus_id")).intValue() : null;
                Integer origDriverId = row.get("original_driver_id") instanceof Number ? ((Number) row.get("original_driver_id")).intValue() : null;
                String category = row.get("category") != null ? row.get("category").toString() : "school";
                Object effTo = row.get("effective_to");

                if (routeId != null) {
                    Route currentRoute = routeDao.findById(routeId);
                    if (currentRoute != null && isSchoolOrPuCategory(currentRoute.getCategory())) {
                        // Do not auto-yank if an active trip is still running right now; retry cleanly on next cycle after trip completes.
                        Integer activeOnRoute = jdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM trips WHERE route_id = ? AND status = 'active'",
                            Integer.class, routeId
                        );
                        if (activeOnRoute != null && activeOnRoute > 0) {
                            continue;
                        }

                        Integer targetBusId = origBusId;
                        if (targetBusId != null) {
                            Bus b = busDao.findById(targetBusId);
                            if (b == null || !isBusAvailableForAssignment(b.getStatus()) || tripDao.findActiveTripByBus(targetBusId) != null) {
                                targetBusId = currentRoute.getAssignedBusId();
                            }
                        }

                        Integer targetDriverId = origDriverId;
                        if (targetDriverId != null) {
                            Driver d = driverDao.findById(targetDriverId);
                            if (d == null || !isDriverAvailableForAssignment(d.getStatus()) || tripDao.findActiveTripByDriver(targetDriverId) != null) {
                                targetDriverId = currentRoute.getAssignedDriverId();
                            }
                        }

                        jdbcTemplate.update(
                            "UPDATE routes SET assigned_bus_id = ?, assigned_driver_id = ? WHERE id = ?",
                            targetBusId, targetDriverId, routeId
                        );
                        routeDao.syncRouteAssignments(routeId, targetBusId, targetDriverId);

                        jdbcTemplate.update("""
                            INSERT INTO route_assignments_history
                            (route_id, category, action_type, assignment_mode,
                             previous_bus_id, new_bus_id, previous_driver_id, new_driver_id,
                             original_bus_id, original_driver_id, reason, notes,
                             active_temporary, changed_by_name)
                            VALUES (?, ?, 'TEMP_END', 'permanent', ?, ?, ?, ?, ?, ?, ?, ?, FALSE, 'System Auto-Revert')
                        """,
                            routeId, category,
                            currentRoute.getAssignedBusId(), targetBusId,
                            currentRoute.getAssignedDriverId(), targetDriverId,
                            origBusId, origDriverId,
                            "Temporary replacement ended",
                            "Automatically restored original assignment after " + effTo
                        );
                    }
                }

                if (histId != null) {
                    jdbcTemplate.update("UPDATE route_assignments_history SET active_temporary = FALSE WHERE id = ?", histId);
                }
            }
        } catch (Exception e) {
            System.out.println("[RouteAssignmentDao] Auto-revert note: " + e.getMessage());
        }
    }

    public Map<Integer, Integer> countAssignedStudentsByRoute() {
        Map<Integer, Integer> counts = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT assigned_route_id, COUNT(*) AS cnt
                FROM students
                WHERE category IN ('school', 'pu') AND assigned_route_id IS NOT NULL
                GROUP BY assigned_route_id
            """);
            for (Map<String, Object> r : rows) {
                Integer routeId = r.get("assigned_route_id") instanceof Number ? ((Number) r.get("assigned_route_id")).intValue() : null;
                Integer cnt = r.get("cnt") instanceof Number ? ((Number) r.get("cnt")).intValue() : 0;
                if (routeId != null) counts.put(routeId, cnt);
            }
        } catch (Exception ignored) {}
        return counts;
    }

    public Map<Integer, Map<String, Object>> findActiveTemporaryByRoute() {
        Map<Integer, Map<String, Object>> out = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT h.*,
                       ob.bus_number AS original_bus_number,
                       odu.full_name AS original_driver_name
                FROM route_assignments_history h
                LEFT JOIN buses ob ON h.original_bus_id = ob.id
                LEFT JOIN drivers od ON h.original_driver_id = od.id
                LEFT JOIN users odu ON od.user_id = odu.id
                WHERE h.active_temporary = TRUE
                ORDER BY h.id DESC
            """);
            for (Map<String, Object> row : rows) {
                Integer routeId = row.get("route_id") instanceof Number ? ((Number) row.get("route_id")).intValue() : null;
                if (routeId != null && !out.containsKey(routeId)) {
                    out.put(routeId, row);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public List<Map<String, Object>> findSchoolPuAssignmentHistory(int limit) {
        return jdbcTemplate.queryForList("""
            SELECT h.*,
                   r.route_name,
                   r.category AS route_category,
                   pb.bus_number AS previous_bus_number,
                   nb.bus_number AS new_bus_number,
                   ob.bus_number AS original_bus_number,
                   pdu.full_name AS previous_driver_name,
                   ndu.full_name AS new_driver_name,
                   odu.full_name AS original_driver_name
            FROM route_assignments_history h
            JOIN routes r ON h.route_id = r.id
            LEFT JOIN buses pb ON h.previous_bus_id = pb.id
            LEFT JOIN buses nb ON h.new_bus_id = nb.id
            LEFT JOIN buses ob ON h.original_bus_id = ob.id
            LEFT JOIN drivers pd ON h.previous_driver_id = pd.id
            LEFT JOIN users pdu ON pd.user_id = pdu.id
            LEFT JOIN drivers nd ON h.new_driver_id = nd.id
            LEFT JOIN users ndu ON nd.user_id = ndu.id
            LEFT JOIN drivers od ON h.original_driver_id = od.id
            LEFT JOIN users odu ON od.user_id = odu.id
            WHERE r.category IN ('school', 'pu')
            ORDER BY h.created_at DESC, h.id DESC
            LIMIT ?
        """, limit);
    }

    public static class AssignmentResult {
        public final boolean success;
        public final String message;
        public final String capacityWarning;

        public AssignmentResult(boolean success, String message, String capacityWarning) {
            this.success = success;
            this.message = message;
            this.capacityWarning = capacityWarning;
        }
    }

    @Transactional
    public AssignmentResult applyRouteAssignment(int routeId,
                                                 Integer requestedBusId,
                                                 Integer requestedDriverId,
                                                 String actionType,
                                                 String assignmentMode,
                                                 String reason,
                                                 String notes,
                                                 LocalDate effectiveFrom,
                                                 LocalDate effectiveTo,
                                                 boolean breakdownMidTrip,
                                                 String oldBusStatusAfter,
                                                 String oldDriverStatusAfter,
                                                 Integer changedByUserId,
                                                 String changedByName) {
        processExpiredTemporaryReplacements();

        Route route = routeDao.findById(routeId);
        if (route == null || !isSchoolOrPuCategory(route.getCategory())) {
            throw new IllegalArgumentException("Route not found in School & PU scope.");
        }

        String mode = "temporary".equalsIgnoreCase(assignmentMode) ? "temporary" : "permanent";
        if ("temporary".equals(mode)) {
            if (effectiveFrom == null || effectiveTo == null) {
                throw new IllegalArgumentException("From and To dates are required for temporary replacements.");
            }
            if (effectiveTo.isBefore(effectiveFrom)) {
                throw new IllegalArgumentException("Effective To date cannot be before Effective From date.");
            }
        }

        Integer prevBusId = route.getAssignedBusId();
        Integer prevDriverId = route.getAssignedDriverId();

        Integer finalBusId = (requestedBusId != null && requestedBusId > 0) ? requestedBusId : prevBusId;
        Integer finalDriverId = (requestedDriverId != null && requestedDriverId > 0) ? requestedDriverId : prevDriverId;

        if ("ASSIGN".equalsIgnoreCase(actionType)) {
            finalBusId = (requestedBusId != null && requestedBusId > 0) ? requestedBusId : null;
            finalDriverId = (requestedDriverId != null && requestedDriverId > 0) ? requestedDriverId : null;
        }

        Integer closedTripId = null;
        if (breakdownMidTrip) {
            List<Map<String, Object>> activeTrips = jdbcTemplate.queryForList(
                "SELECT id FROM trips WHERE route_id = ? AND status = 'active' ORDER BY start_time DESC LIMIT 1",
                routeId
            );
            if (!activeTrips.isEmpty()) {
                closedTripId = ((Number) activeTrips.get(0).get("id")).intValue();
                tripDao.closeTripForBreakdown(closedTripId, reason);
            }
        } else {
            Integer activeOnRoute = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trips WHERE route_id = ? AND status = 'active'",
                Integer.class, routeId
            );
            if (activeOnRoute != null && activeOnRoute > 0 && (
                (finalBusId != null && !finalBusId.equals(prevBusId)) ||
                (finalDriverId != null && !finalDriverId.equals(prevDriverId))
            )) {
                throw new IllegalArgumentException("This route has an active trip running. Select 'Mid-trip breakdown / close active trip' to replace during a live trip.");
            }
        }

        String capacityWarning = null;
        if (finalBusId != null) {
            Bus bus = busDao.findById(finalBusId);
            if (bus == null || !isSchoolOrPuCategory(bus.getCategory())) {
                throw new IllegalArgumentException("Selected bus is not a valid School & PU bus.");
            }
            boolean isSameBus = finalBusId.equals(prevBusId);
            if (!isSameBus) {
                if (!isBusAvailableForAssignment(bus.getStatus())) {
                    throw new IllegalArgumentException("Selected bus (" + bus.getBusNumber() + ") is currently '" + bus.getStatus() + "' and unavailable.");
                }
                if (tripDao.findActiveTripByBus(finalBusId) != null) {
                    throw new IllegalArgumentException("Selected bus (" + bus.getBusNumber() + ") is already on an active trip.");
                }
                Integer otherRoute = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM routes WHERE assigned_bus_id = ? AND id <> ?",
                    Integer.class, finalBusId, routeId
                );
                if (otherRoute != null && otherRoute > 0) {
                    throw new IllegalArgumentException("Double booking blocked: bus " + bus.getBusNumber() + " is already assigned to another route.");
                }
            }

            Integer assignedStudents = countAssignedStudentsByRoute().getOrDefault(routeId, 0);
            if (bus.getCapacity() != null && assignedStudents > bus.getCapacity()) {
                capacityWarning = "Capacity warning: " + bus.getBusNumber() + " has " + bus.getCapacity()
                        + " seats, but this route has " + assignedStudents + " assigned students.";
            }
        }

        if (finalDriverId != null) {
            Driver driver = driverDao.findById(finalDriverId);
            if (driver == null || !isSchoolOrPuCategory(driver.getCategory())) {
                throw new IllegalArgumentException("Selected driver is not a valid School & PU driver.");
            }
            boolean isSameDriver = finalDriverId.equals(prevDriverId);
            if (!isSameDriver) {
                if (!isDriverAvailableForAssignment(driver.getStatus())) {
                    throw new IllegalArgumentException("Selected driver (" + driver.getFullName() + ") is currently '" + driver.getStatus() + "' and unavailable.");
                }
                if (tripDao.findActiveTripByDriver(finalDriverId) != null) {
                    throw new IllegalArgumentException("Selected driver (" + driver.getFullName() + ") is already driving an active trip.");
                }
                Integer otherRoute = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM routes WHERE assigned_driver_id = ? AND id <> ?",
                    Integer.class, finalDriverId, routeId
                );
                if (otherRoute != null && otherRoute > 0) {
                    throw new IllegalArgumentException("Double booking blocked: driver " + driver.getFullName() + " is already assigned to another route.");
                }
            }
        }

        // Preserve original bus/driver when starting or stacking a temporary replacement
        Integer originalBusId = prevBusId;
        Integer originalDriverId = prevDriverId;
        Map<Integer, Map<String, Object>> activeTemps = findActiveTemporaryByRoute();
        if ("temporary".equals(mode) && activeTemps.containsKey(routeId)) {
            Map<String, Object> curTemp = activeTemps.get(routeId);
            if (curTemp.get("original_bus_id") instanceof Number) {
                originalBusId = ((Number) curTemp.get("original_bus_id")).intValue();
            }
            if (curTemp.get("original_driver_id") instanceof Number) {
                originalDriverId = ((Number) curTemp.get("original_driver_id")).intValue();
            }
        }

        // Close prior active temporary entries on this route cleanly before inserting new state
        jdbcTemplate.update("UPDATE route_assignments_history SET active_temporary = FALSE WHERE route_id = ? AND active_temporary = TRUE", routeId);

        if ("permanent".equals(mode)) {
            originalBusId = finalBusId;
            originalDriverId = finalDriverId;
        }

        // Update previous bus / driver statuses if admin explicitly specified one (e.g., in_repair / out_of_service / on_leave)
        if (prevBusId != null && !prevBusId.equals(finalBusId) && oldBusStatusAfter != null && !oldBusStatusAfter.isBlank()) {
            String cleanBusStatus = oldBusStatusAfter.trim().toLowerCase();
            if ("in_repair".equals(cleanBusStatus) || "out_of_service".equals(cleanBusStatus)
                    || "maintenance".equals(cleanBusStatus) || "inactive".equals(cleanBusStatus)) {
                jdbcTemplate.update("UPDATE buses SET status = ? WHERE id = ?", cleanBusStatus, prevBusId);
            }
        }
        if (prevDriverId != null && !prevDriverId.equals(finalDriverId) && oldDriverStatusAfter != null && !oldDriverStatusAfter.isBlank()) {
            String cleanDrvStatus = oldDriverStatusAfter.trim().toLowerCase();
            if ("on_leave".equals(cleanDrvStatus) || "inactive".equals(cleanDrvStatus) || "available".equals(cleanDrvStatus)) {
                jdbcTemplate.update("UPDATE drivers SET status = ? WHERE id = ?", cleanDrvStatus, prevDriverId);
            }
        }

        // Apply active route assignment (preserving student route links!)
        jdbcTemplate.update(
            "UPDATE routes SET assigned_bus_id = ?, assigned_driver_id = ? WHERE id = ?",
            finalBusId, finalDriverId, routeId
        );
        routeDao.syncRouteAssignments(routeId, finalBusId, finalDriverId);

        if (finalBusId != null && "permanent".equals(mode)) {
            jdbcTemplate.update("UPDATE students SET assigned_bus_id = ? WHERE assigned_route_id = ?", finalBusId, routeId);
            jdbcTemplate.update("UPDATE parent_student_map SET assigned_bus_id = ? WHERE assigned_route_id = ?", finalBusId, routeId);
        }

        String resolvedAction = (actionType != null && !actionType.isBlank()) ? actionType.trim().toUpperCase() : "ASSIGN";
        if (breakdownMidTrip && !"BREAKDOWN_REPLACE".equals(resolvedAction)) {
            resolvedAction = "BREAKDOWN_REPLACE";
        }

        jdbcTemplate.update("""
            INSERT INTO route_assignments_history
            (route_id, category, action_type, assignment_mode,
             previous_bus_id, new_bus_id, previous_driver_id, new_driver_id,
             original_bus_id, original_driver_id, reason, notes,
             effective_from, effective_to, active_temporary, trip_id,
             changed_by_user_id, changed_by_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
            routeId,
            route.getCategory(),
            resolvedAction,
            mode,
            prevBusId, finalBusId,
            prevDriverId, finalDriverId,
            originalBusId, originalDriverId,
            (reason != null && !reason.isBlank()) ? reason.trim() : null,
            (notes != null && !notes.isBlank()) ? notes.trim() : null,
            effectiveFrom != null ? java.sql.Date.valueOf(effectiveFrom) : null,
            effectiveTo != null ? java.sql.Date.valueOf(effectiveTo) : null,
            "temporary".equals(mode),
            closedTripId,
            changedByUserId,
            (changedByName != null && !changedByName.isBlank()) ? changedByName : "Admin"
        );

        String okMsg = breakdownMidTrip
                ? "Closed old active trip and assigned replacement on " + route.getRouteName() + "."
                : "Updated assignment for " + route.getRouteName() + ".";
        return new AssignmentResult(true, okMsg, capacityWarning);
    }

    @Transactional
    public void revertTemporaryNow(int routeId, Integer changedByUserId, String changedByName) {
        Route route = routeDao.findById(routeId);
        if (route == null || !isSchoolOrPuCategory(route.getCategory())) {
            throw new IllegalArgumentException("Route not found in School & PU scope.");
        }
        Map<Integer, Map<String, Object>> activeTemps = findActiveTemporaryByRoute();
        Map<String, Object> cur = activeTemps.get(routeId);
        if (cur == null) {
            throw new IllegalArgumentException("No active temporary replacement found on this route.");
        }
        Integer origBusId = cur.get("original_bus_id") instanceof Number ? ((Number) cur.get("original_bus_id")).intValue() : null;
        Integer origDriverId = cur.get("original_driver_id") instanceof Number ? ((Number) cur.get("original_driver_id")).intValue() : null;
        if (origBusId != null) {
            Bus b = busDao.findById(origBusId);
            if (b == null || !isBusAvailableForAssignment(b.getStatus())) {
                throw new IllegalArgumentException("Original bus is not available (" + (b != null ? b.getStatus() : "missing") + "). Mark it Available first.");
            }
        }
        if (origDriverId != null) {
            Driver d = driverDao.findById(origDriverId);
            if (d == null || !isDriverAvailableForAssignment(d.getStatus())) {
                throw new IllegalArgumentException("Original driver is not available (" + (d != null ? d.getStatus() : "missing") + "). Mark them Available first.");
            }
        }
        Integer activeOnRoute = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM trips WHERE route_id = ? AND status = 'active'",
            Integer.class, routeId
        );
        if (activeOnRoute != null && activeOnRoute > 0) {
            throw new IllegalArgumentException("Cannot revert while a trip is active on this route.");
        }

        jdbcTemplate.update("UPDATE route_assignments_history SET active_temporary = FALSE WHERE route_id = ? AND active_temporary = TRUE", routeId);
        jdbcTemplate.update("UPDATE routes SET assigned_bus_id = ?, assigned_driver_id = ? WHERE id = ?", origBusId, origDriverId, routeId);
        routeDao.syncRouteAssignments(routeId, origBusId, origDriverId);
        jdbcTemplate.update("""
            INSERT INTO route_assignments_history
            (route_id, category, action_type, assignment_mode,
             previous_bus_id, new_bus_id, previous_driver_id, new_driver_id,
             original_bus_id, original_driver_id, reason, notes,
             active_temporary, changed_by_user_id, changed_by_name)
            VALUES (?, ?, 'TEMP_END', 'permanent', ?, ?, ?, ?, ?, ?, 'Ended early by admin', 'Restored original assignment manually', FALSE, ?, ?)
        """, routeId, route.getCategory(), route.getAssignedBusId(), origBusId, route.getAssignedDriverId(), origDriverId, origBusId, origDriverId, changedByUserId, changedByName);
    }
}
