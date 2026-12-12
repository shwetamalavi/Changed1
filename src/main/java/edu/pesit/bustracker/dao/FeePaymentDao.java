package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.FeePayment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;

@Repository
public class FeePaymentDao {

    private final JdbcTemplate jdbcTemplate;

    public FeePaymentDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<FeePayment> rowMapper = (rs, rowNum) -> {
        FeePayment p = new FeePayment();
        p.setId(rs.getInt("id"));
        int uid = rs.getInt("user_id");
        p.setUserId(rs.wasNull() ? null : uid);
        p.setStudentName(rs.getString("student_name"));
        try { p.setStudentEmail(rs.getString("student_email")); } catch (Exception ignored) {}
        p.setUsn(rs.getString("usn"));
        p.setDepartment(rs.getString("department"));
        p.setStudyYear(rs.getString("study_year"));
        p.setSection(rs.getString("section"));
        p.setSemester(rs.getString("semester"));
        p.setContactPhone(rs.getString("contact_phone"));
        p.setUtrNumber(rs.getString("utr_number"));
        p.setRecipientEmail(rs.getString("recipient_email"));
        p.setRecipientContactPerson(rs.getString("recipient_contact_person"));
        p.setEmailSubject(rs.getString("email_subject"));
        p.setReceiptFilename(rs.getString("receipt_filename"));
        p.setReceiptOriginalName(rs.getString("receipt_original_name"));
        p.setEmailDeliveryStatus(rs.getString("email_delivery_status"));
        if (rs.getTimestamp("submitted_at") != null) {
            p.setSubmittedAt(rs.getTimestamp("submitted_at").toLocalDateTime());
        }
        return p;
    };

    public FeePayment save(FeePayment p) {
        String sql = """
            INSERT INTO student_fee_payments
                (user_id, student_name, student_email, usn, department, study_year, section, semester,
                 contact_phone, utr_number, recipient_email, recipient_contact_person,
                 email_subject, receipt_filename, receipt_original_name, email_delivery_status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            if (p.getUserId() != null) ps.setInt(1, p.getUserId());
            else ps.setNull(1, Types.INTEGER);
            ps.setString(2, p.getStudentName());
            ps.setString(3, p.getStudentEmail());
            ps.setString(4, p.getUsn());
            ps.setString(5, p.getDepartment());
            ps.setString(6, p.getStudyYear());
            ps.setString(7, p.getSection());
            ps.setString(8, p.getSemester());
            ps.setString(9, p.getContactPhone());
            ps.setString(10, p.getUtrNumber());
            ps.setString(11, p.getRecipientEmail());
            ps.setString(12, p.getRecipientContactPerson());
            ps.setString(13, p.getEmailSubject());
            ps.setString(14, p.getReceiptFilename());
            ps.setString(15, p.getReceiptOriginalName());
            ps.setString(16, p.getEmailDeliveryStatus());
            return ps;
        }, kh);
        if (kh.getKey() != null) {
            p.setId(kh.getKey().intValue());
        }
        return p;
    }

    public List<FeePayment> findByUserId(int userId) {
        return jdbcTemplate.query(
                "SELECT * FROM student_fee_payments WHERE user_id = ? ORDER BY id DESC LIMIT 20",
                rowMapper, userId);
    }

    public List<FeePayment> findRecentAll() {
        return jdbcTemplate.query(
                "SELECT * FROM student_fee_payments ORDER BY id DESC LIMIT 50",
                rowMapper);
    }

    public FeePayment findById(int id) {
        List<FeePayment> list = jdbcTemplate.query(
                "SELECT * FROM student_fee_payments WHERE id = ?", rowMapper, id);
        return list.isEmpty() ? null : list.get(0);
    }

    public void updateDeliveryStatus(int id, String status) {
        jdbcTemplate.update(
                "UPDATE student_fee_payments SET email_delivery_status = ? WHERE id = ?",
                status, id);
    }
}
