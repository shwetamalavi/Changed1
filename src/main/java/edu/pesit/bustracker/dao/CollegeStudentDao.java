package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.OfficialCollegeStudent;
import edu.pesit.bustracker.model.StudentRegistration;
import edu.pesit.bustracker.service.PasswordService;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Repository
public class CollegeStudentDao {

    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    public CollegeStudentDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<OfficialCollegeStudent> officialMapper = (rs, rowNum) -> {
        OfficialCollegeStudent o = new OfficialCollegeStudent();
        o.setId(rs.getInt("id"));
        o.setStudentId(rs.getString("student_id"));
        o.setUsn(rs.getString("usn"));
        o.setPendingUsn(rs.getString("pending_usn"));
        o.setFullName(rs.getString("full_name"));
        o.setDepartment(rs.getString("department"));
        o.setYearOfStudy(rs.getString("year_of_study"));
        o.setEmail(rs.getString("email"));
        o.setPhone(rs.getString("phone"));
        o.setPickupStop(rs.getString("pickup_stop"));
        o.setUsnVerificationStatus(rs.getString("usn_verification_status"));
        o.setRegistrationCompleted(rs.getBoolean("registration_completed"));
        o.setAdminVerificationCode(rs.getString("admin_verification_code"));
        if (rs.getTimestamp("created_at") != null) {
            o.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        if (rs.getTimestamp("updated_at") != null) {
            o.setUpdatedAt(rs.getTimestamp("updated_at").toLocalDateTime());
        }
        try {
            int regId = rs.getInt("registration_id");
            if (!rs.wasNull()) o.setRegistrationId(regId);
            o.setRegisteredUsername(rs.getString("registered_username"));
            if (rs.getTimestamp("registered_at") != null) {
                o.setRegisteredAt(rs.getTimestamp("registered_at").toLocalDateTime());
            }
        } catch (Exception ignored) {
        }
        return o;
    };

    private final RowMapper<StudentRegistration> registrationMapper = (rs, rowNum) -> {
        StudentRegistration r = new StudentRegistration();
        r.setId(rs.getInt("id"));
        r.setOfficialStudentId(rs.getInt("official_student_id"));
        r.setUserId(rs.getInt("user_id"));
        int spId = rs.getInt("student_profile_id");
        if (!rs.wasNull()) r.setStudentProfileId(spId);
        r.setRegisteredIdentifier(rs.getString("registered_identifier"));
        r.setStudentIdCode(rs.getString("student_id_code"));
        r.setUsn(rs.getString("usn"));
        r.setPendingUsn(rs.getString("pending_usn"));
        r.setFullName(rs.getString("full_name"));
        r.setDepartment(rs.getString("department"));
        r.setYearOfStudy(rs.getString("year_of_study"));
        r.setEmail(rs.getString("email"));
        r.setPhone(rs.getString("phone"));
        r.setPickupStop(rs.getString("pickup_stop"));
        r.setUsnVerificationStatus(rs.getString("usn_verification_status"));
        if (rs.getTimestamp("registered_at") != null) {
            r.setRegisteredAt(rs.getTimestamp("registered_at").toLocalDateTime());
        }
        if (rs.getTimestamp("usn_submitted_at") != null) {
            r.setUsnSubmittedAt(rs.getTimestamp("usn_submitted_at").toLocalDateTime());
        }
        try {
            r.setUsername(rs.getString("username"));
            r.setOfficialUsn(rs.getString("official_usn"));
        } catch (Exception ignored) {
        }
        return r;
    };

    private static final String SELECT_OFFICIAL_JOINED = """
        SELECT o.*,
               sr.id AS registration_id,
               sr.registered_at AS registered_at,
               u.username AS registered_username
        FROM official_college_students o
        LEFT JOIN student_registrations sr ON sr.official_student_id = o.id
        LEFT JOIN users u ON sr.user_id = u.id
    """;

    public List<OfficialCollegeStudent> findAll(String search, String statusFilter) {
        StringBuilder sql = new StringBuilder(SELECT_OFFICIAL_JOINED).append(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (search != null && !search.isBlank()) {
            String like = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
            sql.append("""
                AND (LOWER(o.full_name) LIKE ?
                     OR LOWER(COALESCE(o.usn, '')) LIKE ?
                     OR LOWER(o.student_id) LIKE ?
                     OR LOWER(o.email) LIKE ?
                     OR LOWER(o.department) LIKE ?)
            """);
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }

        if (statusFilter != null && !statusFilter.isBlank() && !"all".equalsIgnoreCase(statusFilter)) {
            switch (statusFilter.toLowerCase(Locale.ROOT)) {
                case "registered" -> sql.append(" AND o.registration_completed = TRUE ");
                case "not_registered" -> sql.append(" AND o.registration_completed = FALSE ");
                case "usn_pending" -> sql.append(" AND o.usn_verification_status = 'USN Pending' ");
                case "verified" -> sql.append(" AND o.usn_verification_status = 'Verified' ");
                default -> { }
            }
        }

        sql.append(" ORDER BY o.id DESC");
        return jdbcTemplate.query(sql.toString(), officialMapper, params.toArray());
    }

    public OfficialCollegeStudent findById(int id) {
        try {
            return jdbcTemplate.queryForObject(SELECT_OFFICIAL_JOINED + " WHERE o.id = ?", officialMapper, id);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public OfficialCollegeStudent findByIdentifier(String usnOrStudentId) {
        if (usnOrStudentId == null || usnOrStudentId.isBlank()) return null;
        String norm = usnOrStudentId.trim().toUpperCase(Locale.ROOT);
        try {
            return jdbcTemplate.queryForObject(
                    SELECT_OFFICIAL_JOINED + " WHERE UPPER(COALESCE(o.usn, '')) = ? OR UPPER(o.student_id) = ? LIMIT 1",
                    officialMapper, norm, norm);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public boolean existsUsnConflict(String usn, Integer excludeOfficialId) {
        if (usn == null || usn.isBlank()) return false;
        String clean = usn.trim().toUpperCase(Locale.ROOT);
        Integer cnt = (excludeOfficialId == null)
                ? jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE UPPER(COALESCE(usn, '')) = ?", Integer.class, clean)
                : jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE UPPER(COALESCE(usn, '')) = ? AND id <> ?", Integer.class, clean, excludeOfficialId);
        return cnt != null && cnt > 0;
    }

    public boolean existsEmailConflict(String email, Integer excludeOfficialId) {
        if (email == null || email.isBlank()) return false;
        String clean = email.trim().toLowerCase(Locale.ROOT);
        Integer cnt = (excludeOfficialId == null)
                ? jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE LOWER(email) = ?", Integer.class, clean)
                : jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE LOWER(email) = ? AND id <> ?", Integer.class, clean, excludeOfficialId);
        return cnt != null && cnt > 0;
    }

    public boolean existsStudentId(String studentId) {
        if (studentId == null || studentId.isBlank()) return false;
        Integer cnt = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE UPPER(student_id) = ?", Integer.class, studentId.trim().toUpperCase(Locale.ROOT));
        return cnt != null && cnt > 0;
    }

    public String generateUniqueStudentId(boolean pendingUsn) {
        String prefix = pendingUsn
                ? ("PESITM-TMP-" + Year.now().getValue() + "-")
                : "PESITM-STU-";
        Integer maxId = jdbcTemplate.queryForObject("SELECT COALESCE(MAX(id), 0) FROM official_college_students", Integer.class);
        int seq = (maxId != null ? maxId : 0) + 1;
        while (true) {
            String candidate = prefix + String.format("%04d", seq);
            if (!existsStudentId(candidate)) {
                return candidate;
            }
            seq++;
        }
    }

    public String generateVerificationPin() {
        return String.format("%06d", 100000 + secureRandom.nextInt(900000));
    }

    @Transactional
    public OfficialCollegeStudent createOfficialStudent(
            String fullName, String usn, String department, String yearOfStudy,
            String email, String phone, String pickupStop, String requestedStudentId) {

        String cleanUsn = (usn != null && !usn.isBlank()) ? usn.trim().toUpperCase(Locale.ROOT) : null;
        boolean isPending = (cleanUsn == null);
        String usnStatus = isPending ? "USN Pending" : "Verified";
        String studentId = (requestedStudentId != null && !requestedStudentId.isBlank() && !existsStudentId(requestedStudentId))
                ? requestedStudentId.trim().toUpperCase(Locale.ROOT)
                : generateUniqueStudentId(isPending);
        String adminPin = generateVerificationPin();

        String sql = """
            INSERT INTO official_college_students
                (student_id, usn, full_name, department, year_of_study, email, phone, pickup_stop, usn_verification_status, registration_completed, admin_verification_code)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE, ?)
        """;

        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, studentId);
            if (cleanUsn != null) ps.setString(2, cleanUsn);
            else ps.setNull(2, java.sql.Types.VARCHAR);
            ps.setString(3, fullName.trim());
            ps.setString(4, department.trim());
            ps.setString(5, yearOfStudy.trim());
            ps.setString(6, email.trim().toLowerCase(Locale.ROOT));
            ps.setString(7, phone.trim());
            ps.setString(8, (pickupStop != null && !pickupStop.isBlank()) ? pickupStop.trim() : null);
            ps.setString(9, usnStatus);
            ps.setString(10, adminPin);
            return ps;
        }, kh);

        Number k = kh.getKey();
        return k != null ? findById(k.intValue()) : null;
    }

    @Transactional
    public void updateOfficialStudent(int id, String fullName, String usn, String department,
                                      String yearOfStudy, String email, String phone, String pickupStop) {
        String cleanUsn = (usn != null && !usn.isBlank()) ? usn.trim().toUpperCase(Locale.ROOT) : null;
        String usnStatus = (cleanUsn == null) ? "USN Pending" : "Verified";
        String cleanEmail = email.trim().toLowerCase(Locale.ROOT);
        String cleanStop = (pickupStop != null && !pickupStop.isBlank()) ? pickupStop.trim() : null;

        jdbcTemplate.update("""
            UPDATE official_college_students
            SET full_name = ?, usn = ?, pending_usn = CASE WHEN ? IS NOT NULL THEN NULL ELSE pending_usn END,
                department = ?, year_of_study = ?, email = ?, phone = ?, pickup_stop = ?,
                usn_verification_status = ?
            WHERE id = ?
        """, fullName.trim(), cleanUsn, cleanUsn, department.trim(), yearOfStudy.trim(),
                cleanEmail, phone.trim(), cleanStop, usnStatus, id);

        // Keep linked registration, student profile, and user account synchronized if registered
        StudentRegistration reg = findRegistrationByOfficialId(id);
        if (reg != null) {
            jdbcTemplate.update("""
                UPDATE student_registrations
                SET full_name = ?, usn = ?, pending_usn = CASE WHEN ? IS NOT NULL THEN NULL ELSE pending_usn END,
                    department = ?, year_of_study = ?, email = ?, phone = ?, pickup_stop = ?,
                    usn_verification_status = ?
                WHERE id = ?
            """, fullName.trim(), cleanUsn, cleanUsn, department.trim(), yearOfStudy.trim(),
                    cleanEmail, phone.trim(), cleanStop, usnStatus, reg.getId());

            jdbcTemplate.update("UPDATE users SET full_name = ?, email = ? WHERE id = ?",
                    fullName.trim(), cleanEmail, reg.getUserId());

            if (reg.getStudentProfileId() != null) {
                String rollVal = cleanUsn != null ? cleanUsn : reg.getStudentIdCode();
                jdbcTemplate.update("UPDATE students SET roll_number = ?, department = ?, phone = ? WHERE id = ?",
                        rollVal, department.trim(), phone.trim(), reg.getStudentProfileId());
            }
        }
    }

    @Transactional
    public void deleteOfficialStudent(int id) {
        StudentRegistration reg = findRegistrationByOfficialId(id);
        jdbcTemplate.update("DELETE FROM official_college_students WHERE id = ?", id);
        if (reg != null && reg.getUserId() != null) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", reg.getUserId());
        }
    }

    public String regenerateVerificationPin(int officialId) {
        String pin = generateVerificationPin();
        jdbcTemplate.update("UPDATE official_college_students SET admin_verification_code = ? WHERE id = ?", pin, officialId);
        return pin;
    }

    public void saveOtp(int officialStudentId, String otpHash, LocalDateTime expiresAt) {
        jdbcTemplate.update("UPDATE student_verification_otps SET used = TRUE WHERE official_student_id = ? AND used = FALSE", officialStudentId);
        jdbcTemplate.update("INSERT INTO student_verification_otps (official_student_id, otp_hash, expires_at, used) VALUES (?, ?, ?, FALSE)",
                officialStudentId, otpHash, Timestamp.valueOf(expiresAt));
    }

    @Transactional
    public boolean verifyAndConsumeOtp(int officialStudentId, String rawOtp, PasswordService passwordService) {
        if (rawOtp == null || rawOtp.isBlank()) return false;
        String cleanOtp = rawOtp.trim();

        // Check active OTP records first
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT id, otp_hash FROM student_verification_otps
            WHERE official_student_id = ? AND used = FALSE AND expires_at >= NOW()
            ORDER BY id DESC LIMIT 3
        """, officialStudentId);

        for (Map<String, Object> row : rows) {
            String hash = String.valueOf(row.get("otp_hash"));
            if (passwordService.matches(cleanOtp, hash)) {
                jdbcTemplate.update("UPDATE student_verification_otps SET used = TRUE WHERE id = ?", row.get("id"));
                return true;
            }
        }

        // Also allow Admin-approved verification PIN on official record
        OfficialCollegeStudent official = findById(officialStudentId);
        if (official != null && official.getAdminVerificationCode() != null
                && official.getAdminVerificationCode().trim().equals(cleanOtp)) {
            jdbcTemplate.update("UPDATE student_verification_otps SET used = TRUE WHERE official_student_id = ?", officialStudentId);
            return true;
        }
        return false;
    }

    public boolean usernameExists(String username) {
        if (username == null || username.isBlank()) return false;
        Integer cnt = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(username) = ?", Integer.class, username.trim().toLowerCase(Locale.ROOT));
        return cnt != null && cnt > 0;
    }

    public boolean userEmailExists(String email) {
        if (email == null || email.isBlank()) return false;
        Integer cnt = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(email) = ?", Integer.class, email.trim().toLowerCase(Locale.ROOT));
        return cnt != null && cnt > 0;
    }

    public String deriveUniqueUsername(String preferredUsername, OfficialCollegeStudent official) {
        String base = (preferredUsername != null && !preferredUsername.isBlank())
                ? preferredUsername.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "")
                : ((official.getUsn() != null && !official.getUsn().isBlank())
                        ? official.getUsn().toLowerCase(Locale.ROOT)
                        : official.getStudentId().toLowerCase(Locale.ROOT).replace("-", "_"));
        if (base.isEmpty()) base = "student" + official.getId();
        if (base.length() > 40) base = base.substring(0, 40);

        String candidate = base;
        int suffix = 1;
        while (usernameExists(candidate)) {
            candidate = base + "_" + suffix;
            suffix++;
        }
        return candidate;
    }

    @Transactional
    public StudentRegistration completeStudentRegistration(
            int officialStudentId, String registeredIdentifier, String username, String passwordHash) {

        OfficialCollegeStudent official = findById(officialStudentId);
        if (official == null) {
            throw new IllegalStateException("Official student record not found.");
        }
        if (Boolean.TRUE.equals(official.getRegistrationCompleted()) || findRegistrationByOfficialId(officialStudentId) != null) {
            throw new IllegalStateException("This student has already completed registration.");
        }

        // 1. Create login account in users
        KeyHolder userKh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'student')",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, username);
            ps.setString(2, official.getEmail());
            ps.setString(3, passwordHash);
            ps.setString(4, official.getFullName());
            return ps;
        }, userKh);
        int userId = userKh.getKey().intValue();

        // 2. Create compatible row in students table (preserving student portal compatibility)
        String rollOrTempId = (official.getUsn() != null && !official.getUsn().isBlank())
                ? official.getUsn()
                : official.getStudentId();
        KeyHolder stuKh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO students (user_id, roll_number, department, phone, category, grade_or_class) VALUES (?, ?, ?, ?, 'college', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, userId);
            ps.setString(2, rollOrTempId);
            ps.setString(3, official.getDepartment());
            ps.setString(4, official.getPhone());
            ps.setString(5, official.getYearOfStudy());
            return ps;
        }, stuKh);
        int studentProfileId = stuKh.getKey().intValue();

        // 3. Create Student Registration record linked by official_student_id, user_id & student_profile_id
        String usnStatus = (official.getUsn() != null && !official.getUsn().isBlank()) ? "Verified" : "USN Pending";
        KeyHolder regKh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                INSERT INTO student_registrations
                    (official_student_id, user_id, student_profile_id, registered_identifier, student_id_code,
                     usn, full_name, department, year_of_study, email, phone, pickup_stop, usn_verification_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, official.getId());
            ps.setInt(2, userId);
            ps.setInt(3, studentProfileId);
            ps.setString(4, registeredIdentifier);
            ps.setString(5, official.getStudentId());
            if (official.getUsn() != null) ps.setString(6, official.getUsn());
            else ps.setNull(6, java.sql.Types.VARCHAR);
            ps.setString(7, official.getFullName());
            ps.setString(8, official.getDepartment());
            ps.setString(9, official.getYearOfStudy());
            ps.setString(10, official.getEmail());
            ps.setString(11, official.getPhone());
            ps.setString(12, official.getPickupStop());
            ps.setString(13, usnStatus);
            return ps;
        }, regKh);

        // 4. Mark official student record as registered
        jdbcTemplate.update("UPDATE official_college_students SET registration_completed = TRUE WHERE id = ?", official.getId());

        return findRegistrationById(regKh.getKey().intValue());
    }

    private static final String SELECT_REGISTRATION_JOINED = """
        SELECT sr.*, u.username AS username, o.usn AS official_usn
        FROM student_registrations sr
        JOIN users u ON sr.user_id = u.id
        JOIN official_college_students o ON sr.official_student_id = o.id
    """;

    public StudentRegistration findRegistrationById(int regId) {
        try {
            return jdbcTemplate.queryForObject(SELECT_REGISTRATION_JOINED + " WHERE sr.id = ?", registrationMapper, regId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public StudentRegistration findRegistrationByUserId(int userId) {
        try {
            return jdbcTemplate.queryForObject(SELECT_REGISTRATION_JOINED + " WHERE sr.user_id = ?", registrationMapper, userId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public StudentRegistration findRegistrationByOfficialId(int officialStudentId) {
        try {
            return jdbcTemplate.queryForObject(SELECT_REGISTRATION_JOINED + " WHERE sr.official_student_id = ?", registrationMapper, officialStudentId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    @Transactional
    public void verifyAndMarkUsnVerified(int officialStudentId, String verifiedUsn) {
        String clean = verifiedUsn.trim().toUpperCase(Locale.ROOT);
        jdbcTemplate.update("""
            UPDATE official_college_students
            SET usn = ?, pending_usn = NULL, usn_verification_status = 'Verified'
            WHERE id = ?
        """, clean, officialStudentId);

        StudentRegistration reg = findRegistrationByOfficialId(officialStudentId);
        if (reg != null) {
            jdbcTemplate.update("""
                UPDATE student_registrations
                SET usn = ?, pending_usn = NULL, usn_verification_status = 'Verified', usn_submitted_at = COALESCE(usn_submitted_at, NOW())
                WHERE id = ?
            """, clean, reg.getId());
            if (reg.getStudentProfileId() != null) {
                jdbcTemplate.update("UPDATE students SET roll_number = ? WHERE id = ?", clean, reg.getStudentProfileId());
            }
        }
    }

    @Transactional
    public void recordPendingUsnSubmission(int officialStudentId, String submittedUsn) {
        String clean = submittedUsn.trim().toUpperCase(Locale.ROOT);
        jdbcTemplate.update("UPDATE official_college_students SET pending_usn = ? WHERE id = ?", clean, officialStudentId);
        jdbcTemplate.update("UPDATE student_registrations SET pending_usn = ?, usn_submitted_at = NOW() WHERE official_student_id = ?",
                clean, officialStudentId);
    }

    public Map<String, Object> getSummaryCounts() {
        Integer total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students", Integer.class);
        Integer registered = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE registration_completed = TRUE", Integer.class);
        Integer notRegistered = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE registration_completed = FALSE", Integer.class);
        Integer usnPending = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students WHERE usn_verification_status = 'USN Pending'", Integer.class);
        return Map.of(
                "total", total != null ? total : 0,
                "registered", registered != null ? registered : 0,
                "not_registered", notRegistered != null ? notRegistered : 0,
                "usn_pending", usnPending != null ? usnPending : 0
        );
    }
}
