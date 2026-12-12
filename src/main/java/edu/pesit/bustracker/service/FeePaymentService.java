package edu.pesit.bustracker.service;

import edu.pesit.bustracker.dao.FeePaymentDao;
import edu.pesit.bustracker.model.FeePayment;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

@Service
public class FeePaymentService {

    public record DepartmentMailContact(String canonicalDept, String email, String contactPerson) {}

    private record SmtpConfig(String host, int port, String username, String password) {
        boolean isConfigured() {
            return host != null && !host.isBlank()
                    && username != null && !username.isBlank()
                    && password != null && !password.isBlank();
        }
    }

    private static final Path RECEIPT_DIR = Paths.get("uploads", "fee-receipts");
    private static final Path MAIL_ENV_FILE = Paths.get(".transitx_mail.env");
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".webp", ".pdf");

    private final FeePaymentDao feePaymentDao;
    private final JavaMailSender springMailSender;

    @Value("${spring.mail.host:}")
    private String mailHost;

    @Value("${spring.mail.port:587}")
    private int mailPort;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    public FeePaymentService(FeePaymentDao feePaymentDao,
                             @Autowired(required = false) JavaMailSender springMailSender) {
        this.feePaymentDao = feePaymentDao;
        this.springMailSender = springMailSender;
    }

    /**
     * Exact PESITM branch-wise department accounts email mapping.
     */
    public DepartmentMailContact resolveDepartmentContact(String rawDept) {
        String norm = rawDept == null ? "" : rawDept.trim().toUpperCase(Locale.ROOT);
        norm = norm.replaceAll("\\s+", " ");

        if (norm.contains("CSE(DS)") || norm.contains("CSE (DS)") || norm.equals("CSD") || norm.contains("DATA SCIENCE")) {
            return new DepartmentMailContact(rawDept.trim(), "pesitmac3@pestrust.edu.in", "Mrs. Shruthi");
        }
        if (norm.equals("CSE") || norm.contains("COMPUTER SCIENCE")) {
            return new DepartmentMailContact(rawDept.trim(), "yhsahana2006@gmail.com", "CSE Department Accounts");
        }
        if (norm.equals("ECE") || norm.contains("ELECTRONICS")) {
            return new DepartmentMailContact(rawDept.trim(), "pesitmac1@pestrust.edu.in", "Mr. Ravi Kumar");
        }
        if (norm.equals("ISE") || norm.contains("INFORMATION SCIENCE")
                || norm.equals("EEE") || norm.contains("ELECTRICAL")
                || norm.equals("CV") || norm.contains("CIVIL")) {
            return new DepartmentMailContact(rawDept.trim(), "pesitmac2@pestrust.edu.in", "Mrs. Manjula");
        }
        if (norm.contains("AI&ML") || norm.contains("AIML") || norm.contains("AI & ML")
                || norm.equals("CE") || norm.equals("ME") || norm.contains("MECHANICAL")) {
            return new DepartmentMailContact(rawDept.trim(), "pesitmac4@pestrust.edu.in", "Mrs. Rekha");
        }
        if (norm.equals("MBA") || norm.equals("MCA")) {
            return new DepartmentMailContact(rawDept.trim(), "pesitmac5@pestrust.edu.in", "Ms. Keerthi");
        }
        return null;
    }

    private SmtpConfig loadEffectiveSmtpConfig() {
        String host = mailHost != null ? mailHost.trim() : "";
        int port = mailPort > 0 ? mailPort : 587;
        String user = mailUsername != null ? mailUsername.trim() : "";
        String pass = mailPassword != null ? mailPassword.trim() : "";

        String envHost = firstNonBlank(System.getenv("MAIL_HOST"), System.getenv("SPRING_MAIL_HOST"));
        String envPort = firstNonBlank(System.getenv("MAIL_PORT"), System.getenv("SPRING_MAIL_PORT"));
        String envUser = firstNonBlank(System.getenv("MAIL_USERNAME"), System.getenv("SPRING_MAIL_USERNAME"));
        String envPass = firstNonBlank(System.getenv("MAIL_PASSWORD"), System.getenv("SPRING_MAIL_PASSWORD"));
        if (!envHost.isEmpty()) host = envHost;
        if (!envPort.isEmpty()) {
            try { port = Integer.parseInt(envPort); } catch (NumberFormatException ignored) {}
        }
        if (!envUser.isEmpty()) user = envUser;
        if (!envPass.isEmpty()) pass = envPass;

        if (Files.exists(MAIL_ENV_FILE)) {
            try {
                for (String line : Files.readAllLines(MAIL_ENV_FILE, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) continue;
                    int eq = trimmed.indexOf('=');
                    String k = trimmed.substring(0, eq).trim();
                    String v = trimmed.substring(eq + 1).trim();
                    switch (k) {
                        case "MAIL_HOST" -> { if (!v.isEmpty()) host = v; }
                        case "MAIL_PORT" -> {
                            try { port = Integer.parseInt(v); } catch (NumberFormatException ignored) {}
                        }
                        case "MAIL_USERNAME" -> { if (!v.isEmpty()) user = v; }
                        case "MAIL_PASSWORD" -> { if (!v.isEmpty()) pass = v; }
                        default -> {}
                    }
                }
            } catch (IOException ignored) {}
        }
        if (host.isEmpty() && !user.isEmpty() && user.toLowerCase(Locale.ROOT).endsWith("@gmail.com")) {
            host = "smtp.gmail.com";
        }
        return new SmtpConfig(host, port, user, pass);
    }

    private JavaMailSender buildActiveSender(SmtpConfig cfg) {
        if (cfg.isConfigured()) {
            JavaMailSenderImpl impl = new JavaMailSenderImpl();
            impl.setHost(cfg.host());
            impl.setPort(cfg.port());
            impl.setUsername(cfg.username());
            impl.setPassword(cfg.password());
            impl.setDefaultEncoding(StandardCharsets.UTF_8.name());

            Properties props = impl.getJavaMailProperties();
            props.put("mail.transport.protocol", "smtp");
            props.put("mail.smtp.auth", "true");
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
            props.put("mail.smtp.ssl.trust", cfg.host());
            props.put("mail.smtp.connectiontimeout", "8000");
            props.put("mail.smtp.timeout", "8000");
            props.put("mail.smtp.writetimeout", "8000");
            return impl;
        }
        if (springMailSender != null && mailHost != null && !mailHost.isBlank()) {
            return springMailSender;
        }
        return null;
    }

    public Map<String, Object> getMailConfigStatus() {
        SmtpConfig cfg = loadEffectiveSmtpConfig();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("configured", cfg.isConfigured());
        m.put("host", cfg.host().isEmpty() ? "smtp.gmail.com" : cfg.host());
        m.put("port", cfg.port());
        m.put("username", cfg.username());
        return m;
    }

    public Map<String, Object> saveAndVerifyMailConfig(String host, Integer port, String username, String password, boolean sendTest, String testRecipient) {
        String cleanHost = trim(host).isEmpty() ? "smtp.gmail.com" : trim(host);
        int cleanPort = (port != null && port > 0) ? port : 587;
        String cleanUser = trim(username);
        String cleanPass = trim(password).replaceAll("\\s+", "");

        if (cleanPass.isEmpty()) {
            SmtpConfig prev = loadEffectiveSmtpConfig();
            if (!prev.password().isEmpty()) {
                cleanPass = prev.password();
            }
        }

        if (cleanUser.isEmpty() || cleanPass.isEmpty()) {
            return Map.of("success", false, "error", "Sender Email and Gmail App Password are required.");
        }

        String content = String.join("\n",
                "MAIL_HOST=" + cleanHost,
                "MAIL_PORT=" + cleanPort,
                "MAIL_USERNAME=" + cleanUser,
                "MAIL_PASSWORD=" + cleanPass
        ) + "\n";
        try {
            Files.writeString(MAIL_ENV_FILE, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return Map.of("success", false, "error", "Failed to save mail config: " + e.getMessage());
        }

        if (!sendTest) {
            return Map.of("success", true, "message", "SMTP mail configuration saved for " + cleanUser + ".");
        }

        String target = trim(testRecipient).isEmpty() ? "yhsahana2006@gmail.com" : trim(testRecipient);
        try {
            SmtpConfig cfg = loadEffectiveSmtpConfig();
            JavaMailSender sender = buildActiveSender(cfg);
            if (sender == null) {
                return Map.of("success", false, "error", "Failed to initialize SMTP sender.");
            }
            MimeMessage mime = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, false, StandardCharsets.UTF_8.name());
            helper.setFrom(cfg.username());
            helper.setTo(target);
            helper.setSubject("TRANSITX SMTP Verification Test");
            helper.setText("TRANSITX Fee Payment email delivery is active and working.", false);
            sender.send(mime);
            return Map.of("success", true, "message", "SMTP verified! Test email sent successfully to " + target + ".");
        } catch (Exception ex) {
            return Map.of("success", false, "error", "SMTP saved, but test send failed: " + ex.getMessage());
        }
    }

    public Map<String, Object> submitFeePayment(Integer userId,
                                              String studentName,
                                              String studentEmail,
                                              String usn,
                                              String department,
                                              String studyYear,
                                              String section,
                                              String semester,
                                              String contactPhone,
                                              String utrNumber,
                                              MultipartFile receiptFile) throws IOException {
        String cleanName = trim(studentName);
        String cleanStudentEmail = trim(studentEmail).toLowerCase(Locale.ROOT);
        String cleanUsn = trim(usn).toUpperCase(Locale.ROOT);
        String cleanDept = trim(department);
        String cleanYear = trim(studyYear);
        String cleanSection = trim(section).toUpperCase(Locale.ROOT);
        String cleanSem = trim(semester);
        String cleanPhone = trim(contactPhone);
        String cleanUtr = trim(utrNumber);

        if (cleanName.isEmpty() || cleanStudentEmail.isEmpty() || cleanUsn.isEmpty() || cleanDept.isEmpty()
                || cleanYear.isEmpty() || cleanSection.isEmpty() || cleanSem.isEmpty()) {
            return Map.of("success", false, "error", "Please fill Name, Student Mail ID, USN, Department, Year, Section, and Semester.");
        }
        if (!cleanStudentEmail.contains("@") || !cleanStudentEmail.contains(".")) {
            return Map.of("success", false, "error", "Please enter a valid Student Mail ID.");
        }

        DepartmentMailContact target = resolveDepartmentContact(cleanDept);
        if (target == null) {
            return Map.of("success", false, "error", "Unrecognized department. Please select your PESITM branch from the list.");
        }

        if (receiptFile == null || receiptFile.isEmpty()) {
            return Map.of("success", false, "error", "Please upload your fee payment screenshot or receipt file.");
        }

        String origName = receiptFile.getOriginalFilename() != null ? receiptFile.getOriginalFilename().trim() : "receipt.png";
        String ext = extractAllowedExtension(origName);
        if (ext == null) {
            return Map.of("success", false, "error", "Only PNG, JPG, JPEG, WEBP images or PDF files are allowed.");
        }

        Files.createDirectories(RECEIPT_DIR);
        String safeStoredName = UUID.randomUUID().toString().replace("-", "") + ext;
        Path destPath = RECEIPT_DIR.resolve(safeStoredName).normalize();
        receiptFile.transferTo(destPath);

        String subject = String.format("College Fee Payment Receipt - %s (%s)%s",
                cleanName, cleanUsn, cleanPhone.isEmpty() ? "" : " - " + cleanPhone);

        String body = buildEmailBody(cleanName, cleanStudentEmail, cleanUsn, target.canonicalDept(), cleanYear,
                cleanSection, cleanSem, cleanPhone, cleanUtr, origName);

        SmtpConfig cfg = loadEffectiveSmtpConfig();
        JavaMailSender activeSender = buildActiveSender(cfg);
        String deliveryStatus;
        String smtpError = "";
        if (activeSender != null) {
            try {
                MimeMessage mime = activeSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
                if (!cfg.username().isBlank()) {
                    helper.setFrom(cfg.username());
                }
                helper.setTo(target.email());
                helper.setReplyTo(cleanStudentEmail);
                helper.setSubject(subject);
                helper.setText(body, false);
                helper.addAttachment(origName, new FileSystemResource(destPath.toFile()));
                activeSender.send(mime);
                deliveryStatus = "SENT_VIA_SMTP";
            } catch (Exception ex) {
                smtpError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                System.err.println("[FeePayment SMTP send failed]: " + smtpError);
                deliveryStatus = "SMTP_SEND_FAILED";
            }
        } else {
            deliveryStatus = "SMTP_NOT_CONFIGURED";
            System.out.printf("[FeePayment Saved - SMTP not configured] From: %s -> To: %s (%s) | Subject: %s | File: %s%n",
                    cleanStudentEmail, target.email(), target.contactPerson(), subject, safeStoredName);
        }

        FeePayment entity = new FeePayment();
        entity.setUserId(userId);
        entity.setStudentName(cleanName);
        entity.setStudentEmail(cleanStudentEmail);
        entity.setUsn(cleanUsn);
        entity.setDepartment(target.canonicalDept());
        entity.setStudyYear(cleanYear);
        entity.setSection(cleanSection);
        entity.setSemester(cleanSem);
        entity.setContactPhone(cleanPhone);
        entity.setUtrNumber(cleanUtr);
        entity.setRecipientEmail(target.email());
        entity.setRecipientContactPerson(target.contactPerson());
        entity.setEmailSubject(subject);
        entity.setReceiptFilename(safeStoredName);
        entity.setReceiptOriginalName(origName);
        entity.setEmailDeliveryStatus(deliveryStatus);
        feePaymentDao.save(entity);

        String mailBodyWithNote = body + "\n\n(Attach screenshot file: " + origName + ")";
        String mailtoUrl = String.format("mailto:%s?subject=%s&body=%s",
                target.email(),
                urlEnc(subject),
                urlEnc(mailBodyWithNote));
        String gmailComposeUrl = String.format("https://mail.google.com/mail/?view=cm&fs=1&to=%s&su=%s&body=%s",
                urlEnc(target.email()),
                urlEnc(subject),
                urlEnc(mailBodyWithNote));

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("success", true);
        resp.put("payment_id", entity.getId());
        resp.put("student_email", cleanStudentEmail);
        resp.put("recipient_email", target.email());
        resp.put("recipient_contact_person", target.contactPerson());
        resp.put("email_subject", subject);
        resp.put("delivery_status", deliveryStatus);
        resp.put("smtp_configured", activeSender != null);
        if (!smtpError.isEmpty()) {
            resp.put("smtp_error", smtpError);
        }
        resp.put("receipt_url", "/student/fee-receipts/" + safeStoredName);
        resp.put("mailto_url", mailtoUrl);
        resp.put("gmail_compose_url", gmailComposeUrl);
        resp.put("message", "SENT_VIA_SMTP".equals(deliveryStatus)
                ? "Email sent directly to " + target.contactPerson() + " (" + target.email() + ") with receipt attached!"
                : "Receipt saved in TRANSITX, but server SMTP is not configured to auto-send. Use 'Send via Gmail Web' below or configure Gmail App Password in Admin Dashboard.");
        return resp;
    }

    public Map<String, Object> resendFeePaymentEmail(int paymentId) {
        FeePayment p = feePaymentDao.findById(paymentId);
        if (p == null) {
            return Map.of("success", false, "error", "Fee payment record not found.");
        }
        SmtpConfig cfg = loadEffectiveSmtpConfig();
        JavaMailSender activeSender = buildActiveSender(cfg);
        if (activeSender == null) {
            return Map.of("success", false, "error", "SMTP is not configured. Save your Gmail & App Password first.");
        }
        Path file = resolveStoredReceipt(p.getReceiptFilename());
        try {
            MimeMessage mime = activeSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
            helper.setFrom(cfg.username());
            helper.setTo(p.getRecipientEmail());
            if (p.getStudentEmail() != null && !p.getStudentEmail().isBlank()) {
                helper.setReplyTo(p.getStudentEmail());
            }
            helper.setSubject(p.getEmailSubject());
            String body = buildEmailBody(
                    p.getStudentName(),
                    p.getStudentEmail() != null ? p.getStudentEmail() : "--",
                    p.getUsn(),
                    p.getDepartment(),
                    p.getStudyYear(),
                    p.getSection(),
                    p.getSemester(),
                    p.getContactPhone() != null ? p.getContactPhone() : "",
                    p.getUtrNumber() != null ? p.getUtrNumber() : "",
                    p.getReceiptOriginalName() != null ? p.getReceiptOriginalName() : p.getReceiptFilename()
            );
            helper.setText(body, false);
            if (file != null) {
                String attachName = p.getReceiptOriginalName() != null ? p.getReceiptOriginalName() : p.getReceiptFilename();
                helper.addAttachment(attachName, new FileSystemResource(file.toFile()));
            }
            activeSender.send(mime);
            feePaymentDao.updateDeliveryStatus(p.getId(), "SENT_VIA_SMTP");
            return Map.of("success", true, "message", "Email sent to " + p.getRecipientEmail() + " successfully.");
        } catch (Exception ex) {
            feePaymentDao.updateDeliveryStatus(p.getId(), "SMTP_SEND_FAILED");
            return Map.of("success", false, "error", "Failed to send email: " + ex.getMessage());
        }
    }

    public List<FeePayment> getAllRecentPayments() {
        return feePaymentDao.findRecentAll();
    }

    public List<FeePayment> getPaymentsForStudent(Integer userId) {
        if (userId == null) return List.of();
        return feePaymentDao.findByUserId(userId);
    }

    public Path resolveStoredReceipt(String filename) {
        if (filename == null || filename.contains("..") || filename.contains("/") || filename.contains("\\")) {
            return null;
        }
        Path p = RECEIPT_DIR.resolve(filename).normalize();
        if (!p.startsWith(RECEIPT_DIR) || !Files.exists(p)) {
            return null;
        }
        return p;
    }

    private static String urlEnc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return "";
    }

    private static String extractAllowedExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0) return null;
        String ext = filename.substring(dot).toLowerCase(Locale.ROOT);
        return ALLOWED_EXTENSIONS.contains(ext) ? ext : null;
    }

    private static String buildEmailBody(String name, String studentEmail, String usn, String dept, String year,
                                         String section, String sem, String phone, String utr, String fileName) {
        return """
            Dear Accounts Coordinator,

            Please find the college fee payment submission details below:

            - Student Name    : %s
            - Student Mail ID : %s
            - USN             : %s
            - Department      : %s
            - Year            : %s
            - Section         : %s
            - Semester        : %s
            - Contact No.     : %s
            - UTR / Ref No    : %s
            - Attachment      : %s

            Submitted via TRANSITX Student Portal (PESITM Shivamogga).
            """.formatted(
                name, studentEmail, usn, dept, year, section, sem,
                phone.isEmpty() ? "--" : phone,
                utr.isEmpty() ? "--" : utr,
                fileName
        );
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
