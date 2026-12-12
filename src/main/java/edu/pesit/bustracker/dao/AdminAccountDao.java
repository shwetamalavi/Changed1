package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.AdminAccount;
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
import java.util.Locale;

@Repository
public class AdminAccountDao {

    private final JdbcTemplate jdbcTemplate;

    public AdminAccountDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<AdminAccount> rowMapper = (rs, rowNum) -> {
        AdminAccount a = new AdminAccount();
        a.setAdminId(rs.getInt("admin_id"));
        int uid = rs.getInt("user_id");
        a.setUserId(rs.wasNull() ? null : uid);
        try { a.setUsername(rs.getString("username")); } catch (Exception ignored) {}
        a.setName(rs.getString("name"));
        a.setEmail(rs.getString("email"));
        a.setPhone(rs.getString("phone"));
        a.setDepartment(rs.getString("department"));
        a.setPasswordHash(rs.getString("password_hash"));
        a.setRole(rs.getString("role"));
        a.setApprovalStatus(rs.getString("approval_status"));
        if (rs.getTimestamp("created_date") != null) {
            a.setCreatedDate(rs.getTimestamp("created_date").toLocalDateTime());
        }
        int appBy = rs.getInt("approved_by");
        a.setApprovedBy(rs.wasNull() ? null : appBy);
        try { a.setApprovedByName(rs.getString("approved_by_name")); } catch (Exception ignored) {}
        if (rs.getTimestamp("approved_date") != null) {
            a.setApprovedDate(rs.getTimestamp("approved_date").toLocalDateTime());
        }
        a.setActiveStatus(rs.getBoolean("active_status"));
        return a;
    };

    private static final String BASE_SELECT = """
        SELECT a.*, u.username, app.name AS approved_by_name
        FROM admins a
        LEFT JOIN users u ON a.user_id = u.id
        LEFT JOIN admins app ON a.approved_by = app.admin_id
    """;

    public AdminAccount findById(int adminId) {
        try {
            return jdbcTemplate.queryForObject(BASE_SELECT + " WHERE a.admin_id = ?", rowMapper, adminId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public AdminAccount findByUserId(int userId) {
        try {
            return jdbcTemplate.queryForObject(BASE_SELECT + " WHERE a.user_id = ?", rowMapper, userId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public AdminAccount findByEmailOrUsername(String identifier) {
        if (identifier == null || identifier.isBlank()) return null;
        String clean = identifier.trim().toLowerCase(Locale.ROOT);
        try {
            return jdbcTemplate.queryForObject(
                    BASE_SELECT + " WHERE LOWER(a.email) = ? LIMIT 1",
                    rowMapper, clean);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public List<AdminAccount> findAllAdmins() {
        return jdbcTemplate.query(
                BASE_SELECT + " ORDER BY FIELD(a.approval_status, 'PENDING', 'APPROVED', 'REJECTED'), a.role DESC, a.admin_id DESC",
                rowMapper);
    }

    public List<AdminAccount> findPendingAdmins() {
        return jdbcTemplate.query(
                BASE_SELECT + " WHERE a.approval_status = 'PENDING' ORDER BY a.created_date ASC",
                rowMapper);
    }

    public boolean emailExists(String email) {
        if (email == null || email.isBlank()) return false;
        String norm = email.trim().toLowerCase(Locale.ROOT);
        Integer c1 = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM admins WHERE LOWER(email) = ?", Integer.class, norm);
        Integer c2 = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(email) = ?", Integer.class, norm);
        return (c1 != null && c1 > 0) || (c2 != null && c2 > 0);
    }

    public int countSuperAdmins() {
        Integer cnt = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM admins WHERE role = 'SUPER_ADMIN'", Integer.class);
        return cnt != null ? cnt : 0;
    }

    private String deriveUniqueAdminUsername(String email) {
        String base = email.trim().toLowerCase(Locale.ROOT).split("@")[0].replaceAll("[^a-z0-9_.-]", "");
        if (base.isEmpty()) base = "adm";
        if (!base.startsWith("adm")) base = "adm_" + base;
        if (base.length() > 40) base = base.substring(0, 40);
        String candidate = base;
        int suffix = 1;
        while (true) {
            Integer cnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE LOWER(username) = ?", Integer.class, candidate);
            if (cnt == null || cnt == 0) return candidate;
            candidate = base + "_" + suffix;
            suffix++;
        }
    }

    /**
     * Registers a new Admin with hardcoded role='ADMIN', approval_status='PENDING', active_status=FALSE.
     */
    @Transactional
    public AdminAccount registerPendingAdmin(String name, String email, String phone, String department, String passwordHash) {
        String cleanEmail = email.trim().toLowerCase(Locale.ROOT);
        String internalUsername = deriveUniqueAdminUsername(cleanEmail);

        String userSql = "INSERT INTO users (username, email, password_hash, full_name, role, is_active) VALUES (?, ?, ?, ?, 'admin', FALSE)";
        KeyHolder userKh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(userSql, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, internalUsername);
            ps.setString(2, cleanEmail);
            ps.setString(3, passwordHash);
            ps.setString(4, name.trim());
            return ps;
        }, userKh);
        int userId = userKh.getKey().intValue();

        String adminSql = """
            INSERT INTO admins
                (user_id, name, email, phone, department, password_hash, role, approval_status, active_status)
            VALUES (?, ?, ?, ?, ?, ?, 'ADMIN', 'PENDING', FALSE)
        """;
        KeyHolder admKh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(adminSql, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, userId);
            ps.setString(2, name.trim());
            ps.setString(3, cleanEmail);
            ps.setString(4, phone.trim());
            ps.setString(5, department.trim());
            ps.setString(6, passwordHash);
            return ps;
        }, admKh);

        return findById(admKh.getKey().intValue());
    }

    @Transactional
    public void approveAdmin(int targetAdminId, int superAdminId) {
        jdbcTemplate.update("""
            UPDATE admins
            SET approval_status = 'APPROVED', approved_by = ?, approved_date = NOW(), active_status = TRUE
            WHERE admin_id = ? AND role = 'ADMIN'
        """, superAdminId, targetAdminId);

        AdminAccount target = findById(targetAdminId);
        if (target != null && target.getUserId() != null) {
            jdbcTemplate.update("UPDATE users SET is_active = TRUE WHERE id = ?", target.getUserId());
        }
    }

    @Transactional
    public void rejectAdmin(int targetAdminId, int superAdminId) {
        jdbcTemplate.update("""
            UPDATE admins
            SET approval_status = 'REJECTED', approved_by = ?, approved_date = NOW(), active_status = FALSE
            WHERE admin_id = ? AND role = 'ADMIN'
        """, superAdminId, targetAdminId);

        AdminAccount target = findById(targetAdminId);
        if (target != null && target.getUserId() != null) {
            jdbcTemplate.update("UPDATE users SET is_active = FALSE WHERE id = ?", target.getUserId());
        }
    }

    @Transactional
    public void deactivateAdmin(int targetAdminId) {
        jdbcTemplate.update("""
            UPDATE admins
            SET active_status = FALSE
            WHERE admin_id = ? AND role = 'ADMIN'
        """, targetAdminId);

        AdminAccount target = findById(targetAdminId);
        if (target != null && target.getUserId() != null) {
            jdbcTemplate.update("UPDATE users SET is_active = FALSE WHERE id = ?", target.getUserId());
        }
    }

    @Transactional
    public void reactivateApprovedAdmin(int targetAdminId) {
        jdbcTemplate.update("""
            UPDATE admins
            SET active_status = TRUE
            WHERE admin_id = ? AND role = 'ADMIN' AND approval_status = 'APPROVED'
        """, targetAdminId);

        AdminAccount target = findById(targetAdminId);
        if (target != null && target.getUserId() != null) {
            jdbcTemplate.update("UPDATE users SET is_active = TRUE WHERE id = ?", target.getUserId());
        }
    }
}
