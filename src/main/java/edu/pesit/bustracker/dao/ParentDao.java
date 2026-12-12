package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.Parent;
import edu.pesit.bustracker.model.ParentStudentMap;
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
public class ParentDao {

    private final JdbcTemplate jdbcTemplate;

    public ParentDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Parent> parentRowMapper = (rs, rowNum) -> {
        Parent p = new Parent();
        p.setId(rs.getInt("id"));
        p.setUserId(rs.getInt("user_id"));
        p.setPhone(rs.getString("phone"));
        p.setAddress(rs.getString("address"));
        if (rs.getTimestamp("created_at") != null) {
            p.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        p.setUsername(rs.getString("username"));
        p.setFullName(rs.getString("full_name"));
        p.setEmail(rs.getString("email"));
        p.setIsActive(rs.getBoolean("is_active"));
        return p;
    };

    private final RowMapper<ParentStudentMap> mapRowMapper = (rs, rowNum) -> {
        ParentStudentMap m = new ParentStudentMap();
        m.setId(rs.getInt("id"));
        m.setParentId(rs.getInt("parent_id"));
        m.setStudentId(rs.getInt("student_id"));
        m.setRelationship(rs.getString("relationship"));
        m.setAssignedBusId(rs.getObject("assigned_bus_id", Integer.class));
        m.setAssignedRouteId(rs.getObject("assigned_route_id", Integer.class));
        m.setPickupStopId(rs.getObject("pickup_stop_id", Integer.class));
        m.setDropStopId(rs.getObject("drop_stop_id", Integer.class));
        m.setPickupTime(rs.getString("pickup_time"));
        m.setDropTime(rs.getString("drop_time"));
        if (rs.getTimestamp("created_at") != null) {
            m.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }

        m.setStudentName(rs.getString("student_name"));
        m.setStudentRollNumber(rs.getString("student_roll_number"));
        m.setStudentCategory(rs.getString("student_category"));
        m.setStudentGrade(rs.getString("student_grade"));
        m.setStudentSection(rs.getString("student_section"));
        m.setStudentPhone(rs.getString("student_phone"));

        m.setBusNumber(rs.getString("bus_number"));
        m.setBusName(rs.getString("bus_name"));
        m.setBusCategory(rs.getString("bus_category"));
        m.setRouteName(rs.getString("route_name"));
        m.setPickupStopName(rs.getString("pickup_stop_name"));
        m.setPickupStopLat(rs.getBigDecimal("pickup_stop_lat"));
        m.setPickupStopLon(rs.getBigDecimal("pickup_stop_lon"));
        m.setDropStopName(rs.getString("drop_stop_name"));
        m.setDropStopLat(rs.getBigDecimal("drop_stop_lat"));
        m.setDropStopLon(rs.getBigDecimal("drop_stop_lon"));

        try {
            m.setDriverName(rs.getString("driver_name"));
            m.setDriverPhone(rs.getString("driver_phone"));
        } catch (Exception ignored) {}

        int tripId = rs.getInt("active_trip_id");
        if (!rs.wasNull()) {
            m.setActiveTripId(tripId);
            m.setIsTripActive(true);
        } else {
            m.setIsTripActive(false);
        }

        return m;
    };

    public Parent findByUserId(Integer userId) {
        String sql = """
            SELECT p.*, u.username, u.full_name, u.email, u.is_active
            FROM parents p
            JOIN users u ON p.user_id = u.id
            WHERE p.user_id = ?
        """;
        try {
            Parent p = jdbcTemplate.queryForObject(sql, parentRowMapper, userId);
            if (p != null) {
                p.setChildren(findChildrenByParentId(p.getId()));
            }
            return p;
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Parent findById(Integer id) {
        String sql = """
            SELECT p.*, u.username, u.full_name, u.email, u.is_active
            FROM parents p
            JOIN users u ON p.user_id = u.id
            WHERE p.id = ?
        """;
        try {
            Parent p = jdbcTemplate.queryForObject(sql, parentRowMapper, id);
            if (p != null) {
                p.setChildren(findChildrenByParentId(p.getId()));
            }
            return p;
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public List<Parent> findAllParents() {
        String sql = """
            SELECT p.*, u.username, u.full_name, u.email, u.is_active
            FROM parents p
            JOIN users u ON p.user_id = u.id
            ORDER BY u.full_name ASC
        """;
        List<Parent> parents = jdbcTemplate.query(sql, parentRowMapper);
        for (Parent p : parents) {
            p.setChildren(findChildrenByParentId(p.getId()));
        }
        return parents;
    }

    public List<ParentStudentMap> findChildrenByParentId(int parentId) {
        String sql = """
            SELECT
                m.id, m.parent_id, m.student_id, m.relationship,
                COALESCE(r.assigned_bus_id, s.assigned_bus_id, m.assigned_bus_id) AS assigned_bus_id,
                COALESCE(m.assigned_route_id, s.assigned_route_id) AS assigned_route_id,
                COALESCE(m.pickup_stop_id, s.pickup_stop_id) AS pickup_stop_id,
                COALESCE(m.drop_stop_id, s.drop_stop_id) AS drop_stop_id,
                COALESCE(m.pickup_time, s.pickup_time) AS pickup_time,
                COALESCE(m.drop_time, s.drop_time) AS drop_time,
                m.created_at,
                su.full_name AS student_name,
                s.roll_number AS student_roll_number,
                s.category AS student_category,
                s.grade_or_class AS student_grade,
                s.section AS student_section,
                s.phone AS student_phone,
                b.bus_number,
                b.bus_name,
                b.category AS bus_category,
                r.route_name,
                pstop.stop_name AS pickup_stop_name,
                pstop.latitude AS pickup_stop_lat,
                pstop.longitude AS pickup_stop_lon,
                dstop.stop_name AS drop_stop_name,
                dstop.latitude AS drop_stop_lat,
                dstop.longitude AS drop_stop_lon,
                t.id AS active_trip_id,
                COALESCE(du.full_name, rdu.full_name) AS driver_name,
                COALESCE(d.phone, rd.phone) AS driver_phone
            FROM parent_student_map m
            JOIN students s ON m.student_id = s.id
            JOIN users su ON s.user_id = su.id
            LEFT JOIN routes r ON COALESCE(m.assigned_route_id, s.assigned_route_id) = r.id
            LEFT JOIN buses b ON COALESCE(r.assigned_bus_id, s.assigned_bus_id, m.assigned_bus_id) = b.id
            LEFT JOIN bus_stops pstop ON COALESCE(m.pickup_stop_id, s.pickup_stop_id) = pstop.id
            LEFT JOIN bus_stops dstop ON COALESCE(m.drop_stop_id, s.drop_stop_id) = dstop.id
            LEFT JOIN trips t ON b.id = t.bus_id AND t.status = 'active'
            LEFT JOIN drivers d ON t.driver_id = d.id
            LEFT JOIN users du ON d.user_id = du.id
            LEFT JOIN drivers rd ON r.assigned_driver_id = rd.id
            LEFT JOIN users rdu ON rd.user_id = rdu.id
            WHERE m.parent_id = ?
            ORDER BY m.id ASC
        """;
        return jdbcTemplate.query(sql, mapRowMapper, parentId);
    }

    public ParentStudentMap findMapById(int mapId) {
        String sql = """
            SELECT
                m.id, m.parent_id, m.student_id, m.relationship,
                COALESCE(r.assigned_bus_id, s.assigned_bus_id, m.assigned_bus_id) AS assigned_bus_id,
                COALESCE(m.assigned_route_id, s.assigned_route_id) AS assigned_route_id,
                COALESCE(m.pickup_stop_id, s.pickup_stop_id) AS pickup_stop_id,
                COALESCE(m.drop_stop_id, s.drop_stop_id) AS drop_stop_id,
                COALESCE(m.pickup_time, s.pickup_time) AS pickup_time,
                COALESCE(m.drop_time, s.drop_time) AS drop_time,
                m.created_at,
                su.full_name AS student_name,
                s.roll_number AS student_roll_number,
                s.category AS student_category,
                s.grade_or_class AS student_grade,
                s.section AS student_section,
                s.phone AS student_phone,
                b.bus_number,
                b.bus_name,
                b.category AS bus_category,
                r.route_name,
                pstop.stop_name AS pickup_stop_name,
                pstop.latitude AS pickup_stop_lat,
                pstop.longitude AS pickup_stop_lon,
                dstop.stop_name AS drop_stop_name,
                dstop.latitude AS drop_stop_lat,
                dstop.longitude AS drop_stop_lon,
                t.id AS active_trip_id,
                COALESCE(du.full_name, rdu.full_name) AS driver_name,
                COALESCE(d.phone, rd.phone) AS driver_phone
            FROM parent_student_map m
            JOIN students s ON m.student_id = s.id
            JOIN users su ON s.user_id = su.id
            LEFT JOIN routes r ON COALESCE(m.assigned_route_id, s.assigned_route_id) = r.id
            LEFT JOIN buses b ON COALESCE(r.assigned_bus_id, s.assigned_bus_id, m.assigned_bus_id) = b.id
            LEFT JOIN bus_stops pstop ON COALESCE(m.pickup_stop_id, s.pickup_stop_id) = pstop.id
            LEFT JOIN bus_stops dstop ON COALESCE(m.drop_stop_id, s.drop_stop_id) = dstop.id
            LEFT JOIN trips t ON b.id = t.bus_id AND t.status = 'active'
            LEFT JOIN drivers d ON t.driver_id = d.id
            LEFT JOIN users du ON d.user_id = du.id
            LEFT JOIN drivers rd ON r.assigned_driver_id = rd.id
            LEFT JOIN users rdu ON rd.user_id = rdu.id
            WHERE m.id = ?
        """;
        try {
            return jdbcTemplate.queryForObject(sql, mapRowMapper, mapId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    @Transactional
    public Parent createParent(String username, String email, String passwordHash, String fullName, String phone, String address) {
        String userSql = "INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'parent')";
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
            throw new RuntimeException("Failed to generate user ID for parent.");
        }
        int userId = userIdKey.intValue();

        String parentSql = "INSERT INTO parents (user_id, phone, address) VALUES (?, ?, ?)";
        KeyHolder pKeyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(parentSql, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, userId);
            ps.setString(2, phone);
            ps.setString(3, address);
            return ps;
        }, pKeyHolder);

        Parent p = new Parent();
        p.setId(pKeyHolder.getKey() != null ? pKeyHolder.getKey().intValue() : 0);
        p.setUserId(userId);
        p.setUsername(username);
        p.setEmail(email);
        p.setFullName(fullName);
        p.setPhone(phone);
        p.setAddress(address);
        return p;
    }

    public void updateParent(int parentId, String fullName, String email, String phone, String address) {
        Integer userId = jdbcTemplate.queryForObject("SELECT user_id FROM parents WHERE id = ?", Integer.class, parentId);
        if (userId != null) {
            jdbcTemplate.update("UPDATE users SET full_name = ?, email = ? WHERE id = ?", fullName, email, userId);
            jdbcTemplate.update("UPDATE parents SET phone = ?, address = ? WHERE id = ?", phone, address, parentId);
        }
    }

    public void deleteParent(int parentId) {
        Integer userId = jdbcTemplate.queryForObject("SELECT user_id FROM parents WHERE id = ?", Integer.class, parentId);
        if (userId != null) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }
    }

    @Transactional
    public void linkChildToParent(int parentId, int studentId, String relationship,
                                  Integer busId, Integer routeId, Integer pickupStopId, Integer dropStopId,
                                  String pickupTime, String dropTime) {
        String pTime = (pickupTime != null && !pickupTime.isBlank()) ? pickupTime : "07:45 AM";
        String dTime = (dropTime != null && !dropTime.isBlank()) ? dropTime : "04:15 PM";
        String sql = """
            INSERT INTO parent_student_map
            (parent_id, student_id, relationship, assigned_bus_id, assigned_route_id, pickup_stop_id, drop_stop_id, pickup_time, drop_time)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        jdbcTemplate.update(sql, parentId, studentId, relationship, busId, routeId, pickupStopId, dropStopId, pTime, dTime);
        if (busId != null || routeId != null || pickupStopId != null || dropStopId != null) {
            jdbcTemplate.update("""
                UPDATE students
                SET assigned_bus_id = COALESCE(?, assigned_bus_id),
                    assigned_route_id = COALESCE(?, assigned_route_id),
                    pickup_stop_id = COALESCE(?, pickup_stop_id),
                    drop_stop_id = COALESCE(?, drop_stop_id),
                    pickup_time = COALESCE(?, pickup_time),
                    drop_time = COALESCE(?, drop_time)
                WHERE id = ?
            """, busId, routeId, pickupStopId, dropStopId, pTime, dTime, studentId);
        }
    }

    public ParentStudentMap findRawMapById(int mapId) {
        return findMapById(mapId);
    }

    public int countSchoolPuLinkedChildren() {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(DISTINCT m.student_id)
            FROM parent_student_map m
            JOIN students s ON m.student_id = s.id
            WHERE s.category IN ('school', 'pu')
        """, Integer.class);
        return count != null ? count : 0;
    }

    public int countSchoolPuParentsLinked() {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(DISTINCT m.parent_id)
            FROM parent_student_map m
            JOIN students s ON m.student_id = s.id
            WHERE s.category IN ('school', 'pu')
        """, Integer.class);
        return count != null ? count : 0;
    }

    public void updateParentStudentMap(int mapId, String relationship,
                                       Integer busId, Integer routeId, Integer pickupStopId, Integer dropStopId,
                                       String pickupTime, String dropTime) {
        String sql = """
            UPDATE parent_student_map
            SET relationship = ?, assigned_bus_id = ?, assigned_route_id = ?,
                pickup_stop_id = ?, drop_stop_id = ?, pickup_time = ?, drop_time = ?
            WHERE id = ?
        """;
        jdbcTemplate.update(sql, relationship, busId, routeId, pickupStopId, dropStopId, pickupTime, dropTime, mapId);
    }

    public void deleteParentStudentMap(int mapId) {
        jdbcTemplate.update("DELETE FROM parent_student_map WHERE id = ?", mapId);
    }

    public int countParents() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM parents", Integer.class);
        return count != null ? count : 0;
    }
}
