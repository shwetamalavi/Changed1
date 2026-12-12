package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.BusLocation;
import edu.pesit.bustracker.service.HaversineService;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Repository
public class LocationDao {

    private final JdbcTemplate jdbcTemplate;
    private final HaversineService haversineService;
    private final RowMapper<BusLocation> locationRowMapper;

    public LocationDao(JdbcTemplate jdbcTemplate, HaversineService haversineService) {
        this.jdbcTemplate = jdbcTemplate;
        this.haversineService = haversineService;
        this.locationRowMapper = (rs, rowNum) -> {
            BusLocation loc = new BusLocation();
            loc.setId(rs.getInt("id"));
            loc.setTripId(rs.getInt("trip_id"));
            loc.setBusId(rs.getInt("bus_id"));
            loc.setLatitude(rs.getBigDecimal("latitude"));
            loc.setLongitude(rs.getBigDecimal("longitude"));
            try {
                loc.setAccuracy(rs.getBigDecimal("accuracy"));
            } catch (Exception ignored) {}
            loc.setSpeed(rs.getBigDecimal("speed"));
            loc.setHeading(rs.getBigDecimal("heading"));
            Long fixMs = null;
            try {
                Object fixObj = rs.getObject("fix_timestamp_ms");
                if (fixObj instanceof Number) {
                    fixMs = ((Number) fixObj).longValue();
                }
            } catch (java.sql.SQLException ignored) {}
            if (fixMs != null && fixMs > 0L) {
                loc.setFixTimestampMs(fixMs);
            }
            if (rs.getTimestamp("timestamp") != null) {
                LocalDateTime ts = rs.getTimestamp("timestamp").toLocalDateTime();
                loc.setTimestamp(ts);
                LocalDateTime effectiveTime = (fixMs != null && fixMs > 0L)
                        ? LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(fixMs), java.time.ZoneId.systemDefault())
                        : ts;
                loc.setTimeAgo(haversineService.formatTimeAgo(effectiveTime));
                loc.setIsStale(haversineService.isLocationStale(effectiveTime));
            } else if (fixMs != null && fixMs > 0L) {
                LocalDateTime effectiveTime = LocalDateTime.ofInstant(
                        java.time.Instant.ofEpochMilli(fixMs), java.time.ZoneId.systemDefault());
                loc.setTimestamp(effectiveTime);
                loc.setTimeAgo(haversineService.formatTimeAgo(effectiveTime));
                loc.setIsStale(haversineService.isLocationStale(effectiveTime));
            }

            loc.setRouteId(rs.getInt("route_id"));
            loc.setRouteName(rs.getString("route_name"));
            loc.setDriverName(rs.getString("driver_name"));
            loc.setDriverPhone(rs.getString("driver_phone"));
            return loc;
        };
    }

    public void recordLocation(int tripId, int busId, BigDecimal lat, BigDecimal lon, BigDecimal speed, BigDecimal heading) {
        recordLocation(tripId, busId, lat, lon, null, speed, heading, System.currentTimeMillis());
    }

    public void recordLocation(int tripId, int busId, BigDecimal lat, BigDecimal lon, BigDecimal accuracy, BigDecimal speed, BigDecimal heading) {
        recordLocation(tripId, busId, lat, lon, accuracy, speed, heading, System.currentTimeMillis());
    }

    public void recordLocation(int tripId, int busId, BigDecimal lat, BigDecimal lon, BigDecimal accuracy, BigDecimal speed, BigDecimal heading, Long fixTimestampMs) {
        long effectiveFixMs = (fixTimestampMs != null && fixTimestampMs > 0L) ? fixTimestampMs : System.currentTimeMillis();
        try {
            String sql = "INSERT INTO bus_locations (trip_id, bus_id, latitude, longitude, accuracy, speed, heading, fix_timestamp_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
            jdbcTemplate.update(sql, tripId, busId, lat, lon, accuracy, speed, heading, effectiveFixMs);
        } catch (Exception e) {
            try {
                // Fallback if fix_timestamp_ms column was not added yet
                String sql = "INSERT INTO bus_locations (trip_id, bus_id, latitude, longitude, accuracy, speed, heading) VALUES (?, ?, ?, ?, ?, ?, ?)";
                jdbcTemplate.update(sql, tripId, busId, lat, lon, accuracy, speed, heading);
            } catch (Exception e2) {
                // Fallback if accuracy column was not added yet
                String sql = "INSERT INTO bus_locations (trip_id, bus_id, latitude, longitude, speed, heading) VALUES (?, ?, ?, ?, ?, ?)";
                jdbcTemplate.update(sql, tripId, busId, lat, lon, speed, heading);
            }
        }
    }

    public BusLocation findLatestLocationByBusId(int busId) {
        String sql = """
            SELECT l.*, t.route_id, r.route_name, u.full_name AS driver_name, d.phone AS driver_phone
            FROM bus_locations l
            JOIN trips t ON l.trip_id = t.id
            JOIN routes r ON t.route_id = r.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            WHERE l.bus_id = ? AND t.status = 'active'
            ORDER BY l.timestamp DESC, l.id DESC LIMIT 1
        """;
        try {
            return jdbcTemplate.queryForObject(sql, locationRowMapper, busId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public BusLocation findLatestLocationByTripId(int tripId, int busId) {
        String sql = """
            SELECT l.*, t.route_id, r.route_name, u.full_name AS driver_name, d.phone AS driver_phone
            FROM bus_locations l
            JOIN trips t ON l.trip_id = t.id
            JOIN routes r ON t.route_id = r.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            WHERE l.trip_id = ? AND l.bus_id = ? AND t.status = 'active'
            ORDER BY l.timestamp DESC, l.id DESC LIMIT 1
        """;
        try {
            return jdbcTemplate.queryForObject(sql, locationRowMapper, tripId, busId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }
}
