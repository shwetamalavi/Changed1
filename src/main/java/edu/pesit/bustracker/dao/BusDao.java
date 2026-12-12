package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.Bus;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class BusDao {

    private final JdbcTemplate jdbcTemplate;

    public BusDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Bus> busRowMapper = (rs, rowNum) -> {
        Bus b = new Bus();
        b.setId(rs.getInt("id"));
        b.setBusNumber(rs.getString("bus_number"));
        b.setBusName(rs.getString("bus_name"));
        b.setCapacity(rs.getInt("capacity"));
        b.setStatus(rs.getString("status"));
        try {
            String cat = rs.getString("category");
            if (cat != null) b.setCategory(cat);
        } catch (Exception ignored) {}
        if (rs.getTimestamp("created_at") != null) {
            b.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }

        // Assigned Route details
        try {
            int arId = rs.getInt("assigned_route_id");
            if (!rs.wasNull()) b.setAssignedRouteId(arId);
            String arName = rs.getString("assigned_route_name");
            if (arName != null) b.setAssignedRouteName(arName);
        } catch (Exception ignored) {}

        // Active trip details (LEFT JOIN)
        int tripId = rs.getInt("active_trip_id");
        if (!rs.wasNull()) {
            b.setActiveTripId(tripId);
            b.setActiveDriverId(rs.getInt("active_driver_id"));
            b.setActiveRouteId(rs.getInt("active_route_id"));
            b.setActiveRouteName(rs.getString("active_route_name"));
            b.setActiveDriverName(rs.getString("active_driver_name"));
            b.setActiveDriverPhone(rs.getString("active_driver_phone"));
        }
        return b;
    };

    public List<Bus> findAllBuses(String statusFilter) {
        StringBuilder sql = new StringBuilder("""
            SELECT
                b.id, b.bus_number, b.bus_name, b.capacity, b.status, b.created_at,
                b.assigned_route_id,
                ar.route_name AS assigned_route_name,
                t.id AS active_trip_id,
                t.driver_id AS active_driver_id,
                t.route_id AS active_route_id,
                r.route_name AS active_route_name,
                u.full_name AS active_driver_name,
                d.phone AS active_driver_phone
            FROM buses b
            LEFT JOIN routes ar ON b.assigned_route_id = ar.id
            LEFT JOIN trips t ON b.id = t.bus_id AND t.status = 'active'
            LEFT JOIN routes r ON t.route_id = r.id
            LEFT JOIN drivers d ON t.driver_id = d.id
            LEFT JOIN users u ON d.user_id = u.id
        """);

        if (statusFilter != null && !statusFilter.isBlank()) {
            sql.append(" WHERE b.status = ?");
            sql.append(" ORDER BY b.bus_number ASC");
            return jdbcTemplate.query(sql.toString(), busRowMapper, statusFilter);
        }

        sql.append(" ORDER BY b.bus_number ASC");
        return jdbcTemplate.query(sql.toString(), busRowMapper);
    }

    public Bus findById(Integer id) {
        String sql = """
            SELECT
                b.id, b.bus_number, b.bus_name, b.capacity, b.status, b.category, b.created_at,
                b.assigned_route_id,
                ar.route_name AS assigned_route_name,
                t.id AS active_trip_id,
                t.driver_id AS active_driver_id,
                t.route_id AS active_route_id,
                r.route_name AS active_route_name,
                u.full_name AS active_driver_name,
                d.phone AS active_driver_phone
            FROM buses b
            LEFT JOIN routes ar ON b.assigned_route_id = ar.id
            LEFT JOIN trips t ON b.id = t.bus_id AND t.status = 'active'
            LEFT JOIN routes r ON t.route_id = r.id
            LEFT JOIN drivers d ON t.driver_id = d.id
            LEFT JOIN users u ON d.user_id = u.id
            WHERE b.id = ?
        """;
        try {
            return jdbcTemplate.queryForObject(sql, busRowMapper, id);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public void createBus(String busNumber, String busName, int capacity, String status) {
        createBus(busNumber, busName, capacity, status, "college");
    }

    public void createBus(String busNumber, String busName, int capacity, String status, String category) {
        String sql = "INSERT INTO buses (bus_number, bus_name, capacity, status, category) VALUES (?, ?, ?, ?, ?)";
        jdbcTemplate.update(sql, busNumber, busName, capacity, status, (category != null ? category.toLowerCase() : "college"));
    }

    public void updateBus(int id, String busNumber, String busName, int capacity, String status) {
        String sql = "UPDATE buses SET bus_number = ?, bus_name = ?, capacity = ? WHERE id = ?";
        jdbcTemplate.update(sql, busNumber, busName, capacity, id);
    }

    public void updateBus(int id, String busNumber, String busName, int capacity, String status, String category) {
        String sql = "UPDATE buses SET bus_number = ?, bus_name = ?, capacity = ?, status = ?, category = ? WHERE id = ?";
        jdbcTemplate.update(sql, busNumber, busName, capacity, status, (category != null ? category.toLowerCase() : "college"), id);
    }

    public List<Bus> findBusesForSchoolAndPu(String statusFilter) {
        StringBuilder sql = new StringBuilder("""
            SELECT
                b.id, b.bus_number, b.bus_name, b.capacity, b.status, b.category, b.assigned_route_id, b.created_at,
                ar.route_name AS assigned_route_name,
                t.id AS active_trip_id,
                t.driver_id AS active_driver_id,
                t.route_id AS active_route_id,
                r.route_name AS active_route_name,
                u.full_name AS active_driver_name,
                d.phone AS active_driver_phone
            FROM buses b
            LEFT JOIN routes ar ON b.assigned_route_id = ar.id
            LEFT JOIN trips t ON b.id = t.bus_id AND t.status = 'active'
            LEFT JOIN routes r ON t.route_id = r.id
            LEFT JOIN drivers d ON t.driver_id = d.id
            LEFT JOIN users u ON d.user_id = u.id
            WHERE b.category IN ('school', 'pu')
        """);

        if (statusFilter != null && !statusFilter.isBlank()) {
            sql.append(" AND b.status = ?");
            sql.append(" ORDER BY b.bus_number ASC");
            return jdbcTemplate.query(sql.toString(), busRowMapper, statusFilter);
        }

        sql.append(" ORDER BY b.bus_number ASC");
        return jdbcTemplate.query(sql.toString(), busRowMapper);
    }

    public int countSchoolAndPuBuses() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM buses WHERE category IN ('school', 'pu')", Integer.class);
        return count != null ? count : 0;
    }

    public void deleteBus(int id) {
        jdbcTemplate.update("DELETE FROM buses WHERE id = ?", id);
    }

    public int countTotalBuses() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM buses", Integer.class);
        return count != null ? count : 0;
    }

    public int countActiveBuses() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM buses WHERE status = 'active'", Integer.class);
        return count != null ? count : 0;
    }

    public int countInactiveBuses() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM buses WHERE status != 'active'", Integer.class);
        return count != null ? count : 0;
    }
}
