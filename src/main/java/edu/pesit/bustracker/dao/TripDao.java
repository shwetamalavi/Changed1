package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.Trip;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

@Repository
public class TripDao {

    private final JdbcTemplate jdbcTemplate;

    public TripDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Trip> tripRowMapper = (rs, rowNum) -> {
        Trip t = new Trip();
        t.setId(rs.getInt("id"));
        t.setBusId(rs.getInt("bus_id"));
        t.setDriverId(rs.getInt("driver_id"));
        t.setRouteId(rs.getInt("route_id"));
        if (rs.getTimestamp("start_time") != null) {
            t.setStartTime(rs.getTimestamp("start_time").toLocalDateTime());
        }
        if (rs.getTimestamp("end_time") != null) {
            t.setEndTime(rs.getTimestamp("end_time").toLocalDateTime());
        }
        t.setStatus(rs.getString("status"));
        t.setNotes(rs.getString("notes"));
        try {
            t.setBroadcasterSessionId(rs.getString("broadcaster_session_id"));
        } catch (Exception ignored) {
            t.setBroadcasterSessionId(null);
        }
        try { t.setActiveRouteGeometry(rs.getString("active_route_geometry")); } catch (Exception ignored) {}
        try {
            int rv = rs.getInt("route_version");
            if (!rs.wasNull()) t.setRouteVersion(rv);
        } catch (Exception ignored) {}
        try {
            String rds = rs.getString("route_deviation_status");
            if (rds != null) t.setRouteDeviationStatus(rds);
        } catch (Exception ignored) {}
        try { t.setConsecutiveOffRoute(rs.getInt("consecutive_off_route")); } catch (Exception ignored) {}
        try { t.setConsecutiveOnRoute(rs.getInt("consecutive_on_route")); } catch (Exception ignored) {}
        try {
            int nrs = rs.getInt("next_required_stop_id");
            if (!rs.wasNull()) t.setNextRequiredStopId(nrs);
        } catch (Exception ignored) {}
        try {
            if (rs.getTimestamp("last_gps_update") != null) {
                t.setLastGpsUpdate(rs.getTimestamp("last_gps_update").toLocalDateTime());
            }
        } catch (Exception ignored) {}
        try {
            if (rs.getTimestamp("rerouted_at") != null) {
                t.setReroutedAt(rs.getTimestamp("rerouted_at").toLocalDateTime());
            }
        } catch (Exception ignored) {}
        try { t.setRerouteReason(rs.getString("reroute_reason")); } catch (Exception ignored) {}

        // Joined fields
        t.setBusNumber(rs.getString("bus_number"));
        t.setBusName(rs.getString("bus_name"));
        t.setDriverName(rs.getString("driver_name"));
        t.setDriverPhone(rs.getString("driver_phone"));
        t.setRouteName(rs.getString("route_name"));
        t.setSource(rs.getString("source"));
        t.setDestination(rs.getString("destination"));
        return t;
    };

    public Trip findActiveTripByDriver(int driverId) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.driver_id = ? AND t.status = 'active'
            ORDER BY t.start_time DESC LIMIT 1
        """;
        try {
            return jdbcTemplate.queryForObject(sql, tripRowMapper, driverId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Trip findById(int tripId) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.id = ?
        """;
        try {
            return jdbcTemplate.queryForObject(sql, tripRowMapper, tripId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Trip findActiveTripByBus(int busId) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.bus_id = ? AND t.status = 'active'
            ORDER BY t.start_time DESC LIMIT 1
        """;
        try {
            return jdbcTemplate.queryForObject(sql, tripRowMapper, busId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public List<Trip> findAllActiveTrips() {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.status = 'active'
            ORDER BY t.start_time DESC
        """;
        return jdbcTemplate.query(sql, tripRowMapper);
    }

    @Transactional
    public Trip startTrip(int driverId, int busId, int routeId, String notes) {
        return startTrip(driverId, busId, routeId, notes, null);
    }

    @Transactional
    public Trip startTrip(int driverId, int busId, int routeId, String notes, String broadcasterSessionId) {
        // Prevent duplicate/simultaneous active trips for the same driver or bus; do NOT hijack an active broadcaster
        Trip existing = findActiveTripByDriver(driverId);
        if (existing != null) {
            throw new IllegalStateException("CONFLICT: Active trip #" + existing.getId()
                    + " is already running for your account on an active device. End that trip first.");
        }

        // Check if bus is already on an active trip by another driver
        Trip busTrip = findActiveTripByBus(busId);
        if (busTrip != null) {
            throw new IllegalStateException("CONFLICT: Selected bus is already running on active trip #"
                    + busTrip.getId() + ".");
        }

        String insertSql = "INSERT INTO trips (bus_id, driver_id, route_id, status, notes, broadcaster_session_id) VALUES (?, ?, ?, 'active', ?, ?)";
        KeyHolder keyHolder = new GeneratedKeyHolder();

        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, busId);
            ps.setInt(2, driverId);
            ps.setInt(3, routeId);
            ps.setString(4, notes);
            ps.setString(5, broadcasterSessionId);
            return ps;
        }, keyHolder);

        // Update driver status to 'on_trip'
        jdbcTemplate.update("UPDATE drivers SET status = 'on_trip' WHERE id = ?", driverId);

        return findActiveTripByDriver(driverId);
    }

    @Transactional
    public void endTrip(int tripId) {
        // Get driver id from trip
        Integer driverId = jdbcTemplate.queryForObject(
            "SELECT driver_id FROM trips WHERE id = ?",
            Integer.class,
            tripId
        );

        jdbcTemplate.update(
            "UPDATE trips SET status = 'completed', end_time = CURRENT_TIMESTAMP, broadcaster_session_id = NULL WHERE id = ?",
            tripId
        );

        if (driverId != null) {
            jdbcTemplate.update("UPDATE drivers SET status = 'available' WHERE id = ?", driverId);
        }
    }

    @Transactional
    public void closeTripForBreakdown(int tripId, String reasonNote) {
        Integer driverId = null;
        try {
            driverId = jdbcTemplate.queryForObject("SELECT driver_id FROM trips WHERE id = ?", Integer.class, tripId);
        } catch (Exception ignored) {}

        String notePart = (reasonNote != null && !reasonNote.isBlank())
                ? "Breakdown: " + reasonNote.trim()
                : "Closed due to mid-trip breakdown";

        jdbcTemplate.update("""
            UPDATE trips
            SET status = 'completed',
                end_time = CURRENT_TIMESTAMP,
                broadcaster_session_id = NULL,
                notes = CASE
                    WHEN notes IS NULL OR TRIM(notes) = '' THEN ?
                    ELSE CONCAT(notes, ' | ', ?)
                END
            WHERE id = ? AND status = 'active'
        """, notePart, notePart, tripId);

        if (driverId != null) {
            jdbcTemplate.update("UPDATE drivers SET status = 'available' WHERE id = ? AND status = 'on_trip'", driverId);
        }
    }

    public List<Trip> findActiveTripsForSchoolAndPu() {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.status = 'active' AND (r.category IN ('school', 'pu') OR b.category IN ('school', 'pu'))
            ORDER BY t.start_time DESC
        """;
        return jdbcTemplate.query(sql, tripRowMapper);
    }

    public List<Trip> findTripHistoryForSchoolAndPu(int limit) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE r.category IN ('school', 'pu') OR b.category IN ('school', 'pu')
            ORDER BY t.start_time DESC
            LIMIT ?
        """;
        return jdbcTemplate.query(sql, tripRowMapper, limit);
    }

    public List<Trip> findTodaysTripsForSchoolAndPu() {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE DATE(t.start_time) = CURDATE()
              AND (r.category IN ('school', 'pu') OR b.category IN ('school', 'pu'))
            ORDER BY t.start_time DESC
        """;
        return jdbcTemplate.query(sql, tripRowMapper);
    }

    public int countActiveTrips() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trips WHERE status = 'active'", Integer.class);
        return count != null ? count : 0;
    }

    public int countCompletedTrips() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trips WHERE status = 'completed'", Integer.class);
        return count != null ? count : 0;
    }

    public int countTotalTrips() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trips", Integer.class);
        return count != null ? count : 0;
    }

    public List<Trip> findAllTripsForReport() {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            ORDER BY t.start_time DESC
        """;
        return jdbcTemplate.query(sql, tripRowMapper);
    }

    public List<Trip> findTripHistory(int limit) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            ORDER BY t.start_time DESC
            LIMIT ?
        """;
        return jdbcTemplate.query(sql, tripRowMapper, limit);
    }

    public List<Trip> findRecentCompletedTrips(int limit) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.status = 'completed'
            ORDER BY COALESCE(t.end_time, t.start_time) DESC, t.id DESC
            LIMIT ?
        """;
        return jdbcTemplate.query(sql, tripRowMapper, limit);
    }

    public List<Trip> findTripHistoryByDriver(int driverId, int limit) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.driver_id = ?
            ORDER BY t.start_time DESC
            LIMIT ?
        """;
        return jdbcTemplate.query(sql, tripRowMapper, driverId, limit);
    }

    public void updateLastGpsUpdate(int tripId) {
        try {
            jdbcTemplate.update("UPDATE trips SET last_gps_update = CURRENT_TIMESTAMP WHERE id = ?", tripId);
        } catch (Exception ignored) {}
    }

    public void updateDynamicRouteState(int tripId, String activeRouteGeometry, int routeVersion,
                                        String deviationStatus, int consecutiveOff, int consecutiveOn,
                                        Integer nextRequiredStopId, String rerouteReason, boolean updateReroutedAt) {
        if (updateReroutedAt) {
            jdbcTemplate.update("""
                UPDATE trips
                SET active_route_geometry = ?, route_version = ?, route_deviation_status = ?,
                    consecutive_off_route = ?, consecutive_on_route = ?,
                    next_required_stop_id = ?, reroute_reason = ?, rerouted_at = CURRENT_TIMESTAMP,
                    last_gps_update = CURRENT_TIMESTAMP
                WHERE id = ?
            """, activeRouteGeometry, routeVersion, deviationStatus,
                    consecutiveOff, consecutiveOn, nextRequiredStopId, rerouteReason, tripId);
        } else {
            jdbcTemplate.update("""
                UPDATE trips
                SET active_route_geometry = ?, route_version = ?, route_deviation_status = ?,
                    consecutive_off_route = ?, consecutive_on_route = ?,
                    next_required_stop_id = ?, reroute_reason = ?,
                    last_gps_update = CURRENT_TIMESTAMP
                WHERE id = ?
            """, activeRouteGeometry, routeVersion, deviationStatus,
                    consecutiveOff, consecutiveOn, nextRequiredStopId, rerouteReason, tripId);
        }
    }

    public void adminOverrideNextStop(int tripId, int nextStopId) {
        jdbcTemplate.update("""
            UPDATE trips
            SET next_required_stop_id = ?, reroute_reason = 'Updated by Admin stop override'
            WHERE id = ? AND status = 'active'
        """, nextStopId, tripId);
    }

    public void recordRouteChange(int tripId, int routeVersion, String eventType, String reason,
                                  java.math.BigDecimal busLat, java.math.BigDecimal busLon,
                                  Integer nextStopId, Double roadDistanceKm) {
        try {
            jdbcTemplate.update("""
                INSERT INTO trip_route_changes
                    (trip_id, route_version, event_type, reason, bus_lat, bus_lon, next_stop_id, road_distance_km)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """, tripId, routeVersion, eventType, reason, busLat, busLon, nextStopId,
                    roadDistanceKm != null ? java.math.BigDecimal.valueOf(roadDistanceKm) : null);
        } catch (Exception ignored) {}
    }

    public List<java.util.Map<String, Object>> findRouteChangesByTripId(int tripId) {
        try {
            return jdbcTemplate.queryForList("""
                SELECT rc.id, rc.trip_id, rc.route_version, rc.event_type, rc.reason,
                       rc.bus_lat, rc.bus_lon, rc.next_stop_id, bs.stop_name AS next_stop_name,
                       rc.road_distance_km, rc.created_at
                FROM trip_route_changes rc
                LEFT JOIN bus_stops bs ON rc.next_stop_id = bs.id
                WHERE rc.trip_id = ?
                ORDER BY rc.id DESC
                LIMIT 20
            """, tripId);
        } catch (Exception e) {
            return List.of();
        }
    }
}
