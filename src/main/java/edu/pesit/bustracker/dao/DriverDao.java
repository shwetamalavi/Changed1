package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.Driver;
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
public class DriverDao {

    private final JdbcTemplate jdbcTemplate;

    public DriverDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Driver> driverRowMapper = (rs, rowNum) -> {
        Driver d = new Driver();
        d.setId(rs.getInt("id"));
        d.setUserId(rs.getInt("user_id"));
        d.setLicenseNumber(rs.getString("license_number"));
        d.setPhone(rs.getString("phone"));
        d.setExperienceYears(rs.getInt("experience_years"));
        d.setStatus(rs.getString("status"));
        try {
            String cat = rs.getString("category");
            if (cat != null) d.setCategory(cat);
        } catch (Exception ignored) {}
        if (rs.getTimestamp("created_at") != null) {
            d.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        d.setUsername(rs.getString("username"));
        d.setFullName(rs.getString("full_name"));
        d.setEmail(rs.getString("email"));

        try {
            int bId = rs.getInt("assigned_bus_id");
            if (!rs.wasNull()) d.setAssignedBusId(bId);
        } catch (Exception ignored) {}
        try {
            String bNum = rs.getString("assigned_bus_number");
            if (bNum != null) d.setAssignedBusNumber(bNum);
        } catch (Exception ignored) {}
        try {
            String bName = rs.getString("assigned_bus_name");
            if (bName != null) d.setAssignedBusName(bName);
        } catch (Exception ignored) {}
        try {
            int bCap = rs.getInt("assigned_bus_capacity");
            if (!rs.wasNull()) d.setAssignedBusCapacity(bCap);
        } catch (Exception ignored) {}
        try {
            int rId = rs.getInt("assigned_route_id");
            if (!rs.wasNull()) d.setAssignedRouteId(rId);
        } catch (Exception ignored) {}
        try {
            String rName = rs.getString("assigned_route_name");
            if (rName != null) d.setAssignedRouteName(rName);
        } catch (Exception ignored) {}
        try {
            String sp = rs.getString("assigned_starting_point");
            if (sp != null) d.setAssignedStartingPoint(sp);
        } catch (Exception ignored) {}
        try {
            String dest = rs.getString("assigned_destination");
            if (dest != null) d.setAssignedDestination(dest);
        } catch (Exception ignored) {}
        try {
            String dep = rs.getString("assigned_departure_time");
            if (dep != null) d.setAssignedDepartureTime(dep);
        } catch (Exception ignored) {}
        try {
            String arr = rs.getString("assigned_arrival_time");
            if (arr != null) d.setAssignedArrivalTime(arr);
        } catch (Exception ignored) {}

        return d;
    };

    private static final String BASE_DRIVER_QUERY = """
        SELECT d.id, d.user_id, d.license_number, d.phone, d.experience_years, d.status, d.category, d.created_at,
               r.id AS assigned_route_id,
               r.assigned_bus_id AS assigned_bus_id,
               u.username, u.full_name, u.email,
               b.bus_number AS assigned_bus_number,
               b.bus_name AS assigned_bus_name,
               b.capacity AS assigned_bus_capacity,
               r.route_name AS assigned_route_name,
               r.starting_point AS assigned_starting_point,
               r.destination AS assigned_destination,
               r.departure_time AS assigned_departure_time,
               r.estimated_arrival_time AS assigned_arrival_time
        FROM drivers d
        JOIN users u ON d.user_id = u.id
        LEFT JOIN routes r ON r.id = (
            SELECT r2.id FROM routes r2
            WHERE r2.assigned_driver_id = d.id
            ORDER BY r2.id DESC LIMIT 1
        )
        LEFT JOIN buses b ON r.assigned_bus_id = b.id
    """;

    public List<Driver> findAllDrivers() {
        String sql = BASE_DRIVER_QUERY + " ORDER BY u.full_name ASC";
        return jdbcTemplate.query(sql, driverRowMapper);
    }

    public Driver findById(Integer id) {
        String sql = BASE_DRIVER_QUERY + " WHERE d.id = ?";
        try {
            return jdbcTemplate.queryForObject(sql, driverRowMapper, id);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Driver findByUserId(Integer userId) {
        String sql = BASE_DRIVER_QUERY + " WHERE d.user_id = ?";
        try {
            return jdbcTemplate.queryForObject(sql, driverRowMapper, userId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public static String normalizeIndianPhoneLast10(String phone) {
        if (phone == null) return "";
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() > 10) {
            digits = digits.substring(digits.length() - 10);
        }
        return digits;
    }

    private static String normalizeName(String name) {
        return name == null ? "" : name.trim().replaceAll("\\s+", " ").toLowerCase();
    }

    public Driver findActiveDriverByNameAndPhone(String fullName, String phoneInput) {
        String targetName = normalizeName(fullName);
        String targetPhone10 = normalizeIndianPhoneLast10(phoneInput);
        if (targetName.isEmpty() || targetPhone10.length() != 10) {
            return null;
        }
        String sql = BASE_DRIVER_QUERY + " WHERE u.is_active = TRUE";
        List<Driver> allActive = jdbcTemplate.query(sql, driverRowMapper);
        for (Driver d : allActive) {
            if ("inactive".equalsIgnoreCase(d.getStatus())) {
                continue;
            }
            if (normalizeName(d.getFullName()).equals(targetName)
                    && normalizeIndianPhoneLast10(d.getPhone()).equals(targetPhone10)) {
                return d;
            }
        }
        return null;
    }

    public String generateUniqueDriverUsername(String fullName, String phone) {
        String phone10 = normalizeIndianPhoneLast10(phone);
        String base = !phone10.isEmpty()
                ? "drv_" + phone10
                : "drv_" + normalizeName(fullName).replaceAll("[^a-z0-9]", "");
        if (base.equals("drv_")) {
            base = "drv_user";
        }
        if (base.length() > 40) {
            base = base.substring(0, 40);
        }
        String candidate = base;
        int suffix = 1;
        while (true) {
            Integer cnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE LOWER(username) = ?", Integer.class, candidate.toLowerCase());
            if (cnt == null || cnt == 0) {
                return candidate;
            }
            candidate = base + "_" + suffix;
            suffix++;
        }
    }

    @Transactional
    public void createDriver(String username, String email, String passwordHash, String fullName,
                             String licenseNumber, String phone, int experienceYears, String status) {
        createDriver(username, email, passwordHash, fullName, licenseNumber, phone, experienceYears, status, "college");
    }

    @Transactional
    public void createDriver(String username, String email, String passwordHash, String fullName,
                             String licenseNumber, String phone, int experienceYears, String status, String category) {
        String userSql = "INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'driver')";
        KeyHolder keyHolder = new GeneratedKeyHolder();

        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(userSql, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, username);
            ps.setString(2, email);
            ps.setString(3, passwordHash);
            ps.setString(4, fullName);
            return ps;
        }, keyHolder);

        Number userIdKey = keyHolder.getKey();
        if (userIdKey == null) {
            throw new RuntimeException("Failed to generate user ID for driver.");
        }
        int userId = userIdKey.intValue();

        String cat = (category != null && !category.isBlank()) ? category.trim().toLowerCase() : "college";
        String driverSql = "INSERT INTO drivers (user_id, license_number, phone, experience_years, status, category) VALUES (?, ?, ?, ?, ?, ?)";
        jdbcTemplate.update(driverSql, userId, licenseNumber, phone, experienceYears, status, cat);
    }

    public List<Driver> findDriversForSchoolAndPu() {
        String sql = BASE_DRIVER_QUERY + " WHERE d.category IN ('school', 'pu') ORDER BY u.full_name ASC";
        return jdbcTemplate.query(sql, driverRowMapper);
    }

    public int countSchoolAndPuDrivers() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM drivers WHERE category IN ('school', 'pu')", Integer.class);
        return count != null ? count : 0;
    }

    public void updateDriver(int driverId, String fullName, String email, String licenseNumber, String phone, int experienceYears, String status) {
        Driver d = findById(driverId);
        if (d != null) {
            jdbcTemplate.update("UPDATE users SET full_name = ?, email = ? WHERE id = ?", fullName, email, d.getUserId());
            jdbcTemplate.update("UPDATE drivers SET license_number = ?, phone = ?, experience_years = ?, status = ? WHERE id = ?",
                    licenseNumber, phone, experienceYears, status, driverId);
        }
    }

    public void updateDriver(int driverId, String fullName, String email, String licenseNumber, String phone, int experienceYears, String status, String category) {
        Driver d = findById(driverId);
        if (d != null) {
            jdbcTemplate.update("UPDATE users SET full_name = ?, email = ? WHERE id = ?", fullName, email, d.getUserId());
            String cat = (category != null && !category.isBlank()) ? category.trim().toLowerCase() : d.getCategory();
            jdbcTemplate.update("UPDATE drivers SET license_number = ?, phone = ?, experience_years = ?, status = ?, category = ? WHERE id = ?",
                    licenseNumber, phone, experienceYears, status, cat, driverId);
        }
    }

    public void toggleDriverStatus(int driverId) {
        Driver d = findById(driverId);
        if (d != null) {
            String newStatus = "inactive".equalsIgnoreCase(d.getStatus()) ? "available" : "inactive";
            jdbcTemplate.update("UPDATE drivers SET status = ? WHERE id = ?", newStatus, driverId);
        }
    }

    public void updateDriverStatus(int driverId, String status) {
        jdbcTemplate.update("UPDATE drivers SET status = ? WHERE id = ?", status, driverId);
    }

    @Transactional
    public void unassignDriver(int driverId) {
        jdbcTemplate.update("UPDATE routes SET assigned_driver_id = NULL WHERE assigned_driver_id = ?", driverId);
        jdbcTemplate.update("UPDATE drivers SET assigned_route_id = NULL, assigned_bus_id = NULL WHERE id = ?", driverId);
    }

    public void deleteDriver(int driverId) {
        // Deleting user cascades to driver
        Driver d = findById(driverId);
        if (d != null) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", d.getUserId());
        }
    }

    public int countTotalDrivers() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM drivers", Integer.class);
        return count != null ? count : 0;
    }

    public int countAvailableDrivers() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM drivers WHERE status = 'available'", Integer.class);
        return count != null ? count : 0;
    }
}
